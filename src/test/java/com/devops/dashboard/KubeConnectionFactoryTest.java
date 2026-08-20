package com.devops.dashboard;

import com.devops.dashboard.k8s.KubeConnection;
import com.devops.dashboard.k8s.KubeConnectionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KubeConnectionFactoryTest {

    private KubeConnectionFactory factory(boolean enabled, String apiUrl, String token) {
        KubeConnectionFactory factory = new KubeConnectionFactory();
        ReflectionTestUtils.setField(factory, "enabled", enabled);
        ReflectionTestUtils.setField(factory, "apiUrl", apiUrl);
        ReflectionTestUtils.setField(factory, "token", token);
        ReflectionTestUtils.setField(factory, "tokenFile", "");
        ReflectionTestUtils.setField(factory, "caCertFile", "");
        ReflectionTestUtils.setField(factory, "insecure", true);
        ReflectionTestUtils.setField(factory, "kubeconfigPath", "/nonexistent/kubeconfig");
        ReflectionTestUtils.setField(factory, "contextOverride", "");
        ReflectionTestUtils.setField(factory, "namespaceOverride", "devops");
        return factory;
    }

    @Test
    void disabledWhenTurnedOff() {
        KubeConnection connection = factory(false, "https://10.0.0.1:6443", "abc").create();
        assertFalse(connection.isConnected());
        assertEquals(KubeConnection.Mode.DISABLED, connection.getMode());
    }

    @Test
    void usesExplicitApiUrlAndToken() {
        KubeConnection connection = factory(true, "https://10.0.0.1:6443/", "abc").create();
        assertTrue(connection.isConnected());
        assertEquals(KubeConnection.Mode.EXPLICIT, connection.getMode());
        assertEquals("https://10.0.0.1:6443", connection.getApiUrl(), "trailing slash should be trimmed");
        assertEquals("Bearer abc", connection.getAuthHeader());
        assertEquals("devops", connection.getNamespace());
        assertNotNull(connection.getSslContext());
    }

    @Test
    void explainsItselfWhenNothingIsReachable() {
        // With no explicit URL the factory falls back to a service account or a
        // kubeconfig. Either it finds one, or it says why it could not.
        KubeConnection connection = factory(true, "", "").create();
        if (!connection.isConnected()) {
            assertNotNull(connection.getError());
        } else {
            assertNotNull(connection.getSource());
        }
    }
}
