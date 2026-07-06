package com.devops.dashboard.service;

import com.devops.dashboard.model.*;
import com.devops.dashboard.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
    private final KubernetesService kubernetesService;

    @Autowired
    public DashboardService(
            PipelineRepository pipelineRepository,
            DeploymentRepository deploymentRepository,
            PodRepository podRepository,
            DockerImageRepository dockerImageRepository,
            AlertRepository alertRepository,
            TimelineEventRepository timelineEventRepository,
            DeploymentLogRepository deploymentLogRepository,
            JenkinsService jenkinsService,
            DockerHubService dockerHubService,
            KubernetesService kubernetesService) {
        this.pipelineRepository = pipelineRepository;
        this.deploymentRepository = deploymentRepository;
        this.podRepository = podRepository;
        this.dockerImageRepository = dockerImageRepository;
        this.alertRepository = alertRepository;
        this.timelineEventRepository = timelineEventRepository;
        this.deploymentLogRepository = deploymentLogRepository;
        this.jenkinsService = jenkinsService;
        this.dockerHubService = dockerHubService;
        this.kubernetesService = kubernetesService;
    }

    public Map<String, Object> getStats() {
        List<Pipeline> pipelines = getBuildHistory();
        List<Pod> pods = getPods();

        long totalPipelines = pipelines.size();
        long successBuilds = pipelines.stream().filter(p -> "SUCCESS".equalsIgnoreCase(p.getStatus())).count();
        long failedBuilds = pipelines.stream().filter(p -> "FAILED".equalsIgnoreCase(p.getStatus())).count();
        long runningBuilds = pipelines.stream().filter(p -> "RUNNING".equalsIgnoreCase(p.getStatus())).count();

        long totalPods = pods.size();
        long runningPods = pods.stream().filter(p -> "RUNNING".equalsIgnoreCase(p.getStatus())).count();
        long failedPods = pods.stream().filter(p -> 
            "CRASH_LOOP_BACK_OFF".equalsIgnoreCase(p.getStatus()) || 
            "IMAGE_PULL_BACK_OFF".equalsIgnoreCase(p.getStatus())
        ).count();

        long totalImages = getImages().size();

        double successRate = 0.0;
        long completedBuilds = successBuilds + failedBuilds;
        if (completedBuilds > 0) {
            successRate = ((double) successBuilds / completedBuilds) * 100.0;
        }

        Map<String, Object> stats = new HashMap<>();
        stats.put("totalPipelines", totalPipelines);
        stats.put("successBuilds", successBuilds);
        stats.put("failedBuilds", failedBuilds);
        stats.put("runningBuilds", runningBuilds);
        stats.put("totalPods", totalPods);
        stats.put("runningPods", runningPods);
        stats.put("failedPods", failedPods);
        stats.put("totalImages", totalImages);
        stats.put("successRate", Math.round(successRate * 10.0) / 10.0); // round to 1 decimal place

        return stats;
    }

    public List<Pipeline> getBuildHistory() {
        List<Pipeline> liveBuilds = jenkinsService.getBuilds();
        if (!liveBuilds.isEmpty()) {
            return liveBuilds;
        }
        return pipelineRepository.findAllByOrderByTimestampDesc();
    }

    public List<Deployment> getDeployments() {
        List<Deployment> liveDeployments = kubernetesService.getDeployments();
        if (!liveDeployments.isEmpty()) {
            return liveDeployments;
        }
        return deploymentRepository.findAll();
    }

    public List<Pod> getPods() {
        List<Pod> livePods = kubernetesService.getPods();
        if (!livePods.isEmpty()) {
            List<Deployment> deployments = getDeployments();
            for (Pod pod : livePods) {
                deployments.stream()
                        .filter(d -> pod.getName().startsWith(d.getApplication()))
                        .findFirst()
                        .ifPresent(d -> pod.setDeploymentId(d.getId()));
            }
            return livePods;
        }
        return podRepository.findAll();
    }

    public List<Pod> getPodsByDeployment(Long deploymentId) {
        List<Pod> pods = getPods();
        boolean hasMappablePods = pods.stream().anyMatch(p -> p.getDeploymentId() != null);
        if (hasMappablePods) {
            return pods.stream()
                    .filter(p -> deploymentId.equals(p.getDeploymentId()))
                    .toList();
        }
        return podRepository.findByDeploymentId(deploymentId);
    }

    public List<DockerImage> getImages() {
        List<DockerImage> liveImages = dockerHubService.getImages();
        if (!liveImages.isEmpty()) {
            return liveImages;
        }
        return dockerImageRepository.findAllByOrderByCreatedAtDesc();
    }

    public List<Alert> getActiveAlerts() {
        return alertRepository.findByResolvedFalseOrderByCreatedAtDesc();
    }

    public List<Alert> getAllAlerts() {
        return alertRepository.findAllByOrderByCreatedAtDesc();
    }

    public List<TimelineEvent> getTimelineEvents() {
        return timelineEventRepository.findAllByOrderByTimestampDesc();
    }

    public String getDeploymentLogs(Long deploymentId) {
        Optional<Deployment> depOpt = deploymentRepository.findById(deploymentId);
        if (depOpt.isPresent()) {
            String appName = depOpt.get().getApplication();
            List<Pod> livePods = getPods();
            boolean hasLivePods = livePods.stream().anyMatch(p -> p.getDeploymentId() != null);
            if (hasLivePods) {
                Optional<Pod> matchingPod = livePods.stream()
                        .filter(p -> deploymentId.equals(p.getDeploymentId()))
                        .findFirst();
                if (matchingPod.isPresent()) {
                    String logs = kubernetesService.getLogs(matchingPod.get().getName());
                    if (logs != null) {
                        return logs;
                    }
                }
            }
        }

        Optional<DeploymentLog> log = deploymentLogRepository.findFirstByDeploymentIdOrderByTimestampDesc(deploymentId);
        if (log.isPresent()) {
            return log.get().getLogContent();
        }
        return "No logs available for deployment ID: " + deploymentId;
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
}
