package com.devops.dashboard.model.dto;

import java.util.ArrayList;
import java.util.List;

/** Snapshot of the cluster connection, shown in the dashboard header. */
public class ClusterInfo {

    private boolean connected;
    private String mode = "DISABLED";
    private String server;
    private String namespace;
    private String version;
    private String source;
    private String error;
    private int nodeCount;
    private int readyNodes;
    private boolean metricsAvailable;
    private List<String> namespaces = new ArrayList<>();

    public boolean isConnected() {
        return connected;
    }

    public void setConnected(boolean connected) {
        this.connected = connected;
    }

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public String getServer() {
        return server;
    }

    public void setServer(String server) {
        this.server = server;
    }

    public String getNamespace() {
        return namespace;
    }

    public void setNamespace(String namespace) {
        this.namespace = namespace;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public int getNodeCount() {
        return nodeCount;
    }

    public void setNodeCount(int nodeCount) {
        this.nodeCount = nodeCount;
    }

    public int getReadyNodes() {
        return readyNodes;
    }

    public void setReadyNodes(int readyNodes) {
        this.readyNodes = readyNodes;
    }

    public boolean isMetricsAvailable() {
        return metricsAvailable;
    }

    public void setMetricsAvailable(boolean metricsAvailable) {
        this.metricsAvailable = metricsAvailable;
    }

    public List<String> getNamespaces() {
        return namespaces;
    }

    public void setNamespaces(List<String> namespaces) {
        this.namespaces = namespaces;
    }
}
