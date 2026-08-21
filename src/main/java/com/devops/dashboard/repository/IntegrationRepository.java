package com.devops.dashboard.repository;

import com.devops.dashboard.model.Integration;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface IntegrationRepository extends JpaRepository<Integration, Long> {

    List<Integration> findByOwnerIdOrderByTypeAscNameAsc(Long ownerId);

    List<Integration> findByOwnerIdAndType(Long ownerId, Integration.Type type);

    /**
     * A list rather than an Optional on purpose: two rows of one type could be
     * marked active by two writes racing each other, and a single-result query
     * would then throw on every dashboard poll, leaving the user unable to load
     * the page that would let them fix it.
     */
    List<Integration> findByOwnerIdAndTypeAndActiveTrueOrderByIdDesc(Long ownerId, Integration.Type type);

    Optional<Integration> findByIdAndOwnerId(Long id, Long ownerId);

    long countByOwnerId(Long ownerId);
}
