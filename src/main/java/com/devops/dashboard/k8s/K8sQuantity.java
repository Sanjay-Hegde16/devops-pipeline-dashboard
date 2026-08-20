package com.devops.dashboard.k8s;

/**
 * Converts the quantity strings the Kubernetes API returns
 * ("250m", "1", "128Mi", "1567744Ki") into plain numbers.
 */
public final class K8sQuantity {

    private K8sQuantity() {
    }

    /** CPU quantity to millicores. "250m" -> 250, "1" -> 1000, "1500u" -> 1.5, "12345678n" -> 12.3 */
    public static double toMilliCores(String quantity) {
        if (quantity == null || quantity.isEmpty()) {
            return 0.0;
        }
        String value = quantity.trim();
        try {
            if (value.endsWith("n")) {
                return Double.parseDouble(value.substring(0, value.length() - 1)) / 1_000_000.0;
            }
            if (value.endsWith("u")) {
                return Double.parseDouble(value.substring(0, value.length() - 1)) / 1_000.0;
            }
            if (value.endsWith("m")) {
                return Double.parseDouble(value.substring(0, value.length() - 1));
            }
            return Double.parseDouble(value) * 1000.0;
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    /** Memory quantity to mebibytes. "128Mi" -> 128, "1Gi" -> 1024, "134217728" -> 128 */
    public static double toMebibytes(String quantity) {
        if (quantity == null || quantity.isEmpty()) {
            return 0.0;
        }
        String value = quantity.trim();
        try {
            if (value.endsWith("Ki")) {
                return Double.parseDouble(value.substring(0, value.length() - 2)) / 1024.0;
            }
            if (value.endsWith("Mi")) {
                return Double.parseDouble(value.substring(0, value.length() - 2));
            }
            if (value.endsWith("Gi")) {
                return Double.parseDouble(value.substring(0, value.length() - 2)) * 1024.0;
            }
            if (value.endsWith("Ti")) {
                return Double.parseDouble(value.substring(0, value.length() - 2)) * 1024.0 * 1024.0;
            }
            if (value.endsWith("k") || value.endsWith("K")) {
                return Double.parseDouble(value.substring(0, value.length() - 1)) * 1000.0 / (1024.0 * 1024.0);
            }
            if (value.endsWith("M")) {
                return Double.parseDouble(value.substring(0, value.length() - 1)) * 1_000_000.0 / (1024.0 * 1024.0);
            }
            if (value.endsWith("G")) {
                return Double.parseDouble(value.substring(0, value.length() - 1)) * 1_000_000_000.0 / (1024.0 * 1024.0);
            }
            return Double.parseDouble(value) / (1024.0 * 1024.0);
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    public static double round(double value, int decimals) {
        double factor = Math.pow(10, decimals);
        return Math.round(value * factor) / factor;
    }
}
