package com.devops.dashboard.model.dto;

import java.time.LocalDateTime;

/**
 * An alert as displayed in the UI. Alerts either come from the demo database
 * (resolvable) or are derived live from cluster and build state (not resolvable,
 * they disappear when the underlying condition clears).
 */
public class AlertView {

    private Long id;
    private String message;
    private String severity;
    private String source;
    private String target;
    private LocalDateTime createdAt;
    private boolean resolvable;

    public AlertView() {
    }

    public AlertView(Long id, String message, String severity, String source, String target,
                     LocalDateTime createdAt, boolean resolvable) {
        this.id = id;
        this.message = message;
        this.severity = severity;
        this.source = source;
        this.target = target;
        this.createdAt = createdAt;
        this.resolvable = resolvable;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getSeverity() {
        return severity;
    }

    public void setSeverity(String severity) {
        this.severity = severity;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getTarget() {
        return target;
    }

    public void setTarget(String target) {
        this.target = target;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public boolean isResolvable() {
        return resolvable;
    }

    public void setResolvable(boolean resolvable) {
        this.resolvable = resolvable;
    }
}
