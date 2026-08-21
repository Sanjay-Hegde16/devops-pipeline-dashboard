package com.devops.dashboard;

import com.devops.dashboard.k8s.ClusterClientRegistry;
import com.devops.dashboard.k8s.KubeConnectionFactory;
import com.devops.dashboard.model.Integration;
import com.devops.dashboard.model.User;
import com.devops.dashboard.model.dto.IntegrationForm;
import com.devops.dashboard.model.dto.IntegrationView;
import com.devops.dashboard.repository.IntegrationRepository;
import com.devops.dashboard.security.SecretCipher;
import com.devops.dashboard.service.DockerHubService;
import com.devops.dashboard.service.IntegrationService;
import com.devops.dashboard.service.JenkinsService;
import com.devops.dashboard.service.JenkinsTarget;
import com.devops.dashboard.service.KubernetesService;
import com.devops.dashboard.service.RegistryTarget;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What a user is allowed to save, and what comes back out.
 */
class IntegrationServiceTest {

    private static final User OWNER = new User(7L, "Sanjay", "sanjay@example.com", "hash", "ROLE_DEVELOPER");

    private IntegrationRepository repository;
    private SecretCipher cipher;
    private JenkinsService jenkinsService;
    private DockerHubService dockerHubService;
    private IntegrationService service;

    @BeforeEach
    void setUp() {
        repository = mock(IntegrationRepository.class);
        cipher = new SecretCipher("test-key-for-connections");
        jenkinsService = mock(JenkinsService.class);
        dockerHubService = mock(DockerHubService.class);

        when(repository.save(any(Integration.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service = new IntegrationService(repository, cipher, new KubeConnectionFactory(),
                new ClusterClientRegistry(), mock(KubernetesService.class), jenkinsService, dockerHubService);
    }

    private IntegrationForm clusterForm() {
        IntegrationForm form = new IntegrationForm();
        form.setType("KUBERNETES");
        form.setAuthMode("TOKEN");
        form.setName("home lab");
        form.setApiUrl("https://10.0.1.20:6443");
        form.setSecret("sa-token");
        form.setNamespace("devops");
        return form;
    }

    @Test
    void savesAClusterAndEncryptsItsToken() {
        Integration saved = service.save(OWNER, null, clusterForm());

        assertEquals(Integration.Type.KUBERNETES, saved.getType());
        assertEquals(Integration.AuthMode.TOKEN, saved.getAuthMode());
        assertEquals("home lab", saved.getName());
        assertEquals("devops", saved.getNamespace());
        assertEquals(OWNER, saved.getOwner());
        assertTrue(saved.isActive(), "the first connection of its kind should become the active one");

        assertFalse(saved.getSecret().contains("sa-token"), "the token must be stored encrypted");
        assertEquals("sa-token", cipher.decrypt(saved.getSecret()));
    }

    @Test
    void refusesAClusterWithNoApiUrl() {
        IntegrationForm form = clusterForm();
        form.setApiUrl("  ");

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> service.save(OWNER, null, form));
        assertTrue(failure.getMessage().contains("API server URL"));
    }

    @Test
    void refusesAClusterWithNoToken() {
        IntegrationForm form = clusterForm();
        form.setSecret(null);

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> service.save(OWNER, null, form));
        assertTrue(failure.getMessage().contains("token"));
    }

    @Test
    void refusesAKubeconfigWithNoFile() {
        IntegrationForm form = new IntegrationForm();
        form.setType("KUBERNETES");
        form.setAuthMode("KUBECONFIG");
        form.setName("uploaded");

        assertThrows(IllegalArgumentException.class, () -> service.save(OWNER, null, form));
    }

    @Test
    void refusesJenkinsWithNoUrlAndRegistryWithNoRepository() {
        IntegrationForm jenkins = new IntegrationForm();
        jenkins.setType("JENKINS");
        assertThrows(IllegalArgumentException.class, () -> service.save(OWNER, null, jenkins));

        IntegrationForm registry = new IntegrationForm();
        registry.setType("REGISTRY");
        registry.setUsername("sanjayhegde16");
        assertThrows(IllegalArgumentException.class, () -> service.save(OWNER, null, registry));
    }

    @Test
    void refusesAnUnknownType() {
        IntegrationForm form = new IntegrationForm();
        form.setType("GITLAB");
        assertThrows(IllegalArgumentException.class, () -> service.save(OWNER, null, form));
    }

    @Test
    void refusesTheCloudMetadataAddress() {
        IntegrationForm form = clusterForm();
        form.setApiUrl("http://169.254.169.254/latest/meta-data/");

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> service.save(OWNER, null, form));
        assertTrue(failure.getMessage().contains("metadata"),
                "the server must not be used to fetch its own instance credentials");
    }

