package com.devops.dashboard.service;

import com.devops.dashboard.k8s.ClusterClient;
import com.devops.dashboard.model.Alert;
import com.devops.dashboard.model.Deployment;
import com.devops.dashboard.model.DeploymentLog;
import com.devops.dashboard.model.DockerImage;
import com.devops.dashboard.model.Pipeline;
import com.devops.dashboard.model.Pod;
import com.devops.dashboard.model.TimelineEvent;
import com.devops.dashboard.model.User;
import com.devops.dashboard.model.dto.AlertView;
import com.devops.dashboard.model.dto.ClusterEvent;
import com.devops.dashboard.model.dto.ClusterInfo;
import com.devops.dashboard.model.dto.NodeInfo;
import com.devops.dashboard.model.dto.SourceStatus;
import com.devops.dashboard.repository.AlertRepository;
import com.devops.dashboard.repository.DeploymentLogRepository;
import com.devops.dashboard.repository.DeploymentRepository;
import com.devops.dashboard.repository.DockerImageRepository;
import com.devops.dashboard.repository.PipelineRepository;
import com.devops.dashboard.repository.PodRepository;
import com.devops.dashboard.repository.TimelineEventRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Assembles what the dashboard shows for one signed-in user.
 *
 * <p>Live data wins whenever that user has a reachable cluster, Jenkins or Docker
 * Hub connection — their own if they saved one, otherwise whatever was configured
 * at startup. When nothing is reachable the seeded demo rows are served instead
 * and the payload is flagged {@code demo:true}, which the UI shows as a badge.</p>
 */
@Service
public class DashboardService {

    private final PipelineRepository pipelineRepository;
    private final DeploymentRepository deploymentRepository;
    private final PodRepository podRepository;
    private final DockerImageRepository dockerImageRepository;
    private final AlertRepository alertRepository;
    private final TimelineEventRepository timelineEventRepository;
    private final DeploymentLogRepository deploymentLogRepository;

    private final JenkinsService jenkinsService;
    private final DockerHubService dockerHubService;
    private final IntegrationService integrationService;

    @Value("${dashboard.alerts.restart-threshold:3}")
    private int restartThreshold;

    @Value("${dashboard.alerts.cpu-threshold-millis:800}")
    private double cpuThresholdMillis;

    public DashboardService(PipelineRepository pipelineRepository,
                            DeploymentRepository deploymentRepository,
                            PodRepository podRepository,
                            DockerImageRepository dockerImageRepository,
                            AlertRepository alertRepository,
                            TimelineEventRepository timelineEventRepository,
                            DeploymentLogRepository deploymentLogRepository,
                            JenkinsService jenkinsService,
                            DockerHubService dockerHubService,
                            IntegrationService integrationService) {
        this.pipelineRepository = pipelineRepository;
        this.deploymentRepository = deploymentRepository;
        this.podRepository = podRepository;
        this.dockerImageRepository = dockerImageRepository;
        this.alertRepository = alertRepository;
        this.timelineEventRepository = timelineEventRepository;
        this.deploymentLogRepository = deploymentLogRepository;
        this.jenkinsService = jenkinsService;
        this.dockerHubService = dockerHubService;
        this.integrationService = integrationService;
    }

    /** Resolves the cluster, Jenkins and registry this user's dashboard reads. */
    public DashboardSources sourcesFor(User user) {
        return new DashboardSources(
                integrationService.clusterClient(user),
                integrationService.jenkinsTarget(user),
                integrationService.registryTarget(user));
    }

    // ------------------------------------------------------------------
    // one call the dashboard polls
    // ------------------------------------------------------------------

    public Map<String, Object> getOverview(String namespace, User user) {
        DashboardSources sources = sourcesFor(user);
        ClusterClient cluster = sources.cluster();

        ClusterInfo clusterInfo = cluster.getClusterInfo();
        boolean liveCluster = clusterInfo.isConnected();

        List<Deployment> deployments = liveCluster
                ? cluster.getDeployments(namespace) : deploymentRepository.findAll();
        List<Pod> pods = liveCluster
                ? cluster.getPods(namespace) : podRepository.findAll();
        List<Pipeline> pipelines = getBuildHistory(sources);
        List<DockerImage> images = getImages(sources);
        List<NodeInfo> nodes = cluster.getNodes();
        List<ClusterEvent> events = getTimeline(namespace, sources);
        List<AlertView> alerts = getAlerts(sources, deployments, pods, pipelines, nodes);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("demo", sources.isDemo());
        payload.put("liveCluster", liveCluster);
        payload.put("generatedAt", LocalDateTime.now());
        payload.put("cluster", clusterInfo);
        payload.put("sources", sourceStatuses(clusterInfo, sources));
        payload.put("stats", buildStats(pipelines, pods, deployments, images, nodes));
        payload.put("deployments", deployments);
        payload.put("pods", pods);
        payload.put("pipelines", pipelines);
        payload.put("images", images);
        payload.put("nodes", nodes);
        payload.put("alerts", alerts);
        payload.put("events", events);
        // Everything the Connections page needs, so it rides along with the poll.
        payload.put("connections", integrationService.listViews(user));
        payload.put("secretsPersistent", integrationService.secretsSurviveRestart());
        return payload;
    }

