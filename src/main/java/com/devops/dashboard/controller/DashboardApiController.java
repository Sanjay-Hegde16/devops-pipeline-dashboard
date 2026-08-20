package com.devops.dashboard.controller;

import com.devops.dashboard.model.Deployment;
import com.devops.dashboard.model.DockerImage;
import com.devops.dashboard.model.Pipeline;
import com.devops.dashboard.model.Pod;
import com.devops.dashboard.model.dto.AlertView;
import com.devops.dashboard.model.dto.ClusterEvent;
import com.devops.dashboard.model.dto.ClusterInfo;
import com.devops.dashboard.model.dto.NodeInfo;
import com.devops.dashboard.service.DashboardService;
import com.devops.dashboard.service.KubernetesService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class DashboardApiController {

    private final DashboardService dashboardService;
    private final KubernetesService kubernetesService;

    public DashboardApiController(DashboardService dashboardService, KubernetesService kubernetesService) {
        this.dashboardService = dashboardService;
        this.kubernetesService = kubernetesService;
    }

    /** Everything the dashboard needs in one poll. */
    @GetMapping("/overview")
    public ResponseEntity<Map<String, Object>> getOverview(
            @RequestParam(value = "namespace", required = false) String namespace) {
        return ResponseEntity.ok(dashboardService.getOverview(namespace));
    }

    @GetMapping("/cluster")
    public ResponseEntity<ClusterInfo> getCluster() {
        return ResponseEntity.ok(kubernetesService.getClusterInfo());
    }

    @GetMapping("/namespaces")
    public ResponseEntity<List<String>> getNamespaces() {
        return ResponseEntity.ok(kubernetesService.getNamespaces());
    }

    @GetMapping("/nodes")
    public ResponseEntity<List<NodeInfo>> getNodes() {
        return ResponseEntity.ok(kubernetesService.getNodes());
    }

    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> getStats(
            @RequestParam(value = "namespace", required = false) String namespace) {
        return ResponseEntity.ok(dashboardService.getStats(namespace));
    }

    @GetMapping("/pipelines")
    public ResponseEntity<List<Pipeline>> getPipelines() {
        return ResponseEntity.ok(dashboardService.getBuildHistory());
    }

    @GetMapping("/deployments")
    public ResponseEntity<List<Deployment>> getDeployments(
            @RequestParam(value = "namespace", required = false) String namespace) {
        return ResponseEntity.ok(dashboardService.getDeployments(namespace));
    }

    @GetMapping("/deployments/{name}/logs")
    public ResponseEntity<Map<String, String>> getDeploymentLogs(
            @PathVariable("name") String name,
            @RequestParam(value = "namespace", required = false) String namespace) {
        Map<String, String> response = new HashMap<>();
        response.put("logs", dashboardService.getDeploymentLogs(namespace, name));
        return ResponseEntity.ok(response);
    }

    @GetMapping("/pods")
    public ResponseEntity<List<Pod>> getPods(
            @RequestParam(value = "namespace", required = false) String namespace) {
        return ResponseEntity.ok(dashboardService.getPods(namespace));
    }

    @GetMapping("/pods/deployment/{deploymentId}")
    public ResponseEntity<List<Pod>> getPodsByDeployment(
            @PathVariable("deploymentId") Long deploymentId,
            @RequestParam(value = "namespace", required = false) String namespace) {
        return ResponseEntity.ok(dashboardService.getPodsByDeployment(namespace, deploymentId));
    }

    @GetMapping("/pods/{name}/logs")
    public ResponseEntity<Map<String, String>> getPodLogs(
            @PathVariable("name") String name,
            @RequestParam(value = "namespace", required = false) String namespace) {
        Map<String, String> response = new HashMap<>();
        response.put("logs", dashboardService.getPodLogs(namespace, name));
        return ResponseEntity.ok(response);
    }

    @GetMapping("/images")
    public ResponseEntity<List<DockerImage>> getImages() {
        return ResponseEntity.ok(dashboardService.getImages());
    }

    @GetMapping("/alerts")
    public ResponseEntity<List<AlertView>> getAlerts(
            @RequestParam(value = "namespace", required = false) String namespace) {
        return ResponseEntity.ok(dashboardService.getAlerts(namespace));
    }

    @GetMapping("/events")
    public ResponseEntity<List<ClusterEvent>> getEvents(
            @RequestParam(value = "namespace", required = false) String namespace) {
        return ResponseEntity.ok(dashboardService.getTimeline(namespace));
    }

    @PostMapping("/alerts/{id}/resolve")
    public ResponseEntity<Map<String, Object>> resolveAlert(@PathVariable("id") Long id) {
        boolean resolved = dashboardService.resolveAlert(id);
        Map<String, Object> response = new HashMap<>();
        response.put("success", resolved);
        response.put("message", resolved ? "Alert resolved." : "Alert not found.");
        return resolved ? ResponseEntity.ok(response) : ResponseEntity.status(404).body(response);
    }

    /** Drops the cached cluster reads so the next poll goes straight to the API server. */
    @PostMapping("/refresh")
    public ResponseEntity<Map<String, Object>> refresh() {
        kubernetesService.clearCache();
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        return ResponseEntity.ok(response);
    }
}
