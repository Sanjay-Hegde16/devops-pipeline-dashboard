package com.devops.dashboard.model.dto;

/** Connection state of one upstream system (Kubernetes, Jenkins, Docker Hub). */
public class SourceStatus {

    private String name;
    private boolean connected;
    private String detail;

    public SourceStatus() {
    }

    public SourceStatus(String name, boolean connected, String detail) {
        this.name = name;
        this.connected = connected;
        this.detail = detail;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public boolean isConnected() {
        return connected;
    }

    public void setConnected(boolean connected) {
        this.connected = connected;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail;
    }
}
