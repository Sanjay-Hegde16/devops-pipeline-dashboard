package com.devops.dashboard.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

@Entity
@Table(name = "docker_images")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DockerImage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "image_name", nullable = false)
    private String imageName;

    @Column(nullable = false)
    private String tag;

    @Column(nullable = false)
    private String size; // e.g. "154MB"

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
