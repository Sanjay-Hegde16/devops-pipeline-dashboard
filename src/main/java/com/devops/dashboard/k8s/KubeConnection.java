package com.devops.dashboard.k8s;

import javax.net.ssl.SSLContext;

/**
 * Immutable description of how the dashboard talks to a Kubernetes API server.
 * Built once at startup by {@link KubeConnectionFactory}.
 */
public class KubeConnection {

    public enum Mode {
        /** Explicit API URL + token supplied through configuration. */
        EXPLICIT,
        /** Credentials read from a kubeconfig file. */
        KUBECONFIG,
        /** Service account mounted inside the cluster. */
        IN_CLUSTER,
        /** No cluster configured, or configuration failed. */
        DISABLED
    }

    private final Mode mode;
    private final String apiUrl;
    private final String namespace;
    private final String authHeader;
    private final SSLContext sslContext;
    private final String source;
    private final String error;

    private KubeConnection(Mode mode, String apiUrl, String namespace, String authHeader,
                           SSLContext sslContext, String source, String error) {
        this.mode = mode;
        this.apiUrl = apiUrl;
        this.namespace = namespace;
        this.authHeader = authHeader;
        this.sslContext = sslContext;
        this.source = source;
        this.error = error;
    }

    public static KubeConnection connected(Mode mode, String apiUrl, String namespace,
                                           String authHeader, SSLContext sslContext, String source) {
        return new KubeConnection(mode, stripTrailingSlash(apiUrl), namespace, authHeader, sslContext, source, null);
    }

    public static KubeConnection disabled(String error) {
        return new KubeConnection(Mode.DISABLED, null, null, null, null, null, error);
    }

    private static String stripTrailingSlash(String url) {
        if (url == null) {
            return null;
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    public boolean isConnected() {
        return mode != Mode.DISABLED && apiUrl != null;
    }

    public Mode getMode() {
        return mode;
    }

    public String getApiUrl() {
        return apiUrl;
    }

    public String getNamespace() {
        return namespace;
    }

    public String getAuthHeader() {
        return authHeader;
    }

    public SSLContext getSslContext() {
        return sslContext;
    }

    /** Human readable origin of the credentials, e.g. the kubeconfig path. */
    public String getSource() {
        return source;
    }

    public String getError() {
        return error;
    }
}
