package com.devops.dashboard.service;

import com.devops.dashboard.k8s.ClusterClient;
import com.devops.dashboard.k8s.ClusterClientRegistry;
import com.devops.dashboard.k8s.KubeConnection;
import com.devops.dashboard.k8s.KubeConnectionFactory;
import com.devops.dashboard.model.Integration;
import com.devops.dashboard.model.User;
import com.devops.dashboard.model.dto.IntegrationForm;
import com.devops.dashboard.model.dto.IntegrationView;
import com.devops.dashboard.repository.IntegrationRepository;
import com.devops.dashboard.security.SecretCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Owns the connections users create in the browser.
 *
 * <p>Everything here is scoped to one user: a lookup by id also matches on the
 * owner, so nobody can read or edit somebody else's cluster by guessing a
 * number. Secrets are encrypted on the way in and decrypted only when a read is
 * actually made against the remote system.</p>
 *
 * <p>Resolution order for what the dashboard shows: the user's active connection
 * of that type, and failing that whatever was configured at startup. A developer
 * who connects nothing still sees the cluster the operator configured, and the
 * seeded demo rows when there is none.</p>
 */
@Service
public class IntegrationService {

    private static final Logger log = LoggerFactory.getLogger(IntegrationService.class);

    private static final int MAX_KUBECONFIG_CHARS = 256_000;

    private final IntegrationRepository repository;
    private final SecretCipher cipher;
    private final KubeConnectionFactory connectionFactory;
    private final ClusterClientRegistry registry;
    private final KubernetesService kubernetesService;
    private final JenkinsService jenkinsService;
    private final DockerHubService dockerHubService;

    public IntegrationService(IntegrationRepository repository,
                              SecretCipher cipher,
                              KubeConnectionFactory connectionFactory,
                              ClusterClientRegistry registry,
                              KubernetesService kubernetesService,
                              JenkinsService jenkinsService,
                              DockerHubService dockerHubService) {
        this.repository = repository;
        this.cipher = cipher;
        this.connectionFactory = connectionFactory;
        this.registry = registry;
        this.kubernetesService = kubernetesService;
        this.jenkinsService = jenkinsService;
        this.dockerHubService = dockerHubService;
    }

    // ------------------------------------------------------------------
    // reading
    // ------------------------------------------------------------------

    public List<Integration> list(User owner) {
        if (owner == null || owner.getId() == null) {
            return List.of();
        }
        return repository.findByOwnerIdOrderByTypeAscNameAsc(owner.getId());
    }

    public List<IntegrationView> listViews(User owner) {
        List<IntegrationView> views = new ArrayList<>();
        for (Integration integration : list(owner)) {
            views.add(view(integration));
        }
        return views;
    }

    public Integration require(User owner, Long id) {
        if (owner == null || owner.getId() == null) {
            throw new IllegalArgumentException("Sign in again to manage connections.");
        }
        return repository.findByIdAndOwnerId(id, owner.getId())
                .orElseThrow(() -> new IllegalArgumentException("That connection does not exist."));
    }

    public Optional<Integration> active(User owner, Integration.Type type) {
        if (owner == null || owner.getId() == null) {
            return Optional.empty();
        }
        List<Integration> active = repository.findByOwnerIdAndTypeAndActiveTrueOrderByIdDesc(owner.getId(), type);
        // More than one can only happen if two writes raced; the newest wins and
        // the rest are tidied up rather than failing the request.
        if (active.size() > 1) {
            for (int i = 1; i < active.size(); i++) {
                Integration stale = active.get(i);
                stale.setActive(false);
                repository.save(stale);
            }
        }
        return active.isEmpty() ? Optional.empty() : Optional.of(active.get(0));
    }

    public boolean hasConnections(User owner) {
        return owner != null && owner.getId() != null && repository.countByOwnerId(owner.getId()) > 0;
    }

    public boolean secretsSurviveRestart() {
        return !cipher.isEphemeral();
    }

    // ------------------------------------------------------------------
    // resolving what to read
    // ------------------------------------------------------------------

    /** The cluster this user's dashboard should read: theirs if set, else the configured one. */
    public ClusterClient clusterClient(User owner) {
        Optional<Integration> chosen = active(owner, Integration.Type.KUBERNETES);
        if (chosen.isEmpty()) {
            return kubernetesService.defaultClient();
        }
        return clientFor(chosen.get());
    }

    ClusterClient clientFor(Integration integration) {
        return registry.get(integration.cacheKey(), () -> connectionFor(integration));
    }

