package com.devops.dashboard.service;

import com.devops.dashboard.model.DockerImage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
public class DockerHubService {

    @Value("${docker.username:}")
    private String username;

    @Value("${docker.repository:}")
    private String repository;

    private final RestTemplate restTemplate;

    public DockerHubService(RestTemplateBuilder restTemplateBuilder) {
        this.restTemplate = restTemplateBuilder.build();
    }

    @SuppressWarnings("unchecked")
    public List<DockerImage> getImages() {
        if (username == null || username.trim().isEmpty() || repository == null || repository.trim().isEmpty()) {
            return Collections.emptyList();
        }

        try {
            String url = String.format("https://hub.docker.com/v2/repositories/%s/%s/tags/", username, repository);
            ResponseEntity<Map> response = restTemplate.getForEntity(url, Map.class);

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                List<Map<String, Object>> tagsJson = (List<Map<String, Object>>) response.getBody().get("results");
                List<DockerImage> images = new ArrayList<>();

                if (tagsJson != null) {
                    for (Map<String, Object> tag : tagsJson) {
                        DockerImage img = new DockerImage();
                        img.setId(null);
                        img.setImageName(repository);
                        
                        String tagName = (String) tag.get("name");
                        img.setTag(tagName);

                        Long sizeBytes = tag.get("full_size") != null ? ((Number) tag.get("full_size")).longValue() : 0L;
                        double sizeMB = sizeBytes / (1024.0 * 1024.0);
                        img.setSize(String.format(Locale.US, "%.1fMB", sizeMB));

                        String lastUpdated = (String) tag.get("last_updated");
                        if (lastUpdated != null) {
                            // Docker Hub format: "2026-07-06T12:00:00.123456Z"
                            Instant instant = Instant.parse(lastUpdated);
                            img.setCreatedAt(LocalDateTime.ofInstant(instant, ZoneId.systemDefault()));
                        } else {
                            img.setCreatedAt(LocalDateTime.now());
                        }

                        images.add(img);
                    }
                }
                return images;
            }
        } catch (Exception e) {
            System.err.println("Failed to fetch live image tags from Docker Hub: " + e.getMessage());
        }
        return Collections.emptyList();
    }
}
