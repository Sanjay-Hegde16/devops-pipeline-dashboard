package com.devops.dashboard.repository;

import com.devops.dashboard.model.DeploymentLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;

@Repository
public interface DeploymentLogRepository extends JpaRepository<DeploymentLog, Long> {
    Optional<DeploymentLog> findFirstByDeploymentIdOrderByTimestampDesc(Long deploymentId);
}