    @Test
    void refusesAUrlWithNoHost() {
        IntegrationForm form = clusterForm();
        form.setApiUrl("10.0.1.20:6443");
        assertThrows(IllegalArgumentException.class, () -> service.save(OWNER, null, form));
    }

    @Test
    void keepsTheStoredTokenAndCertificateWhenTheEditLeavesThemBlank() {
        Integration existing = new Integration();
        existing.setId(4L);
        existing.setOwner(OWNER);
        existing.setType(Integration.Type.KUBERNETES);
        existing.setAuthMode(Integration.AuthMode.TOKEN);
        existing.setName("home lab");
        existing.setApiUrl("https://10.0.1.20:6443");
        existing.setSecret(cipher.encrypt("original-token"));
        existing.setCaCert("-----BEGIN CERTIFICATE-----original");
        when(repository.findByIdAndOwnerId(4L, OWNER.getId())).thenReturn(Optional.of(existing));

        IntegrationForm rename = clusterForm();
        rename.setName("home lab (renamed)");
        rename.setSecret("");   // the browser never gets the token back to resubmit
        rename.setCaCert("");

        Integration saved = service.save(OWNER, 4L, rename);

        assertEquals("home lab (renamed)", saved.getName());
        assertEquals("original-token", cipher.decrypt(saved.getSecret()));
        assertEquals("-----BEGIN CERTIFICATE-----original", saved.getCaCert(),
                "renaming a cluster must not wipe its CA certificate");
    }

    @Test
    void needsFreshCredentialsWhenTheAuthModeChanges() {
        Integration existing = new Integration();
        existing.setId(5L);
        existing.setOwner(OWNER);
        existing.setType(Integration.Type.KUBERNETES);
        existing.setAuthMode(Integration.AuthMode.TOKEN);
        existing.setName("home lab");
        existing.setApiUrl("https://10.0.1.20:6443");
        existing.setSecret(cipher.encrypt("original-token"));
        when(repository.findByIdAndOwnerId(5L, OWNER.getId())).thenReturn(Optional.of(existing));

        IntegrationForm switched = new IntegrationForm();
        switched.setType("KUBERNETES");
        switched.setAuthMode("KUBECONFIG");
        switched.setName("home lab");

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> service.save(OWNER, 5L, switched));
        assertTrue(failure.getMessage().contains("credentials"),
                "a bearer token cannot be reused as a kubeconfig");
    }

    @Test
    void refusesNamesLongerThanTheColumn() {
        IntegrationForm form = clusterForm();
        form.setName("c".repeat(200));
        assertThrows(IllegalArgumentException.class, () -> service.save(OWNER, null, form));
    }

    @Test
    void neverExposesTheSecretInAView() {
        Integration saved = service.save(OWNER, null, clusterForm());
        saved.setId(3L);

        IntegrationView view = service.view(saved);

        assertEquals("home lab", view.name());
        assertEquals("KUBERNETES", view.type());
        assertEquals("https://10.0.1.20:6443", view.summary());
        assertTrue(view.hasSecret(), "the UI needs to know a token is stored");
        assertEquals("UNTESTED", view.status());
        // A record has exactly the components declared: none of them is the secret.
        assertFalse(view.toString().contains("sa-token"));
    }

    @Test
    void fallsBackToStartupConfigurationWhenTheUserConnectedNothing() {
        JenkinsTarget configuredJenkins = new JenkinsTarget("http://ci.local", "sanjay", "token", "", 20);
        RegistryTarget configuredRegistry = new RegistryTarget("sanjayhegde16", "devops-dashboard", null, 15);
        when(jenkinsService.configuredTarget()).thenReturn(configuredJenkins);
        when(dockerHubService.configuredTarget()).thenReturn(configuredRegistry);

        assertEquals(configuredJenkins, service.jenkinsTarget(OWNER));
        assertEquals(configuredRegistry, service.registryTarget(OWNER));
    }

    @Test
    void usesTheUsersOwnJenkinsWhenOneIsActive() {
        Integration stored = new Integration();
        stored.setId(11L);
        stored.setOwner(OWNER);
        stored.setType(Integration.Type.JENKINS);
        stored.setName("build server");
        stored.setBaseUrl("http://10.0.1.15:8080");
        stored.setUsername("sanjay");
        stored.setSecret(cipher.encrypt("api-token"));
        stored.setActive(true);

        when(repository.findByOwnerIdAndTypeAndActiveTrueOrderByIdDesc(OWNER.getId(), Integration.Type.JENKINS))
                .thenReturn(List.of(stored));
        when(jenkinsService.defaultMaxBuilds()).thenReturn(20);

        JenkinsTarget target = service.jenkinsTarget(OWNER);

        assertNotNull(target);
        assertEquals("http://10.0.1.15:8080", target.root());
        assertEquals("api-token", target.token(), "the stored token should be decrypted for the read");
        assertTrue(target.hasCredentials());
    }
}
