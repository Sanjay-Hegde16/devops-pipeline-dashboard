package com.devops.dashboard;

import com.devops.dashboard.k8s.KubeConnection;
import com.devops.dashboard.k8s.KubeConnectionFactory;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Connections built from what a user typed into the browser, rather than from
 * configuration read at startup.
 */
class RuntimeConnectionTest {

    private static final String KUBECONFIG_WITH_TOKEN = """
            apiVersion: v1
            kind: Config
            current-context: devops
            clusters:
              - name: home-lab
                cluster:
                  server: https://10.0.1.20:6443/
                  insecure-skip-tls-verify: true
            contexts:
              - name: devops
                context:
                  cluster: home-lab
                  user: reader
                  namespace: devops
              - name: staging
                context:
                  cluster: home-lab
                  user: reader
            users:
              - name: reader
                user:
                  token: sa-token-value
            """;

    private static final String KUBECONFIG_WITH_EXEC = """
            apiVersion: v1
            kind: Config
            current-context: eks
            clusters:
              - name: eks
                cluster:
                  server: https://example.eks.amazonaws.com
                  insecure-skip-tls-verify: true
            contexts:
              - name: eks
                context:
                  cluster: eks
                  user: eks-user
            users:
              - name: eks-user
                user:
                  exec:
                    command: aws
            """;

    private final KubeConnectionFactory factory = new KubeConnectionFactory();

    @Test
    void buildsAConnectionFromAnApiUrlAndToken() {
        KubeConnection connection = factory.fromApiToken("https://10.0.1.20:6443/", "sa-token",
                null, true, "devops", "staging cluster");

        assertTrue(connection.isConnected());
        assertEquals(KubeConnection.Mode.EXPLICIT, connection.getMode());
        assertEquals("https://10.0.1.20:6443", connection.getApiUrl(), "the trailing slash should be trimmed");
        assertEquals("Bearer sa-token", connection.getAuthHeader());
        assertEquals("devops", connection.getNamespace());
        assertEquals("staging cluster", connection.getSource());
        assertNotNull(connection.getSslContext());
    }

    @Test
    void refusesAnApiUrlWithNoUrl() {
        KubeConnection connection = factory.fromApiToken("  ", "sa-token", null, true, null, null);
        assertFalse(connection.isConnected());
        assertNotNull(connection.getError());
    }

    @Test
    void defaultsTheNamespaceWhenNoneIsGiven() {
        KubeConnection connection = factory.fromApiToken("https://10.0.1.20:6443", "sa-token",
                null, true, null, null);
        assertEquals("default", connection.getNamespace());
    }

    @Test
    void readsAnUploadedKubeconfig() {
        KubeConnection connection = factory.fromKubeconfigText(KUBECONFIG_WITH_TOKEN, null, null,
                false, "uploaded kubeconfig");

        assertTrue(connection.isConnected());
        assertEquals(KubeConnection.Mode.KUBECONFIG, connection.getMode());
        assertEquals("https://10.0.1.20:6443", connection.getApiUrl());
        assertEquals("Bearer sa-token-value", connection.getAuthHeader());
        assertEquals("devops", connection.getNamespace(), "the context's namespace should be used");
        assertTrue(connection.getSource().contains("context devops"));
    }

    @Test
    void honoursAChosenContextAndNamespace() {
        KubeConnection connection = factory.fromKubeconfigText(KUBECONFIG_WITH_TOKEN, "staging", "payments",
                false, "uploaded kubeconfig");

        assertTrue(connection.isConnected());
        assertEquals("payments", connection.getNamespace());
        assertTrue(connection.getSource().contains("context staging"));
    }

    @Test
    void listsTheContextsInAKubeconfig() {
        List<String> contexts = factory.contextNames(KUBECONFIG_WITH_TOKEN);
        assertEquals(List.of("devops", "staging"), contexts);
    }

    @Test
    void explainsThatExecCredentialsCannotBeUsed() {
        KubeConnection connection = factory.fromKubeconfigText(KUBECONFIG_WITH_EXEC, null, null,
                false, "uploaded kubeconfig");

        assertFalse(connection.isConnected());
        assertNotNull(connection.getError());
        assertTrue(connection.getError().contains("exec"),
                "the message should name the reason so the user knows to use a token instead");
    }

    @Test
    void rejectsAnEmptyOrUnparseableFile() {
        assertFalse(factory.fromKubeconfigText("", null, null, false, null).isConnected());
        assertFalse(factory.fromKubeconfigText("just some text", null, null, false, null).isConnected());
        assertTrue(factory.contextNames(null).isEmpty());
    }
}
