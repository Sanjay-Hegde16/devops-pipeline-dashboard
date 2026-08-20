package com.devops.dashboard.service;

import com.devops.dashboard.k8s.K8sQuantity;
import com.devops.dashboard.k8s.KubeConnection;
import com.devops.dashboard.k8s.KubeConnectionFactory;
import com.devops.dashboard.model.Deployment;
import com.devops.dashboard.model.Pod;
import com.devops.dashboard.model.dto.ClusterEvent;
import com.devops.dashboard.model.dto.ClusterInfo;
import com.devops.dashboard.model.dto.NodeInfo;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriUtils;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads live state from any reachable Kubernetes cluster.
 *
 * <p>The connection is resolved once at startup (in-cluster service account,
 * kubeconfig, or an explicit API URL and token). Every read is cached for a few
 * seconds so a browser refreshing every 10 seconds does not hammer the API
 * server.</p>
 */
@Service
public class KubernetesService {

    private static final Logger log = LoggerFactory.getLogger(KubernetesService.class);

    private final KubeConnectionFactory connectionFactory;

    @Value("${k8s.cache-ttl-seconds:5}")
    private long cacheTtlSeconds;

    @Value("${k8s.request-timeout-seconds:8}")
    private long requestTimeoutSeconds;

    @Value("${k8s.log-tail-lines:400}")
    private int logTailLines;

    private KubeConnection connection;
    private RestTemplate restTemplate;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();
    private volatile boolean metricsAvailable;

    public KubernetesService(KubeConnectionFactory connectionFactory) {
        this.connectionFactory = connectionFactory;
    }

