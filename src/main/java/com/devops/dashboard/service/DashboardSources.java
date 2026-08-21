package com.devops.dashboard.service;

import com.devops.dashboard.k8s.ClusterClient;

/**
 * Where one request's data comes from: the cluster, Jenkins instance and
 * registry account resolved for the signed-in user.
 *
 * <p>Resolved once per request and passed down, so a single dashboard poll cannot
 * mix one user's cluster with another's build history.</p>
 */
public record DashboardSources(ClusterClient cluster, JenkinsTarget jenkins, RegistryTarget registry) {

    /**
     * Whether the cluster actually answered, not merely whether credentials
     * parsed. The distinction matters: a cluster that is configured but
     * unreachable must fall back to the seeded rows like any other, or the
     * dashboard would run its live alert rules over demo pods and present the
     * result as real. {@code getClusterInfo()} is cached per client, so asking
     * repeatedly within one request costs nothing.
     */
    public boolean isClusterLive() {
        return cluster != null && cluster.isConnected() && cluster.getClusterInfo().isConnected();
    }

    public boolean isJenkinsConfigured() {
        return jenkins != null && jenkins.isConfigured();
    }

    public boolean isRegistryConfigured() {
        return registry != null && registry.isConfigured();
    }

    /** True when nothing real is connected, so the seeded rows are what is on screen. */
    public boolean isDemo() {
        return !isClusterLive() && !isJenkinsConfigured() && !isRegistryConfigured();
    }
}
