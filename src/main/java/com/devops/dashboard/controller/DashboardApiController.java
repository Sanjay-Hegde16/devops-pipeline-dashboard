package com.devops.dashboard.controller;

import com.devops.dashboard.model.*;
import com.devops.dashboard.service.DashboardService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class DashboardApiController {

    private final DashboardService dashboardService;

    @Autowired
    public DashboardApiController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> getStats() {
        return ResponseEntity.ok(dashboardService.getStats());
    }

    @GetMapping("/pipelines")
    public ResponseEntity<List<Pipeline>> getPipelines() {
        return ResponseEntity.ok(dashboardService.getBuildHistory());
    }

    @GetMapping("/deployments")
    public ResponseEntity<List<Deployment>> getDeployments() {
        return ResponseEntity.ok(dashboardService.getDeployments());
    }

    @GetMapping("/deployments/{id}/logs")
    public ResponseEntity<Map<String, String>> getDeploymentLogs(@PathVariable("id") Long id) {
        String logs = dashboardService.getDeploymentLogs(id);
        Map<String, String> response = new HashMap<>();
        response.put("logs", logs);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/pods")
    public ResponseEntity<List<Pod>> getPods() {
        return ResponseEntity.ok(dashboardService.getPods());
    }

    @GetMapping("/pods/deployment/{depId}")
    public ResponseEntity<List<Pod>> getPodsByDeployment(@PathVariable("depId") Long depId) {
        return ResponseEntity.ok(dashboardService.getPodsByDeployment(depId));
    }

    @GetMapping("/images")
    public ResponseEntity<List<DockerImage>> getImages() {
        return ResponseEntity.ok(dashboardService.getImages());
    }

    @GetMapping("/alerts")
    public ResponseEntity<List<Alert>> getAlerts() {
        return ResponseEntity.ok(dashboardService.getActiveAlerts());
    }

    @PostMapping("/alerts/{id}/resolve")
    public ResponseEntity<Map<String, Object>> resolveAlert(@PathVariable("id") Long id) {
        boolean resolved = dashboardService.resolveAlert(id);
        Map<String, Object> response = new HashMap<>();
        response.put("success", resolved);
        if (resolved) {
            response.put("message", "Alert resolved successfully.");
            return ResponseEntity.ok(response);
        } else {
            response.put("message", "Alert not found.");
            return ResponseEntity.status(404).body(response);
        }
    }
}
