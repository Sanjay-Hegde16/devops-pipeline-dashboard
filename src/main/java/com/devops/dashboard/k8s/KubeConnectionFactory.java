package com.devops.dashboard.k8s;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Works out how to reach a Kubernetes cluster and builds the TLS material for it.
 *
 * <p>Detection order:</p>
 * <ol>
 *   <li><b>Explicit</b>: {@code k8s.api-url} plus a token (or a token file).</li>
 *   <li><b>In cluster</b>: the service account mounted at
 *       {@code /var/run/secrets/kubernetes.io/serviceaccount}.</li>
 *   <li><b>Kubeconfig</b>: {@code k8s.kubeconfig}, then {@code $KUBECONFIG},
 *       then {@code ~/.kube/config}.</li>
 * </ol>
 *
 * <p>Kubeconfig users may authenticate with a bearer token, a username/password
 * pair, or a client certificate. {@code exec} and {@code auth-provider} blocks
 * (EKS, GKE, AKS helper binaries) are not supported: for those, pass a service
 * account token through {@code k8s.api-url} / {@code k8s.token} instead.</p>
 */
@Component
public class KubeConnectionFactory {

    private static final Logger log = LoggerFactory.getLogger(KubeConnectionFactory.class);

    private static final String SA_DIR = "/var/run/secrets/kubernetes.io/serviceaccount";
    private static final String SA_TOKEN = SA_DIR + "/token";
    private static final String SA_NAMESPACE = SA_DIR + "/namespace";
    private static final String SA_CA = SA_DIR + "/ca.crt";
    private static final String IN_CLUSTER_API = "https://kubernetes.default.svc";

    @Value("${k8s.enabled:true}")
    private boolean enabled;

    @Value("${k8s.api-url:}")
    private String apiUrl;

    @Value("${k8s.token:}")
    private String token;

    @Value("${k8s.token-file:}")
    private String tokenFile;

    @Value("${k8s.ca-cert-file:}")
    private String caCertFile;

    @Value("${k8s.insecure-skip-tls-verify:false}")
    private boolean insecure;

    @Value("${k8s.kubeconfig:}")
    private String kubeconfigPath;

    @Value("${k8s.context:}")
    private String contextOverride;

    @Value("${k8s.namespace:}")
    private String namespaceOverride;

