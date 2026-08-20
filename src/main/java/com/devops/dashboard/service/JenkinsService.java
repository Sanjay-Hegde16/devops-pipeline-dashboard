package com.devops.dashboard.service;

import com.devops.dashboard.model.Pipeline;
import com.devops.dashboard.model.dto.SourceStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Reads build history from Jenkins.
 *
 * <p>One or more jobs can be listed in {@code jenkins.job} (comma separated).
 * If the property is empty the service asks Jenkins for the jobs it can see and
 * reads the most recent builds of each.</p>
 */
@Service
public class JenkinsService {

    private static final Logger log = LoggerFactory.getLogger(JenkinsService.class);

    private static final String BUILD_TREE =
            "builds[number,result,duration,estimatedDuration,timestamp,building,displayName,"
                    + "actions[causes[shortDescription,userId,userName],lastBuiltRevision[branch[name]]]]";

    @Value("${jenkins.url:}")
    private String jenkinsUrl;

    @Value("${jenkins.username:}")
    private String username;

    @Value("${jenkins.token:}")
    private String token;

    @Value("${jenkins.job:}")
    private String jobs;

    @Value("${jenkins.max-builds:20}")
    private int maxBuilds;

    private final RestTemplate restTemplate;

    public JenkinsService(RestTemplateBuilder restTemplateBuilder) {
        this.restTemplate = restTemplateBuilder
                .setConnectTimeout(Duration.ofSeconds(6))
                .setReadTimeout(Duration.ofSeconds(10))
                .build();
    }

    public boolean isConfigured() {
        return hasText(jenkinsUrl);
    }

    public SourceStatus getStatus() {
        if (!isConfigured()) {
            return new SourceStatus("Jenkins", false, "Not configured (set JENKINS_URL)");
        }
        Map<String, Object> root = get(baseUrl() + "/api/json?tree=jobs[name]");
        if (root == null) {
            return new SourceStatus("Jenkins", false, "Cannot reach " + baseUrl());
        }
        return new SourceStatus("Jenkins", true, baseUrl());
    }

    public List<Pipeline> getBuilds() {
        if (!isConfigured()) {
            return Collections.emptyList();
        }
        List<String> jobNames = resolveJobNames();
        if (jobNames.isEmpty()) {
            return Collections.emptyList();
        }

        List<Pipeline> pipelines = new ArrayList<>();
        for (String job : jobNames) {
            pipelines.addAll(buildsForJob(job));
        }
        pipelines.sort(Comparator.comparing(Pipeline::getTimestamp,
                Comparator.nullsLast(Comparator.reverseOrder())));
        if (pipelines.size() > maxBuilds) {
            return new ArrayList<>(pipelines.subList(0, maxBuilds));
        }
        return pipelines;
    }

    @SuppressWarnings("unchecked")
    private List<String> resolveJobNames() {
        if (hasText(jobs)) {
            List<String> names = new ArrayList<>();
            for (String job : jobs.split(",")) {
                if (hasText(job)) {
                    names.add(job.trim());
                }
            }
            return names;
        }
        Map<String, Object> root = get(baseUrl() + "/api/json?tree=jobs[name]");
        List<String> names = new ArrayList<>();
        if (root != null && root.get("jobs") instanceof List) {
            for (Object jobObject : (List<Object>) root.get("jobs")) {
                if (jobObject instanceof Map) {
                    Object name = ((Map<String, Object>) jobObject).get("name");
                    if (name != null) {
                        names.add(String.valueOf(name));
                    }
                }
            }
        }
        return names;
    }