    /** Builds the connection for a stored cluster, decrypting its credentials. */
    KubeConnection connectionFor(Integration integration) {
        if (integration == null || integration.getType() != Integration.Type.KUBERNETES) {
            return KubeConnection.disabled("That connection is not a Kubernetes cluster.");
        }
        String secret = cipher.decrypt(integration.getSecret());
        if (secret == null || secret.isEmpty()) {
            return KubeConnection.disabled("The stored credentials for '" + integration.getName()
                    + "' could not be read. Open Connections and enter them again.");
        }
        if (integration.getAuthMode() == Integration.AuthMode.KUBECONFIG) {
            return connectionFactory.fromKubeconfigText(secret, integration.getContextName(),
                    integration.getNamespace(), integration.isInsecureSkipTlsVerify(),
                    "kubeconfig for '" + integration.getName() + "'");
        }
        return connectionFactory.fromApiToken(integration.getApiUrl(), secret, integration.getCaCert(),
                integration.isInsecureSkipTlsVerify(), integration.getNamespace(),
                integration.getApiUrl() + " (token)");
    }

    public JenkinsTarget jenkinsTarget(User owner) {
        Optional<Integration> chosen = active(owner, Integration.Type.JENKINS);
        if (chosen.isEmpty()) {
            return jenkinsService.configuredTarget();
        }
        Integration integration = chosen.get();
        return new JenkinsTarget(integration.getBaseUrl(), integration.getUsername(),
                cipher.decrypt(integration.getSecret()), integration.getJobs(),
                jenkinsService.defaultMaxBuilds());
    }

    public RegistryTarget registryTarget(User owner) {
        Optional<Integration> chosen = active(owner, Integration.Type.REGISTRY);
        if (chosen.isEmpty()) {
            return dockerHubService.configuredTarget();
        }
        Integration integration = chosen.get();
        return new RegistryTarget(integration.getUsername(), integration.getRepositories(),
                cipher.decrypt(integration.getSecret()), dockerHubService.defaultMaxTags());
    }

    /** Kubeconfig context names, so the UI can offer a choice after an upload. */
    public List<String> contextNames(User owner, Long id) {
        Integration integration = require(owner, id);
        if (integration.getAuthMode() != Integration.AuthMode.KUBECONFIG) {
            return List.of();
        }
        return connectionFactory.contextNames(cipher.decrypt(integration.getSecret()));
    }

    // ------------------------------------------------------------------
    // writing
    // ------------------------------------------------------------------

    @Transactional
    public Integration save(User owner, Long id, IntegrationForm form) {
        if (owner == null || owner.getId() == null) {
            throw new IllegalArgumentException("Sign in again to manage connections.");
        }
        Integration integration = id == null ? new Integration() : require(owner, id);
        Integration.Type type = parseType(form.getType(), integration.getType());
        Integration.AuthMode wantedMode = "KUBECONFIG".equalsIgnoreCase(form.getAuthMode())
                ? Integration.AuthMode.KUBECONFIG
                : Integration.AuthMode.TOKEN;

        // A secret kept from before only makes sense while it is still the same
        // kind of secret: a cluster token is not a kubeconfig or a Jenkins token.
        boolean kindChanged = id != null
                && (integration.getType() != type
                || (type == Integration.Type.KUBERNETES && integration.getAuthMode() != wantedMode));
        if (kindChanged && !hasText(form.getSecret())) {
            throw new IllegalArgumentException("Changing how this connection authenticates needs the new "
                    + "credentials as well.");
        }

        integration.setOwner(owner);
        integration.setType(type);
        integration.setName(limit(trimToDefault(form.getName(), defaultName(type)), 120, "name"));

        if (hasText(form.getSecret())) {
            String secret = form.getSecret().trim();
            if (secret.length() > MAX_KUBECONFIG_CHARS) {
                throw new IllegalArgumentException("That file is too large to be a kubeconfig.");
            }
            integration.setSecret(cipher.encrypt(secret));
        }

        switch (type) {
            case KUBERNETES -> applyCluster(integration, form);
            case JENKINS -> applyJenkins(integration, form);
            case REGISTRY -> applyRegistry(integration, form);
            default -> throw new IllegalArgumentException("Unknown connection type.");
        }

        // A new connection, or one the user ticked, becomes the active choice.
        boolean shouldActivate = form.isActive()
                || active(owner, type).isEmpty();
        integration.setActive(shouldActivate);
        integration.setLastStatus("UNTESTED");
        integration.setLastError(null);

        Integration saved = repository.save(integration);
        if (shouldActivate) {
            deactivateOthers(owner, type, saved.getId());
        }
        // Drop any client built from the previous version of this row.
        registry.evict(saved.cacheKey());
        return saved;
    }

