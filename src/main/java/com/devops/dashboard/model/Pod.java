package com.devops.dashboard.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "pods")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Pod {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String namespace;

    @Column(nullable = false)
    private String node;

    @Column(name = "restart_count", nullable = false)
    private Integer restartCount;

    @Column(nullable = false)
    private String status; // RUNNING, PENDING, COMPLETED, CRASH_LOOP_BACK_OFF, IMAGE_PULL_BACK_OFF

    @Column(name = "cpu_usage", nullable = false)
    private Double cpuUsage; // e.g., CPU cores or percentage

    @Column(name = "memory_usage", nullable = false)
    private Double memoryUsage; // in MBs

    @Column(name = "deployment_id")
    private Long deploymentId; // link to Deployment (if any)
}
