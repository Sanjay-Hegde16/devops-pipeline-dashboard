package com.devops.dashboard.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

@Entity
@Table(name = "deployment_logs")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeploymentLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "deployment_id", nullable = false)
    private Long deploymentId;

    @Column(nullable = false)
    private LocalDateTime timestamp;

    @Column(name = "log_content", nullable = false, columnDefinition = "TEXT")
    private String logContent;
}