    private void applyCluster(Integration integration, IntegrationForm form) {
        Integration.AuthMode mode = "KUBECONFIG".equalsIgnoreCase(form.getAuthMode())
                ? Integration.AuthMode.KUBECONFIG
                : Integration.AuthMode.TOKEN;
        integration.setAuthMode(mode);
        integration.setNamespace(trimToNull(form.getNamespace()));
        integration.setInsecureSkipTlsVerify(form.isInsecureSkipTlsVerify());

        if (mode == Integration.AuthMode.TOKEN) {
            if (!hasText(form.getApiUrl())) {
                throw new IllegalArgumentException("An API server URL is required, for example "
                        + "https://10.0.1.20:6443.");
            }
            integration.setApiUrl(limit(checkedUrl(form.getApiUrl()), 250, "API server URL"));
            // Blank means "keep what is stored", as it does for the token: the
            // browser is never sent the certificate back to re-submit.
            if (hasText(form.getCaCert())) {
                integration.setCaCert(form.getCaCert().trim());
            }
            integration.setContextName(null);
            if (!hasText(integration.getSecret())) {
                throw new IllegalArgumentException("A service account token is required. Create one with "
                        + "'kubectl create token <service-account>'.");
            }
        } else {
            integration.setContextName(trimToNull(form.getContextName()));
            integration.setApiUrl(null);
            integration.setCaCert(null);
            if (!hasText(integration.getSecret())) {
                throw new IllegalArgumentException("Upload a kubeconfig file, or paste its contents.");
            }
        }
        integration.setBaseUrl(null);
        integration.setUsername(null);
        integration.setJobs(null);
        integration.setRepositories(null);
    }

    private void applyJenkins(Integration integration, IntegrationForm form) {
        if (!hasText(form.getBaseUrl())) {
            throw new IllegalArgumentException("A Jenkins URL is required, for example http://10.0.1.15:8080.");
        }
        integration.setBaseUrl(limit(checkedUrl(form.getBaseUrl()), 250, "Jenkins URL"));
        integration.setUsername(limit(trimToNull(form.getUsername()), 120, "user"));
        integration.setJobs(limit(trimToNull(form.getJobs()), 250, "job list"));
        integration.setApiUrl(null);
        integration.setAuthMode(null);
        integration.setNamespace(null);
        integration.setContextName(null);
        integration.setCaCert(null);
        integration.setRepositories(null);
    }

    private void applyRegistry(Integration integration, IntegrationForm form) {
        if (!hasText(form.getUsername()) || !hasText(form.getRepositories())) {
            throw new IllegalArgumentException("A Docker Hub user and at least one repository are required.");
        }
        integration.setUsername(limit(form.getUsername().trim(), 120, "Docker Hub user"));
        integration.setRepositories(limit(form.getRepositories().trim(), 250, "repository list"));
        integration.setBaseUrl(null);
        integration.setApiUrl(null);
        integration.setAuthMode(null);
        integration.setNamespace(null);
        integration.setContextName(null);
        integration.setCaCert(null);
        integration.setJobs(null);
    }

    @Transactional
    public Integration activate(User owner, Long id) {
        Integration integration = require(owner, id);
        integration.setActive(true);
        Integration saved = repository.save(integration);
        deactivateOthers(owner, integration.getType(), saved.getId());
        return saved;
    }

    @Transactional
    public void delete(User owner, Long id) {
        Integration integration = require(owner, id);
        registry.evict(integration.cacheKey());
        repository.delete(integration);

        // Keep one active connection per type where possible.
        List<Integration> remaining = repository.findByOwnerIdAndType(owner.getId(), integration.getType());
        boolean anyActive = remaining.stream().anyMatch(Integration::isActive);
        if (!anyActive && !remaining.isEmpty()) {
            Integration next = remaining.get(0);
            next.setActive(true);
            repository.save(next);
        }
    }

    /**
     * Checks a stored connection against the real system and records the result.
     *
     * @return null when it worked, otherwise the reason it did not
     */
    @Transactional
    public String test(User owner, Long id) {
        Integration integration = require(owner, id);
        String failure;
        switch (integration.getType()) {
            case KUBERNETES -> {
                ClusterClient client = registry.build(connectionFor(integration));
                failure = client.verify();
            }
            case JENKINS -> failure = jenkinsService.verify(new JenkinsTarget(integration.getBaseUrl(),
                    integration.getUsername(), cipher.decrypt(integration.getSecret()),
                    integration.getJobs(), jenkinsService.defaultMaxBuilds()));
            case REGISTRY -> failure = dockerHubService.verify(new RegistryTarget(integration.getUsername(),
                    integration.getRepositories(), cipher.decrypt(integration.getSecret()),
                    dockerHubService.defaultMaxTags()));
            default -> failure = "Unknown connection type.";
        }

        integration.setLastCheckedAt(LocalDateTime.now());
        integration.setLastStatus(failure == null ? "OK" : "FAILED");
        integration.setLastError(failure == null ? null : trim(failure, 900));
        repository.save(integration);

        if (failure != null) {
            log.debug("Connection test failed for {} ({}): {}", integration.getName(),
                    integration.getType(), failure);
        }
        return failure;
    }

