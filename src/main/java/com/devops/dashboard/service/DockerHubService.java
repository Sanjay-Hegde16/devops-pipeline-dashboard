package com.devops.dashboard.service;

import com.devops.dashboard.model.DockerImage;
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

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads image tags from Docker Hub.
 *
 * <p>{@code docker.repository} accepts a comma separated list, so several
 * images built by the same pipeline can be shown together. A Docker Hub
 * personal access token in {@code docker.token} unlocks private repositories.</p>
 */
@Service
public class DockerHubService {

    private static final Logger log = LoggerFactory.getLogger(DockerHubService.class);
    private static final String HUB_API = "https://hub.docker.com/v2/repositories";

    @Value("${docker.username:}")
    private String username;

    @Value("${docker.repository:}")
    private String repositories;

    @Value("${docker.token:}")
    private String token;

    @Value("${docker.max-tags:15}")
    private int maxTags;

    private final RestTemplate restTemplate;

    public DockerHubService(RestTemplateBuilder restTemplateBuilder) {
        this.restTemplate = restTemplateBuilder
                .setConnectTimeout(Duration.ofSeconds(6))
                .setReadTimeout(Duration.ofSeconds(10))
                .build();
    }

    public boolean isConfigured() {
        return hasText(username) && hasText(repositories);
    }

    public SourceStatus getStatus() {
        if (!isConfigured()) {
            return new SourceStatus("Docker Hub", false, "Not configured (set DOCKER_USERNAME and DOCKER_REPOSITORY)");
        }
        boolean reachable = !getImages().isEmpty();
        return new SourceStatus("Docker Hub", reachable,
                reachable ? username + "/" + repositories : "No tags returned for " + username + "/" + repositories);
    }

    @SuppressWarnings("unchecked")
    public List<DockerImage> getImages() {
        if (!isConfigured()) {
            return Collections.emptyList();
        }

        List<DockerImage> images = new ArrayList<>();
        for (String repository : repositories.split(",")) {
            String repo = repository.trim();
            if (repo.isEmpty()) {
                continue;
            }
            String url = String.format("%s/%s/%s/tags?page_size=%d&ordering=last_updated",
                    HUB_API, username.trim(), repo, Math.max(1, maxTags));

            Map<String, Object> body = get(url);
            if (body == null) {
                continue;
            }
            Object results = body.get("results");
            if (!(results instanceof List)) {
                continue;
            }
            for (Object tagObject : (List<Object>) results) {
                if (!(tagObject instanceof Map)) {
                    continue;
                }
                Map<String, Object> tag = (Map<String, Object>) tagObject;
                DockerImage image = new DockerImage();
                image.setId(null);
                image.setImageName(username.trim() + "/" + repo);
                image.setTag(String.valueOf(tag.get("name")));

                long sizeBytes = tag.get("full_size") instanceof Number
                        ? ((Number) tag.get("full_size")).longValue() : 0L;
                image.setSize(String.format(Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0)));

                Object lastUpdated = tag.get("last_updated");
                LocalDateTime updatedAt = LocalDateTime.now();
                if (lastUpdated != null) {
                    try {
                        updatedAt = LocalDateTime.ofInstant(Instant.parse(String.valueOf(lastUpdated)),
                                ZoneId.systemDefault());
                    } catch (Exception ignored) {
                        // keep the default
                    }
                }
                image.setCreatedAt(updatedAt);
                images.add(image);
            }
        }
        images.sort(Comparator.comparing(DockerImage::getCreatedAt,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return images;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> get(String url) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
            if (hasText(token)) {
                headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token.trim());
            }
            ResponseEntity<Map> response = restTemplate.exchange(url, HttpMethod.GET,
                    new HttpEntity<>(headers), Map.class);
            if (response.getStatusCode().is2xxSuccessful()) {
                return response.getBody();
            }
        } catch (Exception e) {
            log.debug("Docker Hub request failed for {}: {}", url, e.getMessage());
        }
        return null;
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
