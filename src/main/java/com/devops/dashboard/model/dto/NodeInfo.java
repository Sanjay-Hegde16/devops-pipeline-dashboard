package com.devops.dashboard.model.dto;

/** One Kubernetes node as shown on the cluster tab. */
public class NodeInfo {

    private String name;
    private String status;
    private String role;
    private String kubeletVersion;
    private String osImage;
    private double cpuCapacityMillis;
    private double memoryCapacityMi;
    private double cpuUsageMillis;
    private double memoryUsageMi;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getKubeletVersion() {
        return kubeletVersion;
    }

    public void setKubeletVersion(String kubeletVersion) {
        this.kubeletVersion = kubeletVersion;
    }

    public String getOsImage() {
        return osImage;
    }

    public void setOsImage(String osImage) {
        this.osImage = osImage;
    }

    public double getCpuCapacityMillis() {
        return cpuCapacityMillis;
    }

    public void setCpuCapacityMillis(double cpuCapacityMillis) {
        this.cpuCapacityMillis = cpuCapacityMillis;
    }

    public double getMemoryCapacityMi() {
        return memoryCapacityMi;
    }

    public void setMemoryCapacityMi(double memoryCapacityMi) {
        this.memoryCapacityMi = memoryCapacityMi;
    }

    public double getCpuUsageMillis() {
        return cpuUsageMillis;
    }

    public void setCpuUsageMillis(double cpuUsageMillis) {
        this.cpuUsageMillis = cpuUsageMillis;
    }

    public double getMemoryUsageMi() {
        return memoryUsageMi;
    }

    public void setMemoryUsageMi(double memoryUsageMi) {
        this.memoryUsageMi = memoryUsageMi;
    }
}
