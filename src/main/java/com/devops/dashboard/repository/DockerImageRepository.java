package com.devops.dashboard.repository;

import com.devops.dashboard.model.DockerImage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface DockerImageRepository extends JpaRepository<DockerImage, Long> {
    List<DockerImage> findAllByOrderByCreatedAtDesc();
}