    public List<SourceStatus> sourceStatuses(ClusterInfo cluster, DashboardSources sources) {
        List<SourceStatus> statuses = new ArrayList<>();
        String detail;
        if (cluster.isConnected()) {
            detail = cluster.getServer() + " (" + String.valueOf(cluster.getMode()).toLowerCase() + ")";
        } else {
            detail = cluster.getError() == null ? "Not connected" : cluster.getError();
        }
        statuses.add(new SourceStatus("Kubernetes", cluster.isConnected(), detail));
        statuses.add(jenkinsService.getStatus(sources.jenkins()));
        statuses.add(dockerHubService.getStatus(sources.registry()));
        return statuses;
    }

    // ------------------------------------------------------------------
    // sections
    // ------------------------------------------------------------------

    public List<Pipeline> getBuildHistory(DashboardSources sources) {
        List<Pipeline> live = jenkinsService.getBuilds(sources.jenkins());
        if (!live.isEmpty()) {
            return live;
        }
        if (sources.isJenkinsConfigured()) {
            return new ArrayList<>();
        }
        return pipelineRepository.findAllByOrderByTimestampDesc();
    }

    public List<Deployment> getDeployments(String namespace, DashboardSources sources) {
        if (sources.isClusterLive()) {
            return sources.cluster().getDeployments(namespace);
        }
        return deploymentRepository.findAll();
    }

    public List<Pod> getPods(String namespace, DashboardSources sources) {
        if (sources.isClusterLive()) {
            return sources.cluster().getPods(namespace);
        }
        return podRepository.findAll();
    }

    public List<Pod> getPodsByDeployment(String namespace, Long deploymentId, DashboardSources sources) {
        List<Pod> matching = new ArrayList<>();
        for (Pod pod : getPods(namespace, sources)) {
            if (deploymentId.equals(pod.getDeploymentId())) {
                matching.add(pod);
            }
        }
        if (matching.isEmpty() && !sources.isClusterLive()) {
            return podRepository.findByDeploymentId(deploymentId);
        }
        return matching;
    }

    public List<DockerImage> getImages(DashboardSources sources) {
        List<DockerImage> live = dockerHubService.getImages(sources.registry());
        if (!live.isEmpty()) {
            return live;
        }
        if (sources.isRegistryConfigured()) {
            return new ArrayList<>();
        }
        return dockerImageRepository.findAllByOrderByCreatedAtDesc();
    }

    public List<ClusterEvent> getTimeline(String namespace, DashboardSources sources) {
        if (sources.isClusterLive()) {
            return sources.cluster().getEvents(namespace);
        }
        List<ClusterEvent> events = new ArrayList<>();
        for (TimelineEvent stored : timelineEventRepository.findAllByOrderByTimestampDesc()) {
            ClusterEvent event = new ClusterEvent();
            event.setType("Normal");
            event.setReason("Pipeline");
            event.setMessage(stored.getEventDescription());
            event.setObject("demo/timeline");
            event.setNamespace("demo");
            event.setCount(1);
            event.setTimestamp(stored.getTimestamp());
            events.add(event);
        }
        return events;
    }

    /** Logs for a deployment: first matching pod when live, seeded log text otherwise. */
    public String getDeploymentLogs(String namespace, String deploymentName, DashboardSources sources) {
        if (sources.isClusterLive()) {
            ClusterClient cluster = sources.cluster();
            for (Pod pod : cluster.getPods(namespace)) {
                if (pod.getName() != null && pod.getName().startsWith(deploymentName + "-")) {
                    String logs = cluster.getPodLogs(pod.getNamespace(), pod.getName());
                    if (logs != null && !logs.isEmpty()) {
                        return "# pod " + pod.getName() + " (namespace " + pod.getNamespace() + ")\n" + logs;
                    }
                }
            }
            return "No running pod found for deployment '" + deploymentName + "'.";
        }

        for (Deployment deployment : deploymentRepository.findAll()) {
            if (deployment.getApplication().equals(deploymentName)) {
                Optional<DeploymentLog> stored =
                        deploymentLogRepository.findFirstByDeploymentIdOrderByTimestampDesc(deployment.getId());
                if (stored.isPresent()) {
                    return stored.get().getLogContent();
                }
            }
        }
        return "No logs available for '" + deploymentName + "'.";
    }

