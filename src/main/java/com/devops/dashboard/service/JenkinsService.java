package com.devops.dashboard.service;

import com.devops.dashboard.model.Pipeline;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

@Service
public class JenkinsService {

    @Value("${jenkins.url:}")
    private String jenkinsUrl;

    @Value("${jenkins.username:}")
    private String username;

    @Value("${jenkins.token:}")
    private String token;

    @Value("${jenkins.job:}")
    private String jobName;

    private final RestTemplate restTemplate;

    public JenkinsService(RestTemplateBuilder restTemplateBuilder) {
        this.restTemplate = restTemplateBuilder.build();
    }

    @SuppressWarnings("unchecked")
    public List<Pipeline> getBuilds() {
        if (jenkinsUrl == null || jenkinsUrl.trim().isEmpty() || jobName == null || jobName.trim().isEmpty()) {
            return Collections.emptyList();
        }

        try {
            String url = String.format("%s/job/%s/api/json?tree=builds[number,result,duration,timestamp]", jenkinsUrl, jobName);
            
            HttpHeaders headers = new HttpHeaders();
            if (username != null && !username.trim().isEmpty() && token != null && !token.trim().isEmpty()) {
                String auth = username + ":" + token;
                byte[] encodedAuth = Base64.getEncoder().encode(auth.getBytes(StandardCharsets.US_ASCII));
                String authHeader = "Basic " + new String(encodedAuth);
                headers.set("Authorization", authHeader);
            }
            headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
            HttpEntity<String> entity = new HttpEntity<>(headers);

            ResponseEntity<Map> response = restTemplate.exchange(url, HttpMethod.GET, entity, Map.class);
            if (response.getStatusCode() == HttpStatus.OK && response.getBody() != null) {
                List<Map<String, Object>> buildsJson = (List<Map<String, Object>>) response.getBody().get("builds");
                List<Pipeline> pipelines = new ArrayList<>();

                if (buildsJson != null) {
                    for (Map<String, Object> build : buildsJson) {
                        Pipeline p = new Pipeline();
                        p.setId(null);
                        p.setBuildNumber((Integer) build.get("number"));
                        p.setPipelineName(jobName);
                        
                        String result = (String) build.get("result");
                        p.setStatus(result != null ? result : "RUNNING");

                        Long duration = build.get("duration") != null ? ((Number) build.get("duration")).longValue() / 1000L : 0L;
                        p.setDuration(duration);

                        Long timestamp = build.get("timestamp") != null ? ((Number) build.get("timestamp")).longValue() : System.currentTimeMillis();
                        p.setTimestamp(LocalDateTime.ofInstant(Instant.ofEpochMilli(timestamp), ZoneId.systemDefault()));

                        p.setBranch("main");
                        p.setTriggeredBy("git_push");

                        pipelines.add(p);
                    }
                }
                return pipelines;
            }
        } catch (Exception e) {
            System.err.println("Failed to fetch live builds from Jenkins: " + e.getMessage());
        }
        return Collections.emptyList();
    }
}
