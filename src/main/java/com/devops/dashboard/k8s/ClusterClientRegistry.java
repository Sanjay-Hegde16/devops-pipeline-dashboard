package com.devops.dashboard.k8s;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Keeps one {@link ClusterClient} per cluster the dashboard talks to.
 *
 * <p>Building a client means parsing credentials and setting up TLS, and each one
 * owns a read cache, so they are worth keeping. Clients are held against a key
 * that changes whenever the connection behind it is edited, which is how a saved
 * change takes effect on the next poll without a restart.</p>
 */
@Component
public class ClusterClientRegistry {

    @Value("${k8s.cache-ttl-seconds:5}")
    private long cacheTtlSeconds;

    @Value("${k8s.request-timeout-seconds:8}")
    private long requestTimeoutSeconds;

    @Value("${k8s.log-tail-lines:400}")
    private int logTailLines;

    private final Map<String, ClusterClient> clients = new ConcurrentHashMap<>();

    /**
     * Returns the client for {@code key}, building it from {@code connection} the
     * first time that key is seen.
     */
    public ClusterClient get(String key, Supplier<KubeConnection> connection) {
        return clients.computeIfAbsent(key, ignored -> build(connection.get()));
    }

    /** A client that is not cached, for one-off checks such as "test connection". */
    public ClusterClient build(KubeConnection connection) {
        return new ClusterClient(connection, cacheTtlSeconds, requestTimeoutSeconds, logTailLines);
    }

    /** Drops one client, so the next read rebuilds it. */
    public void evict(String key) {
        if (key != null) {
            clients.remove(key);
        }
    }

    /** Clears the read caches of every client without rebuilding them. */
    public void clearCaches() {
        clients.values().forEach(ClusterClient::clearCache);
    }

    public int defaultLogTailLines() {
        return logTailLines;
    }
}
