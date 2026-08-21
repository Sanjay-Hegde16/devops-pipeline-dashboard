package com.devops.dashboard.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * A source of live data that one user connected through the dashboard: a
 * Kubernetes cluster, a Jenkins instance, or a Docker Hub account.
 *
 * <p>One table covers the three kinds because they share almost everything that
 * matters here — an owner, a label, whether they are the active choice, and one
 * encrypted secret. The fields each kind uses are grouped below.</p>
 *
 * <p>The {@code secret} column is always ciphertext, written through
 * {@code SecretCipher}: a cluster token, the text of a kubeconfig, a Jenkins API
 * token or a Docker Hub access token. It is never sent back to the browser.</p>
 */
@Entity
@Table(name = "integrations")
@Getter
@Setter
public class Integration {

    public enum Type {
        KUBERNETES,
        JENKINS,
        REGISTRY
    }

    public enum AuthMode {
        /** API server URL plus a bearer token. */
        TOKEN,
        /** The text of a kubeconfig file. */
        KUBECONFIG
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Type type;

    /** What the user calls this connection, e.g. "staging cluster". */
    @Column(nullable = false)
    private String name;

    /** The connection of its type that the dashboard reads for this user. */
    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Lob
    @Column(name = "secret_value")
    private String secret;

    // ---------------- Kubernetes ----------------

    @Enumerated(EnumType.STRING)
    @Column(name = "auth_mode", length = 20)
    private AuthMode authMode;

    @Column(name = "api_url")
    private String apiUrl;

    /** Namespace the dashboard opens on; "all" reads every namespace. */
    @Column(name = "k8s_namespace")
    private String namespace;

    /** Which kubeconfig context to use, when the file holds more than one. */
    @Column(name = "context_name")
    private String contextName;

    @Column(name = "insecure_skip_tls_verify", nullable = false)
    private boolean insecureSkipTlsVerify;

    /** PEM bundle used to verify the API server. Not a secret. */
    @Lob
    @Column(name = "ca_cert")
    private String caCert;

    // ---------------- Jenkins and Docker Hub ----------------

    @Column(name = "base_url")
    private String baseUrl;

    @Column(name = "username")
    private String username;

    /** Comma separated Jenkins jobs; empty means every job the token can see. */
    @Column(name = "jobs")
    private String jobs;

    /** Comma separated Docker Hub repositories. */
    @Column(name = "repositories")
    private String repositories;

    // ---------------- bookkeeping ----------------

    /** UNTESTED, OK or FAILED: the result of the last reachability check. */
    @Column(name = "last_status", length = 20)
    private String lastStatus;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "last_checked_at")
    private LocalDateTime lastCheckedAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
        if (this.lastStatus == null) {
            this.lastStatus = "UNTESTED";
        }
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    /**
     * Key the built client is cached under.
     *
     * <p>Deliberately the id alone rather than anything that changes when the row
     * is written: every path that edits a connection evicts this key, and a key
     * that moved on its own would leave the old client — and its HTTP connection
     * pool — cached forever.</p>
     */
    public String cacheKey() {
        return "connection:" + id;
    }
}
