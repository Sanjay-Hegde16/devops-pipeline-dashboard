package com.devops.dashboard.repository;

import com.devops.dashboard.model.Pod;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface PodRepository extends JpaRepository<Pod, Long> {
    List<Pod> findByDeploymentId(Long deploymentId);
}
