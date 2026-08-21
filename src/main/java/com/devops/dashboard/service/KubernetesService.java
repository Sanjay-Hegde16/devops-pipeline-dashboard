package com.devops.dashboard.service;

import com.devops.dashboard.k8s.ClusterClient;
import com.devops.dashboard.k8s.ClusterClientRegistry;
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
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The cluster configured when the application starts.
 *
 * <p>Reading is done by {@link ClusterClient}; this service resolves the startup
 * connection (in-cluster service account, kubeconfig, or an explicit API URL and
 * token) and exposes it. Clusters that users connect through the browser are
 * resolved by {@code IntegrationService} instead, and both end up as clients from
 * the same {@link ClusterClientRegistry}.</p>
 */
@Service
public class KubernetesService {

    private static final Logger log = LoggerFactory.getLogger(KubernetesService.class);

    private static final String STARTUP_KEY = "startup";

    private final KubeConnectionFactory connectionFactory;
    private final ClusterClientRegistry registry;

    public KubernetesService(KubeConnectionFactory connectionFactory, ClusterClientRegistry registry) {
        this.connectionFactory = connectionFactory;
        this.registry = registry;
    }

    @PostConstruct
    void connect() {
        ClusterClient client = defaultClient();
        KubeConnection connection = client.getConnection();
        if (client.isConnected()) {
            log.info("Kubernetes connection ready [{}] {} namespace={} ({})",
                    connection.getMode(), connection.getApiUrl(), connection.getNamespace(), connection.getSource());
        } else {
            log.info("No cluster configured at startup: {}. Users can connect one from the Connections page.",
                    connection.getError());
        }
    }

    /** The cluster from configuration, used when a user has not connected their own. */
    public ClusterClient defaultClient() {
        return registry.get(STARTUP_KEY, connectionFactory::create);
    }

    public int defaultLogTailLines() {
        return registry.defaultLogTailLines();
    }

    // ------------------------------------------------------------------
    // reads against the startup cluster
    // ------------------------------------------------------------------

    public boolean isConnected() {
        return defaultClient().isConnected();
    }

    public String getDefaultNamespace() {
        return defaultClient().getDefaultNamespace();
    }

    public String getConnectionError() {
        return defaultClient().getConnectionError();
    }

    public ClusterInfo getClusterInfo() {
        return defaultClient().getClusterInfo();
    }

    public List<String> getNamespaces() {
        return defaultClient().getNamespaces();
    }

    public List<NodeInfo> getNodes() {
        return defaultClient().getNodes();
    }

    public List<Deployment> getDeployments(String namespace) {
        return defaultClient().getDeployments(namespace);
    }

    public List<Pod> getPods(String namespace) {
        return defaultClient().getPods(namespace);
    }

    public List<ClusterEvent> getEvents(String namespace) {
        return defaultClient().getEvents(namespace);
    }

    public String getPodLogs(String namespace, String podName) {
        return defaultClient().getPodLogs(namespace, podName);
    }

    /**
     * Drops cached reads for every cluster so the next poll goes to the API server,
     * and rebuilds the startup client.
     *
     * <p>The rebuild matters in-cluster: the mounted service account token is read
     * once when the client is built, and projected tokens are rotated, so a
     * long-running pod would otherwise keep presenting an expired token with no
     * way to recover short of a restart.</p>
     */
    public void clearCache() {
        registry.clearCaches();
        registry.evict(STARTUP_KEY);
    }

    /** Kept so callers do not need to know which class derives workload ids. */
    public static long stableId(String key) {
        return ClusterClient.stableId(key);
    }
}
