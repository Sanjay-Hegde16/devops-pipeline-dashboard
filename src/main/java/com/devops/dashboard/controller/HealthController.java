package com.devops.dashboard.controller;

import com.devops.dashboard.service.KubernetesService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Unauthenticated liveness and readiness endpoint used by Docker and the
 * Kubernetes probes, so the probes do not have to hit the login page.
 */
@RestController
public class HealthController {

    private final KubernetesService kubernetesService;

    public HealthController(KubernetesService kubernetesService) {
        this.kubernetesService = kubernetesService;
    }

    @GetMapping("/healthz")
    public ResponseEntity<Map<String, Object>> health() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("clusterConnected", kubernetesService.isConnected());
        body.put("namespace", kubernetesService.getDefaultNamespace());
        return ResponseEntity.ok(body);
    }
}
