package com.devops.dashboard.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "deployments")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Deployment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String application;

    @Column(nullable = false)
    private String namespace;

    @Column(nullable = false)
    private Integer replicas;

    @Column(name = "available_replicas", nullable = false)
    private Integer availableReplicas;

    @Column(name = "updated_replicas", nullable = false)
    private Integer updatedReplicas;

    @Column(nullable = false)
    private String status; // RUNNING, FAILED, PENDING, ROLLING_UPDATE

    @Column(nullable = false)
    private String version;
}