    @PostConstruct
    void connect() {
        this.connection = connectionFactory.create();
        if (connection.isConnected()) {
            HttpClient.Builder builder = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(requestTimeoutSeconds));
            if (connection.getSslContext() != null) {
                builder.sslContext(connection.getSslContext());
            }
            this.restTemplate = new RestTemplate(new JdkClientHttpRequestFactory(builder.build()));
            log.info("Kubernetes connection ready [{}] {} namespace={} ({})",
                    connection.getMode(), connection.getApiUrl(), connection.getNamespace(), connection.getSource());
        } else {
            log.info("Kubernetes integration inactive: {}", connection.getError());
        }
    }

    public boolean isConnected() {
        return connection != null && connection.isConnected();
    }

    public String getDefaultNamespace() {
        return connection == null || connection.getNamespace() == null ? "default" : connection.getNamespace();
    }

    public String getConnectionError() {
        return connection == null ? null : connection.getError();
    }

    // ------------------------------------------------------------------
    // cluster overview
    // ------------------------------------------------------------------

    public ClusterInfo getClusterInfo() {
        ClusterInfo info = new ClusterInfo();
        if (!isConnected()) {
            info.setConnected(false);
            info.setError(getConnectionError());
            return info;
        }

        info.setConnected(true);
        info.setMode(connection.getMode().name());
        info.setServer(connection.getApiUrl());
        info.setNamespace(getDefaultNamespace());
        info.setSource(connection.getSource());

        Map<String, Object> version = cached("version", () -> get("/version"));
        if (version != null) {
            info.setVersion(String.valueOf(version.get("gitVersion")));
        }

        List<NodeInfo> nodes = getNodes();
        info.setNodeCount(nodes.size());
        info.setReadyNodes((int) nodes.stream().filter(n -> "Ready".equalsIgnoreCase(n.getStatus())).count());
        info.setNamespaces(getNamespaces());
        info.setMetricsAvailable(metricsAvailable);

        if (version == null && nodes.isEmpty()) {
            info.setConnected(false);
            info.setError("The API server at " + connection.getApiUrl() + " could not be reached, "
                    + "or the credentials are not allowed to read it.");
        }
        return info;
    }

    @SuppressWarnings("unchecked")
    public List<String> getNamespaces() {
        if (!isConnected()) {
            return Collections.emptyList();
        }
        Map<String, Object> body = cached("namespaces", () -> get("/api/v1/namespaces"));
        List<String> names = new ArrayList<>();
        if (body != null) {
            for (Map<String, Object> item : items(body)) {
                Map<String, Object> metadata = (Map<String, Object>) item.get("metadata");
                if (metadata != null && metadata.get("name") != null) {
                    names.add(String.valueOf(metadata.get("name")));
                }
            }
        }
        if (names.isEmpty()) {
            names.add(getDefaultNamespace());
        }
        Collections.sort(names);
        return names;
    }

    @SuppressWarnings("unchecked")
    public List<NodeInfo> getNodes() {
        if (!isConnected()) {
            return Collections.emptyList();
        }
        Map<String, Object> body = cached("nodes", () -> get("/api/v1/nodes"));
        if (body == null) {
            return Collections.emptyList();
        }

        Map<String, double[]> usage = nodeMetrics();
        List<NodeInfo> nodes = new ArrayList<>();
        for (Map<String, Object> item : items(body)) {
            Map<String, Object> metadata = map(item.get("metadata"));
            Map<String, Object> status = map(item.get("status"));
            NodeInfo node = new NodeInfo();
            node.setName(str(metadata.get("name")));

            Map<String, Object> labels = map(metadata.get("labels"));
            String role = "worker";
            for (String key : labels.keySet()) {
                if (key.startsWith("node-role.kubernetes.io/")) {
                    role = key.substring("node-role.kubernetes.io/".length());
                    break;
                }
            }
            node.setRole(role.isEmpty() ? "worker" : role);

            Map<String, Object> nodeInfo = map(status.get("nodeInfo"));
            node.setKubeletVersion(str(nodeInfo.get("kubeletVersion")));
            node.setOsImage(str(nodeInfo.get("osImage")));

            Map<String, Object> capacity = map(status.get("allocatable"));
            if (capacity.isEmpty()) {
                capacity = map(status.get("capacity"));
            }
            node.setCpuCapacityMillis(K8sQuantity.round(K8sQuantity.toMilliCores(str(capacity.get("cpu"))), 0));
            node.setMemoryCapacityMi(K8sQuantity.round(K8sQuantity.toMebibytes(str(capacity.get("memory"))), 0));

            String state = "NotReady";
            for (Object conditionObject : list(status.get("conditions"))) {
                Map<String, Object> condition = map(conditionObject);
                if ("Ready".equals(str(condition.get("type")))) {
                    state = "True".equalsIgnoreCase(str(condition.get("status"))) ? "Ready" : "NotReady";
                }
            }
            node.setStatus(state);

            double[] used = usage.get(node.getName());
            if (used != null) {
                node.setCpuUsageMillis(K8sQuantity.round(used[0], 0));
                node.setMemoryUsageMi(K8sQuantity.round(used[1], 0));
            }
            nodes.add(node);
        }
        nodes.sort(Comparator.comparing(NodeInfo::getName, Comparator.nullsLast(String::compareTo)));
        return nodes;
    }

    // ------------------------------------------------------------------
    // workloads
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    public List<Deployment> getDeployments(String namespace) {
        if (!isConnected()) {
            return Collections.emptyList();
        }
        String ns = resolveNamespace(namespace);
        String path = isAllNamespaces(ns)
                ? "/apis/apps/v1/deployments"
                : "/apis/apps/v1/namespaces/" + encode(ns) + "/deployments";

        Map<String, Object> body = cached("deployments:" + ns, () -> get(path));
        if (body == null) {
            return Collections.emptyList();
        }

        List<Deployment> deployments = new ArrayList<>();
        for (Map<String, Object> item : items(body)) {
            Map<String, Object> metadata = map(item.get("metadata"));
            Map<String, Object> spec = map(item.get("spec"));
            Map<String, Object> status = map(item.get("status"));

            Deployment deployment = new Deployment();
            String name = str(metadata.get("name"));
            String itemNamespace = str(metadata.get("namespace"));
            deployment.setId(stableId(itemNamespace + "/" + name));
            deployment.setApplication(name);
            deployment.setNamespace(itemNamespace);

            int desired = intValue(spec.get("replicas"), 0);
            int ready = intValue(status.get("readyReplicas"), 0);
            int updated = intValue(status.get("updatedReplicas"), 0);
            deployment.setReplicas(desired);
            deployment.setAvailableReplicas(ready);
            deployment.setUpdatedReplicas(updated);

            Map<String, Object> template = map(spec.get("template"));
            Map<String, Object> templateSpec = map(template.get("spec"));
            List<Object> containers = list(templateSpec.get("containers"));
            String image = containers.isEmpty() ? "" : str(map(containers.get(0)).get("image"));
            deployment.setVersion(imageTag(image));

            if (desired == 0) {
                deployment.setStatus("SCALED_DOWN");
            } else if (ready == desired && updated == desired) {
                deployment.setStatus("RUNNING");
            } else if (ready > 0) {
                deployment.setStatus("ROLLING_UPDATE");
            } else {
                deployment.setStatus("DEGRADED");
            }
            deployments.add(deployment);
        }
        deployments.sort(Comparator.comparing(Deployment::getApplication, Comparator.nullsLast(String::compareTo)));
        return deployments;
    }

    @SuppressWarnings("unchecked")
    public List<Pod> getPods(String namespace) {
        if (!isConnected()) {
            return Collections.emptyList();
        }
        String ns = resolveNamespace(namespace);
        String path = isAllNamespaces(ns)
                ? "/api/v1/pods"
                : "/api/v1/namespaces/" + encode(ns) + "/pods";

        Map<String, Object> body = cached("pods:" + ns, () -> get(path));
        if (body == null) {
            return Collections.emptyList();
        }

        Map<String, double[]> usage = podMetrics(ns);
        Map<String, Map<String, String>> selectors = deploymentSelectors(ns);

        List<Pod> pods = new ArrayList<>();
        for (Map<String, Object> item : items(body)) {
            Map<String, Object> metadata = map(item.get("metadata"));
            Map<String, Object> spec = map(item.get("spec"));
            Map<String, Object> status = map(item.get("status"));

            Pod pod = new Pod();
            String name = str(metadata.get("name"));
            String itemNamespace = str(metadata.get("namespace"));
            pod.setId(stableId(itemNamespace + "/" + name));
            pod.setName(name);
            pod.setNamespace(itemNamespace);
            pod.setNode(spec.get("nodeName") == null ? "unscheduled" : str(spec.get("nodeName")));

            String phase = str(status.get("phase"));
            pod.setStatus(phase == null ? "UNKNOWN" : phase.toUpperCase());

            int restarts = 0;
            for (Object containerStatusObject : list(status.get("containerStatuses"))) {
                Map<String, Object> containerStatus = map(containerStatusObject);
                restarts += intValue(containerStatus.get("restartCount"), 0);
                Map<String, Object> state = map(containerStatus.get("state"));
                Map<String, Object> waiting = map(state.get("waiting"));
                String reason = str(waiting.get("reason"));
                if (reason != null && !reason.isEmpty()) {
                    pod.setStatus(reason.toUpperCase());
                }
                Map<String, Object> terminated = map(state.get("terminated"));
                String terminatedReason = str(terminated.get("reason"));
                if (terminatedReason != null && !"Completed".equalsIgnoreCase(terminatedReason)) {
                    pod.setStatus(terminatedReason.toUpperCase());
                }
            }
            pod.setRestartCount(restarts);

            double[] used = usage.get(itemNamespace + "/" + name);
            pod.setCpuUsage(used == null ? 0.0 : K8sQuantity.round(used[0], 1));
            pod.setMemoryUsage(used == null ? 0.0 : K8sQuantity.round(used[1], 1));

            Map<String, Object> labels = map(metadata.get("labels"));
            pod.setDeploymentId(null);
            for (Map.Entry<String, Map<String, String>> entry : selectors.entrySet()) {
                if (matchesSelector(entry.getValue(), labels)) {
                    pod.setDeploymentId(stableId(entry.getKey()));
                    break;
                }
            }
            pods.add(pod);
        }
        pods.sort(Comparator.comparing(Pod::getName, Comparator.nullsLast(String::compareTo)));
        return pods;
    }

    @SuppressWarnings("unchecked")
    public List<ClusterEvent> getEvents(String namespace) {
        if (!isConnected()) {
            return Collections.emptyList();
        }
        String ns = resolveNamespace(namespace);
        String path = isAllNamespaces(ns)
                ? "/api/v1/events?limit=60"
                : "/api/v1/namespaces/" + encode(ns) + "/events?limit=60";

        Map<String, Object> body = cached("events:" + ns, () -> get(path));
        if (body == null) {
            return Collections.emptyList();
        }

        List<ClusterEvent> events = new ArrayList<>();
        for (Map<String, Object> item : items(body)) {
            Map<String, Object> metadata = map(item.get("metadata"));
            Map<String, Object> involved = map(item.get("involvedObject"));

            ClusterEvent event = new ClusterEvent();
            event.setType(str(item.get("type")));
            event.setReason(str(item.get("reason")));
            event.setMessage(str(item.get("message")));
            event.setNamespace(str(metadata.get("namespace")));
            event.setObject(str(involved.get("kind")) + "/" + str(involved.get("name")));
            event.setCount(intValue(item.get("count"), 1));

            String stamp = item.get("lastTimestamp") != null
                    ? str(item.get("lastTimestamp"))
                    : str(item.get("eventTime"));
            event.setTimestamp(parseTimestamp(stamp));
            events.add(event);
        }
        events.sort(Comparator.comparing(ClusterEvent::getTimestamp,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return events;
    }

    public String getPodLogs(String namespace, String podName) {
        if (!isConnected()) {
            return null;
        }
        String ns = resolveNamespace(namespace);
        if (isAllNamespaces(ns)) {
            ns = getDefaultNamespace();
        }
        String path = String.format("/api/v1/namespaces/%s/pods/%s/log?tailLines=%d&timestamps=true",
                encode(ns), encode(podName), logTailLines);
        try {
            ResponseEntity<String> response = restTemplate.exchange(
                    connection.getApiUrl() + path, HttpMethod.GET, entity(), String.class);
            return response.getBody();
        } catch (Exception e) {
            log.debug("Could not read logs for pod {}: {}", podName, e.getMessage());
            return "Could not read logs for pod " + podName + ": " + e.getMessage();
        }
    }

    // ------------------------------------------------------------------
    // metrics (metrics-server, optional)
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private Map<String, double[]> podMetrics(String namespace) {
        String path = isAllNamespaces(namespace)
                ? "/apis/metrics.k8s.io/v1beta1/pods"
                : "/apis/metrics.k8s.io/v1beta1/namespaces/" + encode(namespace) + "/pods";

        Map<String, Object> body = cached("podmetrics:" + namespace, () -> get(path));
        Map<String, double[]> usage = new HashMap<>();
        if (body == null) {
            metricsAvailable = false;
            return usage;
        }
        metricsAvailable = true;
        for (Map<String, Object> item : items(body)) {
            Map<String, Object> metadata = map(item.get("metadata"));
            double cpu = 0.0;
            double memory = 0.0;
            for (Object containerObject : list(item.get("containers"))) {
                Map<String, Object> container = map(containerObject);
                Map<String, Object> used = map(container.get("usage"));
                cpu += K8sQuantity.toMilliCores(str(used.get("cpu")));
                memory += K8sQuantity.toMebibytes(str(used.get("memory")));
            }
            usage.put(str(metadata.get("namespace")) + "/" + str(metadata.get("name")), new double[]{cpu, memory});
        }
        return usage;
    }

    @SuppressWarnings("unchecked")
    private Map<String, double[]> nodeMetrics() {
        Map<String, Object> body = cached("nodemetrics", () -> get("/apis/metrics.k8s.io/v1beta1/nodes"));
        Map<String, double[]> usage = new HashMap<>();
        if (body == null) {
            return usage;
        }
        for (Map<String, Object> item : items(body)) {
            Map<String, Object> metadata = map(item.get("metadata"));
            Map<String, Object> used = map(item.get("usage"));
            usage.put(str(metadata.get("name")), new double[]{
                    K8sQuantity.toMilliCores(str(used.get("cpu"))),
                    K8sQuantity.toMebibytes(str(used.get("memory")))
            });
        }
        return usage;
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, String>> deploymentSelectors(String namespace) {
        String path = isAllNamespaces(namespace)
                ? "/apis/apps/v1/deployments"
                : "/apis/apps/v1/namespaces/" + encode(namespace) + "/deployments";

        Map<String, Object> body = cached("deployments:" + namespace, () -> get(path));
        Map<String, Map<String, String>> selectors = new HashMap<>();
        if (body == null) {
            return selectors;
        }
        for (Map<String, Object> item : items(body)) {
            Map<String, Object> metadata = map(item.get("metadata"));
            Map<String, Object> spec = map(item.get("spec"));
            Map<String, Object> selector = map(spec.get("selector"));
            Map<String, Object> matchLabels = map(selector.get("matchLabels"));
            if (matchLabels.isEmpty()) {
                continue;
            }
            Map<String, String> labels = new HashMap<>();
            for (Map.Entry<String, Object> entry : matchLabels.entrySet()) {
                labels.put(entry.getKey(), str(entry.getValue()));
            }
            selectors.put(str(metadata.get("namespace")) + "/" + str(metadata.get("name")), labels);
        }
        return selectors;
    }

    private boolean matchesSelector(Map<String, String> selector, Map<String, Object> podLabels) {
        if (selector == null || selector.isEmpty() || podLabels == null || podLabels.isEmpty()) {
            return false;
        }
        for (Map.Entry<String, String> entry : selector.entrySet()) {
            Object value = podLabels.get(entry.getKey());
            if (value == null || !String.valueOf(value).equals(entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    public static long stableId(String key) {
        long hash = 1125899906842597L;
        for (int i = 0; i < key.length(); i++) {
            hash = 31 * hash + key.charAt(i);
        }
        return Math.abs(hash % 100000000L) + 1;
    }

    private String imageTag(String image) {
        if (image == null || image.isEmpty()) {
            return "unknown";
        }
        if (image.contains("@")) {
            String digest = image.substring(image.indexOf('@') + 1);
            return digest.length() > 19 ? digest.substring(0, 19) : digest;
        }
        int colon = image.lastIndexOf(':');
        int slash = image.lastIndexOf('/');
        return colon > slash ? image.substring(colon + 1) : "latest";
    }

    private String resolveNamespace(String namespace) {
        return (namespace == null || namespace.trim().isEmpty()) ? getDefaultNamespace() : namespace.trim();
    }

    private boolean isAllNamespaces(String namespace) {
        return "all".equalsIgnoreCase(namespace) || "*".equals(namespace);
    }

    private String encode(String value) {
        return UriUtils.encodePathSegment(value, StandardCharsets.UTF_8);
    }

    private HttpEntity<String> entity() {
        HttpHeaders headers = new HttpHeaders();
        if (connection.getAuthHeader() != null) {
            headers.set(HttpHeaders.AUTHORIZATION, connection.getAuthHeader());
        }
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        return new HttpEntity<>(headers);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> get(String path) {
        try {
            ResponseEntity<Map> response = restTemplate.exchange(
                    connection.getApiUrl() + path, HttpMethod.GET, entity(), Map.class);
            if (response.getStatusCode().is2xxSuccessful()) {
                return response.getBody();
            }
            log.debug("Kubernetes GET {} returned {}", path, response.getStatusCode());
        } catch (Exception e) {
            log.debug("Kubernetes GET {} failed: {}", path, e.getMessage());
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> items(Map<String, Object> body) {
        Object items = body.get("items");
        if (!(items instanceof List)) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : (List<Object>) items) {
            if (item instanceof Map) {
                result.add((Map<String, Object>) item);
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : Collections.emptyMap();
    }

    @SuppressWarnings("unchecked")
    private List<Object> list(Object value) {
        return value instanceof List ? (List<Object>) value : Collections.emptyList();
    }

    private String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private int intValue(Object value, int fallback) {
        return value instanceof Number ? ((Number) value).intValue() : fallback;
    }

    private LocalDateTime parseTimestamp(String value) {
        if (value == null || value.isEmpty() || "null".equals(value)) {
            return LocalDateTime.now();
        }
        try {
            return LocalDateTime.ofInstant(Instant.parse(value), ZoneId.systemDefault());
        } catch (Exception e) {
            return LocalDateTime.now();
        }
    }

    /** Very small time-based cache so repeated dashboard polls hit the API server once. */
    private Map<String, Object> cached(String key, java.util.function.Supplier<Map<String, Object>> loader) {
        long now = System.currentTimeMillis();
        CacheEntry entry = cache.get(key);
        if (entry != null && now - entry.storedAt < cacheTtlSeconds * 1000L) {
            return entry.value;
        }
        Map<String, Object> value = loader.get();
        cache.put(key, new CacheEntry(value, now));
        return value;
    }

    public void clearCache() {
        cache.clear();
    }

    private static final class CacheEntry {
        private final Map<String, Object> value;
        private final long storedAt;

        private CacheEntry(Map<String, Object> value, long storedAt) {
            this.value = value;
            this.storedAt = storedAt;
        }
    }
}
