package com.devops.dashboard.model.dto;

import java.time.LocalDateTime;

/**
 * A connection as the browser is allowed to see it.
 *
 * <p>Deliberately has no field for the token, the kubeconfig or any other
 * secret: those go into the database encrypted and never come back out over
 * HTTP. {@code hasSecret} is enough for the UI to show "stored" and to leave the
 * field blank on an edit without wiping it.</p>
 */
public record IntegrationView(
        Long id,
        String type,
        String name,
        boolean active,
        String summary,
        String status,
        String error,
        LocalDateTime lastCheckedAt,
        boolean hasSecret,
        // Kubernetes
        String authMode,
        String apiUrl,
        String namespace,
        String contextName,
        boolean insecureSkipTlsVerify,
        boolean hasCaCert,
        // Jenkins and Docker Hub
        String baseUrl,
        String username,
        String jobs,
        String repositories) {
}