    @SuppressWarnings("unchecked")
    private List<Pipeline> buildsForJob(String job) {
        // No {0,n} range in the tree query: RestTemplate would read the braces as
        // URI template variables. The list is trimmed below instead.
        String url = String.format("%s/job/%s/api/json?tree=%s", baseUrl(), encodeJobPath(job), BUILD_TREE);
        Map<String, Object> root = get(url);
        if (root == null) {
            return Collections.emptyList();
        }

        List<Pipeline> pipelines = new ArrayList<>();
        Object buildsObject = root.get("builds");
        if (!(buildsObject instanceof List)) {
            return pipelines;
        }

        for (Object buildObject : (List<Object>) buildsObject) {
            if (!(buildObject instanceof Map)) {
                continue;
            }
            if (pipelines.size() >= Math.max(1, maxBuilds)) {
                break;
            }
            Map<String, Object> build = (Map<String, Object>) buildObject;

            Pipeline pipeline = new Pipeline();
            pipeline.setId(null);
            pipeline.setPipelineName(job);
            pipeline.setBuildNumber(intValue(build.get("number"), 0));

            boolean building = Boolean.TRUE.equals(build.get("building"));
            String result = build.get("result") == null ? null : String.valueOf(build.get("result"));
            pipeline.setStatus(building ? "RUNNING" : (result == null ? "PENDING" : result));

            long durationMillis = longValue(build.get("duration"), 0L);
            if (building) {
                long started = longValue(build.get("timestamp"), System.currentTimeMillis());
                durationMillis = Math.max(0L, System.currentTimeMillis() - started);
            }
            pipeline.setDuration(durationMillis / 1000L);

            long timestamp = longValue(build.get("timestamp"), System.currentTimeMillis());
            pipeline.setTimestamp(LocalDateTime.ofInstant(Instant.ofEpochMilli(timestamp), ZoneId.systemDefault()));

            pipeline.setBranch(branchOf(build));
            pipeline.setTriggeredBy(triggerOf(build));
            pipelines.add(pipeline);
        }
        return pipelines;
    }

    @SuppressWarnings("unchecked")
    private String branchOf(Map<String, Object> build) {
        for (Object actionObject : listOf(build.get("actions"))) {
            if (!(actionObject instanceof Map)) {
                continue;
            }
            Object revision = ((Map<String, Object>) actionObject).get("lastBuiltRevision");
            if (revision instanceof Map) {
                Object branches = ((Map<String, Object>) revision).get("branch");
                for (Object branchObject : listOf(branches)) {
                    if (branchObject instanceof Map) {
                        Object name = ((Map<String, Object>) branchObject).get("name");
                        if (name != null) {
                            String branch = String.valueOf(name);
                            return branch.startsWith("refs/remotes/") ? branch.substring(13) : branch;
                        }
                    }
                }
            }
        }
        return "-";
    }

    @SuppressWarnings("unchecked")
    private String triggerOf(Map<String, Object> build) {
        for (Object actionObject : listOf(build.get("actions"))) {
            if (!(actionObject instanceof Map)) {
                continue;
            }
            Object causes = ((Map<String, Object>) actionObject).get("causes");
            for (Object causeObject : listOf(causes)) {
                if (causeObject instanceof Map) {
                    Map<String, Object> cause = (Map<String, Object>) causeObject;
                    if (cause.get("userName") != null) {
                        return String.valueOf(cause.get("userName"));
                    }
                    if (cause.get("shortDescription") != null) {
                        return String.valueOf(cause.get("shortDescription"));
                    }
                }
            }
        }
        return "unknown";
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> get(String url) {
        try {
            HttpHeaders headers = new HttpHeaders();
            if (hasText(username) && hasText(token)) {
                String auth = username.trim() + ":" + token.trim();
                headers.set(HttpHeaders.AUTHORIZATION, "Basic "
                        + Base64.getEncoder().encodeToString(auth.getBytes(StandardCharsets.UTF_8)));
            }
            headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
            ResponseEntity<Map> response = restTemplate.exchange(url, HttpMethod.GET,
                    new HttpEntity<>(headers), Map.class);
            if (response.getStatusCode().is2xxSuccessful()) {
                return response.getBody();
            }
        } catch (Exception e) {
            log.debug("Jenkins request failed for {}: {}", url, e.getMessage());
        }
        return null;
    }

    /** Supports folder paths such as "team/service-pipeline". */
    private String encodeJobPath(String job) {
        String[] parts = job.split("/");
        StringBuilder path = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) {
                continue;
            }
            if (path.length() > 0) {
                path.append("/job/");
            }
            path.append(parts[i]);
        }
        return path.toString();
    }

    private String baseUrl() {
        String url = jenkinsUrl.trim();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    @SuppressWarnings("unchecked")
    private List<Object> listOf(Object value) {
        return value instanceof List ? (List<Object>) value : Collections.emptyList();
    }

    private int intValue(Object value, int fallback) {
        return value instanceof Number ? ((Number) value).intValue() : fallback;
    }

    private long longValue(Object value, long fallback) {
        return value instanceof Number ? ((Number) value).longValue() : fallback;
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
