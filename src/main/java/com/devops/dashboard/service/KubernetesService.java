package com.devops.dashboard.service;

import com.devops.dashboard.model.Deployment;
import com.devops.dashboard.model.Pod;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.cert.X509Certificate;
import java.util.*;

@Service
public class KubernetesService {

    @Value("${k8s.enabled:false}")
    private boolean enabled;

    @Value("${k8s.namespace:devops}")
    private String namespace;

    private static final String K8S_API_URL = "https://kubernetes.default.svc";
    private static final String SERVICE_ACCOUNT_TOKEN_PATH = "/var/run/secrets/kubernetes.io/serviceaccount/token";
    private static final String SERVICE_ACCOUNT_NS_PATH = "/var/run/secrets/kubernetes.io/serviceaccount/namespace";

    private final RestTemplate restTemplate;
    private String token;

    public KubernetesService() {
        this.restTemplate = createTrustAllRestTemplate();
        initToken();
    }

    private void initToken() {
        try {
            if (Files.exists(Paths.get(SERVICE_ACCOUNT_TOKEN_PATH))) {
                this.token = new String(Files.readAllBytes(Paths.get(SERVICE_ACCOUNT_TOKEN_PATH))).trim();
                this.enabled = true;
            }
            if (Files.exists(Paths.get(SERVICE_ACCOUNT_NS_PATH))) {
                this.namespace = new String(Files.readAllBytes(Paths.get(SERVICE_ACCOUNT_NS_PATH))).trim();
            }
        } catch (IOException e) {
            System.err.println("Failed to read Kubernetes service account credentials: " + e.getMessage());
        }
    }

