package com.devops.dashboard.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

@Entity
@Table(name = "pipelines")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Pipeline {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "pipeline_name", nullable = false)
    private String pipelineName;

    @Column(name = "build_number", nullable = false)
    private Integer buildNumber;

    @Column(nullable = false)
    private String status; // SUCCESS, FAILED, RUNNING

    @Column(nullable = false)
    private Long duration; // in seconds

    @Column(nullable = false)
    private String branch;

    @Column(name = "triggered_by", nullable = false)
    private String triggeredBy;

    @Column(nullable = false)
    private LocalDateTime timestamp;
}
