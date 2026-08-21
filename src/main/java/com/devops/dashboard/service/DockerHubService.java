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
 * <p>As with Jenkins, every read takes the {@link RegistryTarget} to use, so the
 * startup configuration and the accounts users connect in the browser go through
 * the same code. A personal access token unlocks private repositories.</p>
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

    public RegistryTarget configuredTarget() {
        return new RegistryTarget(username, repositories, token, maxTags);
    }

    public int defaultMaxTags() {
        return maxTags;
    }

    public boolean isConfigured() {
        return configuredTarget().isConfigured();
    }

    public SourceStatus getStatus() {
        return getStatus(configuredTarget());
    }

    public List<DockerImage> getImages() {
        return getImages(configuredTarget());
    }

    // ------------------------------------------------------------------
    // target driven reads
    // ------------------------------------------------------------------

    public SourceStatus getStatus(RegistryTarget target) {
        if (target == null || !target.isConfigured()) {
            return new SourceStatus("Docker Hub", false, "Not connected");
        }
        boolean reachable = !getImages(target).isEmpty();
        return new SourceStatus("Docker Hub", reachable,
                reachable ? target.describe() : "No tags returned for " + target.describe());
    }

    /**
     * Checks one Docker Hub account.
     *
     * @return null when tags came back, otherwise the reason they did not
     */
    public String verify(RegistryTarget target) {
        if (target == null || !target.isConfigured()) {
            return "A Docker Hub user and at least one repository are required.";
        }
        if (getImages(target).isEmpty()) {
            return "No tags were returned for " + target.describe()
                    + ". Check the names, and add an access token for a private repository.";
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public List<DockerImage> getImages(RegistryTarget target) {
        if (target == null || !target.isConfigured()) {
            return Collections.emptyList();
        }

        List<DockerImage> images = new ArrayList<>();
        for (String repository : target.repositories().split(",")) {
            String repo = repository.trim();
            if (repo.isEmpty()) {
                continue;
            }
            String url = String.format("%s/%s/%s/tags?page_size=%d&ordering=last_updated",
                    HUB_API, target.owner(), repo, target.tags());

            Map<String, Object> body = get(target, url);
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
                image.setImageName(target.owner() + "/" + repo);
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

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Map<String, Object> get(RegistryTarget target, String url) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
            if (target.token() != null && !target.token().trim().isEmpty()) {
                headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + target.token().trim());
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
}