    private RestTemplate createTrustAllRestTemplate() {
        try {
            TrustManager[] trustAllCerts = new TrustManager[]{
                new X509TrustManager() {
                    public X509Certificate[] getAcceptedIssuers() { return null; }
                    public void checkClientTrusted(X509Certificate[] certs, String authType) {}
                    public void checkServerTrusted(X509Certificate[] certs, String authType) {}
                }
            };

            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, trustAllCerts, new java.security.SecureRandom());

            HttpClient httpClient = HttpClient.newBuilder()
                    .sslContext(sslContext)
                    .build();

            return new RestTemplate(new JdkClientHttpRequestFactory(httpClient));
        } catch (Exception e) {
            System.err.println("Failed to build SSL-bypass RestTemplate: " + e.getMessage());
            return new RestTemplate();
        }
    }

    private HttpHeaders getHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token != null ? token : "");
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        return headers;
    }

    @SuppressWarnings("unchecked")
    public List<Deployment> getDeployments() {
        if (!enabled || token == null) {
            return Collections.emptyList();
        }

        try {
            String url = String.format("%s/apis/apps/v1/namespaces/%s/deployments", K8S_API_URL, namespace);
            HttpEntity<String> entity = new HttpEntity<>(getHeaders());

            ResponseEntity<Map> response = restTemplate.exchange(url, HttpMethod.GET, entity, Map.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                List<Map<String, Object>> items = (List<Map<String, Object>>) response.getBody().get("items");
                List<Deployment> deployments = new ArrayList<>();

                if (items != null) {
                    long idCounter = 1L;
                    for (Map<String, Object> item : items) {
                        Map<String, Object> metadata = (Map<String, Object>) item.get("metadata");
                        Map<String, Object> spec = (Map<String, Object>) item.get("spec");
                        Map<String, Object> status = (Map<String, Object>) item.get("status");

                        Deployment d = new Deployment();
                        d.setId(idCounter++);
                        d.setApplication((String) metadata.get("name"));
                        d.setNamespace(namespace);

                        Integer specReplicas = spec.get("replicas") != null ? ((Number) spec.get("replicas")).intValue() : 0;
                        d.setReplicas(specReplicas);

                        Integer readyReplicas = status.get("readyReplicas") != null ? ((Number) status.get("readyReplicas")).intValue() : 0;
                        d.setAvailableReplicas(readyReplicas);

                        Integer updatedReplicas = status.get("updatedReplicas") != null ? ((Number) status.get("updatedReplicas")).intValue() : 0;
                        d.setUpdatedReplicas(updatedReplicas);

                        // Parse image tag
                        Map<String, Object> template = (Map<String, Object>) spec.get("template");
                        Map<String, Object> templateSpec = (Map<String, Object>) template.get("spec");
                        List<Map<String, Object>> containers = (List<Map<String, Object>>) templateSpec.get("containers");
                        String image = "";
                        if (containers != null && !containers.isEmpty()) {
                            image = (String) containers.get(0).get("image");
                        }
                        String version = image.contains(":") ? image.substring(image.lastIndexOf(":") + 1) : "latest";
                        d.setVersion(version);

                        // Calculate status
                        if (readyReplicas.equals(specReplicas)) {
                            d.setStatus("RUNNING");
                        } else if (readyReplicas > 0 && readyReplicas < specReplicas) {
                            d.setStatus("ROLLING_UPDATE");
                        } else {
                            d.setStatus("DEGRADED");
                        }

                        deployments.add(d);
                    }
                }
                return deployments;
            }
        } catch (Exception e) {
            System.err.println("Failed to fetch live deployments from Kubernetes API: " + e.getMessage());
        }
        return Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    public List<Pod> getPods() {
        if (!enabled || token == null) {
            return Collections.emptyList();
        }

        try {
            String url = String.format("%s/api/v1/namespaces/%s/pods", K8S_API_URL, namespace);
            HttpEntity<String> entity = new HttpEntity<>(getHeaders());

            ResponseEntity<Map> response = restTemplate.exchange(url, HttpMethod.GET, entity, Map.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                List<Map<String, Object>> items = (List<Map<String, Object>>) response.getBody().get("items");
                List<Pod> pods = new ArrayList<>();

                if (items != null) {
                    long idCounter = 1L;
                    for (Map<String, Object> item : items) {
                        Map<String, Object> metadata = (Map<String, Object>) item.get("metadata");
                        Map<String, Object> spec = (Map<String, Object>) item.get("spec");
                        Map<String, Object> status = (Map<String, Object>) item.get("status");

                        Pod p = new Pod();
                        p.setId(idCounter++);
                        p.setName((String) metadata.get("name"));
                        p.setNamespace(namespace);
                        p.setNode((String) spec.get("nodeName"));

                        String phase = (String) status.get("phase");
                        p.setStatus(phase != null ? phase.toUpperCase() : "UNKNOWN");

                        List<Map<String, Object>> containerStatuses = (List<Map<String, Object>>) status.get("containerStatuses");
                        int restarts = 0;
                        if (containerStatuses != null && !containerStatuses.isEmpty()) {
                            restarts = ((Number) containerStatuses.get(0).get("restartCount")).intValue();
                            
                            // Check if backoff or error
                            Map<String, Object> state = (Map<String, Object>) containerStatuses.get(0).get("state");
                            if (state != null && state.containsKey("waiting")) {
                                Map<String, Object> waiting = (Map<String, Object>) state.get("waiting");
                                String reason = (String) waiting.get("reason");
                                if (reason != null && !reason.isEmpty()) {
                                    p.setStatus(reason.toUpperCase()); // e.g. CRASH_LOOP_BACK_OFF
                                }
                            }
                        }
                        p.setRestartCount(restarts);

                        // Mock usage since Metrics Server requires distinct endpoint calls
                        p.setCpuUsage(Math.round((5.0 + Math.random() * 20.0) * 10.0) / 10.0);
                        p.setMemoryUsage(Math.round((120.0 + Math.random() * 80.0) * 10.0) / 10.0);
                        p.setDeploymentId(null); // Link handled in controller/service dynamically

                        pods.add(p);
                    }
                }
                return pods;
            }
        } catch (Exception e) {
            System.err.println("Failed to fetch live pods from Kubernetes API: " + e.getMessage());
        }
        return Collections.emptyList();
    }

    public String getLogs(String podName) {
        if (!enabled || token == null) {
            return null;
        }

        try {
            String url = String.format("%s/api/v1/namespaces/%s/pods/%s/log", K8S_API_URL, namespace, podName);
            HttpEntity<String> entity = new HttpEntity<>(getHeaders());

            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.GET, entity, String.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return response.getBody();
            }
        } catch (Exception e) {
            System.err.println("Failed to fetch live logs for pod " + podName + " from K8s: " + e.getMessage());
        }
        return null;
    }
}
