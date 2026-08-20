package com.devops.dashboard;

import com.devops.dashboard.k8s.K8sQuantity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The metrics API mixes units, so the parsing is worth pinning down. */
class K8sQuantityTest {

    @Test
    void parsesCpuQuantities() {
        assertEquals(250.0, K8sQuantity.toMilliCores("250m"), 0.001);
        assertEquals(1000.0, K8sQuantity.toMilliCores("1"), 0.001);
        assertEquals(12.345678, K8sQuantity.toMilliCores("12345678n"), 0.0001);
        assertEquals(1.5, K8sQuantity.toMilliCores("1500u"), 0.0001);
        assertEquals(0.0, K8sQuantity.toMilliCores(null), 0.0001);
        assertEquals(0.0, K8sQuantity.toMilliCores("not-a-number"), 0.0001);
    }

    @Test
    void parsesMemoryQuantities() {
        assertEquals(128.0, K8sQuantity.toMebibytes("128Mi"), 0.001);
        assertEquals(1024.0, K8sQuantity.toMebibytes("1Gi"), 0.001);
        assertEquals(1.0, K8sQuantity.toMebibytes("1024Ki"), 0.001);
        assertEquals(128.0, K8sQuantity.toMebibytes("134217728"), 0.001);
    }

    @Test
    void roundsToRequestedPrecision() {
        assertEquals(12.3, K8sQuantity.round(12.34567, 1), 0.0001);
        assertEquals(13.0, K8sQuantity.round(12.9, 0), 0.0001);
    }
}