    public KubeConnection create() {
        if (!enabled) {
            return KubeConnection.disabled("Kubernetes integration is turned off (k8s.enabled=false).");
        }
        try {
            if (hasText(apiUrl)) {
                return fromExplicitSettings();
            }
            if (Files.exists(Paths.get(SA_TOKEN))) {
                return fromServiceAccount();
            }
            Path kubeconfig = findKubeconfig();
            if (kubeconfig != null) {
                return fromKubeconfig(kubeconfig);
            }
            return KubeConnection.disabled(
                    "No cluster configured. Set k8s.api-url and k8s.token, mount a service account, "
                            + "or provide a kubeconfig via k8s.kubeconfig / KUBECONFIG.");
        } catch (Exception e) {
            log.warn("Kubernetes connection could not be established: {}", e.getMessage());
            return KubeConnection.disabled(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // connection modes
    // ------------------------------------------------------------------

    private KubeConnection fromExplicitSettings() throws Exception {
        String bearer = token;
        if (!hasText(bearer) && hasText(tokenFile)) {
            bearer = readFile(Paths.get(tokenFile));
        }
        SSLContext ssl = insecure
                ? trustEverything(null, null)
                : buildSslContext(hasText(caCertFile) ? readBytes(Paths.get(caCertFile)) : null, null, null);
        String auth = hasText(bearer) ? "Bearer " + bearer.trim() : null;
        String ns = hasText(namespaceOverride) ? namespaceOverride : "default";
        return KubeConnection.connected(KubeConnection.Mode.EXPLICIT, apiUrl, ns, auth, ssl,
                "k8s.api-url=" + apiUrl);
    }

    private KubeConnection fromServiceAccount() throws Exception {
        String bearer = readFile(Paths.get(SA_TOKEN));
        String ns = hasText(namespaceOverride) ? namespaceOverride : "default";
        if (!hasText(namespaceOverride) && Files.exists(Paths.get(SA_NAMESPACE))) {
            ns = readFile(Paths.get(SA_NAMESPACE));
        }
        byte[] ca = Files.exists(Paths.get(SA_CA)) ? readBytes(Paths.get(SA_CA)) : null;
        SSLContext ssl = buildSslContext(ca, null, null);
        return KubeConnection.connected(KubeConnection.Mode.IN_CLUSTER, IN_CLUSTER_API, ns,
                "Bearer " + bearer, ssl, "in-cluster service account");
    }

    @SuppressWarnings("unchecked")
    private KubeConnection fromKubeconfig(Path path) throws Exception {
        Map<String, Object> root;
        try (InputStream in = Files.newInputStream(path)) {
            root = new Yaml().load(in);
        }
        if (root == null) {
            return KubeConnection.disabled("Kubeconfig " + path + " is empty.");
        }

        String contextName = hasText(contextOverride) ? contextOverride : asString(root.get("current-context"));
        if (!hasText(contextName)) {
            return KubeConnection.disabled("Kubeconfig " + path + " has no current-context.");
        }

        Map<String, Object> context = named((List<Object>) root.get("contexts"), contextName, "context");
        if (context == null) {
            return KubeConnection.disabled("Context '" + contextName + "' was not found in " + path + ".");
        }

        Map<String, Object> cluster = named((List<Object>) root.get("clusters"), asString(context.get("cluster")), "cluster");
        if (cluster == null) {
            return KubeConnection.disabled("Cluster '" + context.get("cluster") + "' was not found in " + path + ".");
        }
        Map<String, Object> user = named((List<Object>) root.get("users"), asString(context.get("user")), "user");

        String server = asString(cluster.get("server"));
        if (!hasText(server)) {
            return KubeConnection.disabled("Cluster '" + context.get("cluster") + "' has no server URL.");
        }

        boolean skipTls = insecure || Boolean.TRUE.equals(cluster.get("insecure-skip-tls-verify"));
        byte[] ca = null;
        if (!skipTls) {
            ca = materialFrom(cluster, "certificate-authority-data", "certificate-authority", path);
        }

        String authHeader = null;
        byte[] clientCert = null;
        byte[] clientKey = null;

        if (user != null) {
            if (user.containsKey("exec") || user.containsKey("auth-provider")) {
                return KubeConnection.disabled("User '" + context.get("user") + "' in " + path
                        + " authenticates through an external helper (exec/auth-provider), which this dashboard "
                        + "cannot run. Create a service account token and set k8s.api-url and k8s.token instead.");
            }
            String userToken = asString(user.get("token"));
            if (hasText(userToken)) {
                authHeader = "Bearer " + userToken.trim();
            } else if (hasText(asString(user.get("username")))) {
                String basic = asString(user.get("username")) + ":" + nullToEmpty(asString(user.get("password")));
                authHeader = "Basic " + Base64.getEncoder().encodeToString(basic.getBytes(StandardCharsets.UTF_8));
            } else {
                clientCert = materialFrom(user, "client-certificate-data", "client-certificate", path);
                clientKey = materialFrom(user, "client-key-data", "client-key", path);
            }
        }

        if (authHeader == null && clientCert == null) {
            return KubeConnection.disabled("User '" + context.get("user") + "' in " + path
                    + " has no token, password or client certificate.");
        }

        String ns = hasText(namespaceOverride) ? namespaceOverride : asString(context.get("namespace"));
        if (!hasText(ns)) {
            ns = "default";
        }

        SSLContext ssl = skipTls
                ? trustEverything(clientCert, clientKey)
                : buildSslContext(ca, clientCert, clientKey);

        return KubeConnection.connected(KubeConnection.Mode.KUBECONFIG, server, ns, authHeader, ssl,
                path + " (context " + contextName + ")");
    }

    private Path findKubeconfig() {
        if (hasText(kubeconfigPath)) {
            Path p = Paths.get(kubeconfigPath);
            return Files.exists(p) ? p : null;
        }
        String env = System.getenv("KUBECONFIG");
        if (hasText(env)) {
            // KUBECONFIG may list several files; the first readable one wins.
            for (String part : env.split(System.getProperty("path.separator", ":"))) {
                if (hasText(part) && Files.exists(Paths.get(part.trim()))) {
                    return Paths.get(part.trim());
                }
            }
        }
        Path home = Paths.get(System.getProperty("user.home", "/root"), ".kube", "config");
        return Files.exists(home) ? home : null;
    }

    // ------------------------------------------------------------------
    // TLS
    // ------------------------------------------------------------------

    private SSLContext buildSslContext(byte[] caPem, byte[] clientCertPem, byte[] clientKeyPem) throws Exception {
        TrustManager[] trustManagers = null;
        if (caPem != null) {
            KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
            trustStore.load(null, null);
            int index = 0;
            for (X509Certificate certificate : readCertificates(caPem)) {
                trustStore.setCertificateEntry("ca-" + (index++), certificate);
            }
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(trustStore);
            trustManagers = tmf.getTrustManagers();
        }

        KeyManager[] keyManagers = keyManagers(clientCertPem, clientKeyPem);

        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(keyManagers, trustManagers, new SecureRandom());
        return ssl;
    }

    private SSLContext trustEverything(byte[] clientCertPem, byte[] clientKeyPem) throws Exception {
        TrustManager[] trustAll = new TrustManager[]{new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        }};
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(keyManagers(clientCertPem, clientKeyPem), trustAll, new SecureRandom());
        return ssl;
    }

    private KeyManager[] keyManagers(byte[] certPem, byte[] keyPem) throws Exception {
        if (certPem == null || keyPem == null) {
            return null;
        }
        List<X509Certificate> chain = readCertificates(certPem);
        PrivateKey privateKey = readPrivateKey(keyPem);
        KeyStore keyStore = KeyStore.getInstance(KeyStore.getDefaultType());
        keyStore.load(null, null);
        keyStore.setKeyEntry("client", privateKey, new char[0], chain.toArray(new X509Certificate[0]));
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keyStore, new char[0]);
        return kmf.getKeyManagers();
    }

    @SuppressWarnings("unchecked")
    private List<X509Certificate> readCertificates(byte[] pem) throws Exception {
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        Collection<?> certificates = factory.generateCertificates(new ByteArrayInputStream(pem));
        List<X509Certificate> result = new ArrayList<>();
        for (Object certificate : certificates) {
            result.add((X509Certificate) certificate);
        }
        if (result.isEmpty()) {
            throw new IllegalArgumentException("No X.509 certificate found in the supplied PEM data.");
        }
        return result;
    }

    private PrivateKey readPrivateKey(byte[] pem) throws Exception {
        String text = new String(pem, StandardCharsets.UTF_8);
        if (text.contains("BEGIN PRIVATE KEY")) {
            byte[] der = pemBlock(text, "PRIVATE KEY");
            return keyFromPkcs8(der);
        }
        if (text.contains("BEGIN RSA PRIVATE KEY")) {
            byte[] pkcs1 = pemBlock(text, "RSA PRIVATE KEY");
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs1ToPkcs8(pkcs1)));
        }
        if (text.contains("BEGIN EC PRIVATE KEY")) {
            throw new IllegalArgumentException("SEC1 EC private keys are not supported. Convert the key with "
                    + "'openssl pkcs8 -topk8 -nocrypt' or use a service account token.");
        }
        throw new IllegalArgumentException("Unrecognised private key format in kubeconfig.");
    }

    private PrivateKey keyFromPkcs8(byte[] der) throws Exception {
        PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(der);
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(spec);
        } catch (Exception rsaFailed) {
            return KeyFactory.getInstance("EC").generatePrivate(spec);
        }
    }

    private byte[] pemBlock(String pem, String type) {
        String begin = "-----BEGIN " + type + "-----";
        String end = "-----END " + type + "-----";
        int from = pem.indexOf(begin);
        int to = pem.indexOf(end);
        if (from < 0 || to < 0) {
            throw new IllegalArgumentException("PEM block " + type + " not found.");
        }
        String body = pem.substring(from + begin.length(), to).replaceAll("\\s", "");
        return Base64.getDecoder().decode(body);
    }

    /** Wraps a PKCS#1 RSA key in the PKCS#8 envelope the JDK expects. */
    private byte[] pkcs1ToPkcs8(byte[] pkcs1) {
        byte[] algorithmId = new byte[]{
                0x30, 0x0d, 0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86,
                (byte) 0xf7, 0x0d, 0x01, 0x01, 0x01, 0x05, 0x00
        };
        byte[] version = new byte[]{0x02, 0x01, 0x00};
        byte[] privateKeyOctets = der((byte) 0x04, pkcs1);
        byte[] body = concat(concat(version, algorithmId), privateKeyOctets);
        return der((byte) 0x30, body);
    }

    private byte[] der(byte tag, byte[] content) {
        byte[] length = derLength(content.length);
        byte[] out = new byte[1 + length.length + content.length];
        out[0] = tag;
        System.arraycopy(length, 0, out, 1, length.length);
        System.arraycopy(content, 0, out, 1 + length.length, content.length);
        return out;
    }

    private byte[] derLength(int length) {
        if (length < 0x80) {
            return new byte[]{(byte) length};
        }
        int bytes = 0;
        for (int value = length; value > 0; value >>= 8) {
            bytes++;
        }
        byte[] out = new byte[bytes + 1];
        out[0] = (byte) (0x80 | bytes);
        for (int i = bytes; i >= 1; i--) {
            out[i] = (byte) (length & 0xff);
            length >>= 8;
        }
        return out;
    }

    private byte[] concat(byte[] first, byte[] second) {
        byte[] out = new byte[first.length + second.length];
        System.arraycopy(first, 0, out, 0, first.length);
        System.arraycopy(second, 0, out, first.length, second.length);
        return out;
    }

    // ------------------------------------------------------------------
    // small helpers
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private Map<String, Object> named(List<Object> entries, String name, String key) {
        if (entries == null || name == null) {
            return null;
        }
        for (Object entry : entries) {
            if (!(entry instanceof Map)) {
                continue;
            }
            Map<String, Object> map = (Map<String, Object>) entry;
            if (name.equals(asString(map.get("name")))) {
                Object nested = map.get(key);
                return nested instanceof Map ? (Map<String, Object>) nested : null;
            }
        }
        return null;
    }

    private byte[] materialFrom(Map<String, Object> holder, String dataKey, String fileKey, Path kubeconfig)
            throws Exception {
        String inline = asString(holder.get(dataKey));
        if (hasText(inline)) {
            return Base64.getDecoder().decode(inline.replaceAll("\\s", ""));
        }
        String file = asString(holder.get(fileKey));
        if (hasText(file)) {
            Path path = Paths.get(file);
            if (!path.isAbsolute() && kubeconfig.getParent() != null) {
                path = kubeconfig.getParent().resolve(file);
            }
            if (Files.exists(path)) {
                return readBytes(path);
            }
        }
        return null;
    }

    private String readFile(Path path) throws Exception {
        return new String(readBytes(path), StandardCharsets.UTF_8).trim();
    }

    private byte[] readBytes(Path path) throws Exception {
        return Files.readAllBytes(path);
    }

    private String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