    private void deactivateOthers(User owner, Integration.Type type, Long keepId) {
        for (Integration other : repository.findByOwnerIdAndType(owner.getId(), type)) {
            if (!other.getId().equals(keepId) && other.isActive()) {
                other.setActive(false);
                repository.save(other);
            }
        }
    }

    // ------------------------------------------------------------------
    // views
    // ------------------------------------------------------------------

    public IntegrationView view(Integration integration) {
        return new IntegrationView(
                integration.getId(),
                integration.getType().name(),
                integration.getName(),
                integration.isActive(),
                summarise(integration),
                integration.getLastStatus() == null ? "UNTESTED" : integration.getLastStatus(),
                integration.getLastError(),
                integration.getLastCheckedAt(),
                hasText(integration.getSecret()),
                integration.getAuthMode() == null ? null : integration.getAuthMode().name(),
                integration.getApiUrl(),
                integration.getNamespace(),
                integration.getContextName(),
                integration.isInsecureSkipTlsVerify(),
                hasText(integration.getCaCert()),
                integration.getBaseUrl(),
                integration.getUsername(),
                integration.getJobs(),
                integration.getRepositories());
    }

    private String summarise(Integration integration) {
        switch (integration.getType()) {
            case KUBERNETES:
                if (integration.getAuthMode() == Integration.AuthMode.KUBECONFIG) {
                    String context = hasText(integration.getContextName())
                            ? "context " + integration.getContextName() : "current context";
                    return "kubeconfig, " + context;
                }
                return integration.getApiUrl() == null ? "token" : integration.getApiUrl();
            case JENKINS:
                return integration.getBaseUrl() == null ? "" : integration.getBaseUrl();
            case REGISTRY:
                return integration.getUsername() + "/" + nullToEmpty(integration.getRepositories());
            default:
                return "";
        }
    }

    // ------------------------------------------------------------------
    // small helpers
    // ------------------------------------------------------------------

    private Integration.Type parseType(String value, Integration.Type fallback) {
        if (!hasText(value)) {
            if (fallback != null) {
                return fallback;
            }
            throw new IllegalArgumentException("A connection type is required.");
        }
        try {
            return Integration.Type.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("'" + value + "' is not a connection type this dashboard knows.");
        }
    }

    private String defaultName(Integration.Type type) {
        switch (type) {
            case KUBERNETES:
                return "Cluster";
            case JENKINS:
                return "Jenkins";
            case REGISTRY:
                return "Docker Hub";
            default:
                return "Connection";
        }
    }

    /** Rejects values longer than the column, so the user sees a message rather than a 500. */
    private String limit(String value, int max, String field) {
        if (value != null && value.length() > max) {
            throw new IllegalArgumentException("The " + field + " is too long: "
                    + value.length() + " characters, limit " + max + ".");
        }
        return value;
    }

    /**
     * Checks a URL the user typed before the server fetches it.
     *
     * <p>The dashboard reads whatever address it is given from inside its own
     * network, and on a cloud host one of those addresses hands out credentials,
     * so the instance metadata service is refused outright.</p>
     */
    private String checkedUrl(String value) {
        String url = value.trim();
        String host;
        try {
            host = new URI(url).getHost();
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("'" + url + "' is not a valid URL.");
        }
        if (host == null || host.isEmpty()) {
            throw new IllegalArgumentException("'" + url + "' has no host name. Include the scheme, "
                    + "for example https://10.0.1.20:6443.");
        }
        String lower = host.toLowerCase();
        if (lower.startsWith("169.254.") || lower.startsWith("fd00:ec2") || lower.equals("metadata")
                || lower.equals("metadata.google.internal")) {
            throw new IllegalArgumentException("That is the cloud instance metadata address, which this "
                    + "dashboard will not read.");
        }
        return url;
    }

    private String trim(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    private String trimToNull(String value) {
        return hasText(value) ? value.trim() : null;
    }

    private String trimToDefault(String value, String fallback) {
        return hasText(value) ? value.trim() : fallback;
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