    public String getPodLogs(String namespace, String podName, String container, int tailLines,
                             boolean previous, DashboardSources sources) {
        if (sources.isClusterLive()) {
            String logs = sources.cluster().getPodLogs(namespace, podName, container, tailLines, previous);
            return logs == null || logs.isEmpty() ? "No logs returned for pod " + podName + "." : logs;
        }
        return "Pod logs need a live cluster. Open Connections and add a cluster to read real logs; "
                + "the dashboard is showing demo data.";
    }

    /** Container names for the log viewer's picker. */
    public List<String> getPodContainers(String namespace, String podName, DashboardSources sources) {
        if (!sources.isClusterLive()) {
            return List.of();
        }
        return sources.cluster().getPodContainers(namespace, podName);
    }

    // ------------------------------------------------------------------
    // alerts
    // ------------------------------------------------------------------

    public List<AlertView> getAlerts(String namespace, DashboardSources sources) {
        List<Deployment> deployments = getDeployments(namespace, sources);
        List<Pod> pods = getPods(namespace, sources);
        return getAlerts(sources, deployments, pods, getBuildHistory(sources), sources.cluster().getNodes());
    }

    private List<AlertView> getAlerts(DashboardSources sources, List<Deployment> deployments, List<Pod> pods,
                                      List<Pipeline> pipelines, List<NodeInfo> nodes) {
        List<AlertView> alerts = new ArrayList<>();

        if (sources.isClusterLive()) {
            for (Pod pod : pods) {
                String status = pod.getStatus() == null ? "" : pod.getStatus().toUpperCase();
                if (status.contains("CRASHLOOP")) {
                    alerts.add(alert("CRITICAL", "Kubernetes",
                            "Pod " + pod.getName() + " is in CrashLoopBackOff", pod.getName()));
                } else if (status.contains("IMAGEPULL") || status.contains("ERRIMAGE")) {
                    alerts.add(alert("CRITICAL", "Kubernetes",
                            "Pod " + pod.getName() + " cannot pull its image (" + status + ")", pod.getName()));
                } else if (status.contains("OOM")) {
                    alerts.add(alert("CRITICAL", "Kubernetes",
                            "Pod " + pod.getName() + " was killed for exceeding its memory limit", pod.getName()));
                } else if ("PENDING".equals(status)) {
                    alerts.add(alert("WARNING", "Kubernetes",
                            "Pod " + pod.getName() + " is still Pending and has not been scheduled", pod.getName()));
                } else if ("FAILED".equals(status)) {
                    alerts.add(alert("CRITICAL", "Kubernetes",
                            "Pod " + pod.getName() + " has failed", pod.getName()));
                }

                if (pod.getRestartCount() != null && pod.getRestartCount() >= restartThreshold) {
                    alerts.add(alert("WARNING", "Kubernetes",
                            "Pod " + pod.getName() + " has restarted " + pod.getRestartCount() + " times",
                            pod.getName()));
                }
                if (pod.getCpuUsage() != null && pod.getCpuUsage() >= cpuThresholdMillis) {
                    alerts.add(alert("WARNING", "Kubernetes",
                            "Pod " + pod.getName() + " is using " + pod.getCpuUsage() + "m CPU", pod.getName()));
                }
            }

            for (Deployment deployment : deployments) {
                if ("DEGRADED".equals(deployment.getStatus())) {
                    alerts.add(alert("CRITICAL", "Kubernetes",
                            "Deployment " + deployment.getApplication() + " has no available replicas",
                            deployment.getApplication()));
                } else if ("ROLLING_UPDATE".equals(deployment.getStatus())) {
                    alerts.add(alert("INFO", "Kubernetes",
                            "Deployment " + deployment.getApplication() + " is rolling out ("
                                    + deployment.getAvailableReplicas() + "/" + deployment.getReplicas() + " ready)",
                            deployment.getApplication()));
                }
            }

            for (NodeInfo node : nodes) {
                if (!"Ready".equalsIgnoreCase(node.getStatus())) {
                    alerts.add(alert("CRITICAL", "Kubernetes",
                            "Node " + node.getName() + " is " + node.getStatus(), node.getName()));
                }
            }
        }

        for (Pipeline pipeline : pipelines) {
            if ("FAILURE".equalsIgnoreCase(pipeline.getStatus()) || "FAILED".equalsIgnoreCase(pipeline.getStatus())) {
                alerts.add(new AlertView(null,
                        "Build #" + pipeline.getBuildNumber() + " of " + pipeline.getPipelineName() + " failed",
                        "WARNING", "Jenkins", pipeline.getPipelineName(), pipeline.getTimestamp(), false));
            }
        }

        if (!sources.isClusterLive() && !sources.isJenkinsConfigured()) {
            for (Alert stored : alertRepository.findByResolvedFalseOrderByCreatedAtDesc()) {
                alerts.add(new AlertView(stored.getId(), stored.getMessage(), stored.getSeverity(),
                        "Demo data", null, stored.getCreatedAt(), true));
            }
        }

        alerts.sort(Comparator.comparingInt((AlertView a) -> severityRank(a.getSeverity()))
                .thenComparing(AlertView::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return alerts;
    }

    private int severityRank(String severity) {
        if (severity == null) {
            return 3;
        }
        switch (severity.toUpperCase()) {
            case "CRITICAL":
                return 0;
            case "WARNING":
                return 1;
            case "INFO":
                return 2;
            default:
                return 3;
        }
    }

    private AlertView alert(String severity, String source, String message, String target) {
        return new AlertView(null, message, severity, source, target, LocalDateTime.now(), false);
    }

    @Transactional
    public boolean resolveAlert(Long alertId) {
        Optional<Alert> alertOpt = alertRepository.findById(alertId);
        if (alertOpt.isPresent()) {
            Alert alert = alertOpt.get();
            alert.setResolved(true);
            alertRepository.save(alert);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // stats
    // ------------------------------------------------------------------

    public Map<String, Object> getStats(String namespace, DashboardSources sources) {
        return buildStats(getBuildHistory(sources), getPods(namespace, sources),
                getDeployments(namespace, sources), getImages(sources), sources.cluster().getNodes());
    }

    private Map<String, Object> buildStats(List<Pipeline> pipelines, List<Pod> pods,
                                           List<Deployment> deployments, List<DockerImage> images,
                                           List<NodeInfo> nodes) {
        long successBuilds = 0;
        long failedBuilds = 0;
        long runningBuilds = 0;
        long durationSum = 0;
        long durationCount = 0;

        for (Pipeline pipeline : pipelines) {
            String status = pipeline.getStatus() == null ? "" : pipeline.getStatus().toUpperCase();
            if (status.equals("SUCCESS")) {
                successBuilds++;
            } else if (status.equals("FAILURE") || status.equals("FAILED") || status.equals("UNSTABLE")) {
                failedBuilds++;
            } else if (status.equals("RUNNING") || status.equals("PENDING")) {
                runningBuilds++;
            }
            if (pipeline.getDuration() != null && pipeline.getDuration() > 0) {
                durationSum += pipeline.getDuration();
                durationCount++;
            }
        }

        long runningPods = 0;
        long failedPods = 0;
        long pendingPods = 0;
        long totalRestarts = 0;
        double cpuTotal = 0;
        double memoryTotal = 0;

        for (Pod pod : pods) {
            String status = pod.getStatus() == null ? "" : pod.getStatus().toUpperCase();
            if (status.equals("RUNNING") || status.equals("SUCCEEDED") || status.equals("COMPLETED")) {
                runningPods++;
            } else if (status.equals("PENDING") || status.contains("CONTAINERCREATING")) {
                pendingPods++;
            } else {
                failedPods++;
            }
            totalRestarts += pod.getRestartCount() == null ? 0 : pod.getRestartCount();
            cpuTotal += pod.getCpuUsage() == null ? 0 : pod.getCpuUsage();
            memoryTotal += pod.getMemoryUsage() == null ? 0 : pod.getMemoryUsage();
        }

        long completed = successBuilds + failedBuilds;
        double successRate = completed == 0 ? 0.0 : (successBuilds * 100.0) / completed;
        double averageDuration = durationCount == 0 ? 0.0 : (double) durationSum / durationCount;

        Map<String, Object> stats = new HashMap<>();
        stats.put("totalPipelines", pipelines.size());
        stats.put("successBuilds", successBuilds);
        stats.put("failedBuilds", failedBuilds);
        stats.put("runningBuilds", runningBuilds);
        stats.put("successRate", Math.round(successRate * 10.0) / 10.0);
        stats.put("averageBuildSeconds", Math.round(averageDuration));
        stats.put("totalPods", pods.size());
        stats.put("runningPods", runningPods);
        stats.put("pendingPods", pendingPods);
        stats.put("failedPods", failedPods);
        stats.put("totalRestarts", totalRestarts);
        stats.put("cpuMillis", Math.round(cpuTotal));
        stats.put("memoryMi", Math.round(memoryTotal));
        stats.put("totalDeployments", deployments.size());
        stats.put("totalImages", images.size());
        stats.put("totalNodes", nodes.size());
        return stats;
    }
}
