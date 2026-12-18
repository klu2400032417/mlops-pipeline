package com.mlops.pipeline.repository;

import com.mlops.pipeline.entity.ModelArtifact;
import com.mlops.pipeline.entity.ModelStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ModelArtifactRepository extends JpaRepository<ModelArtifact, Long> {
    Page<ModelArtifact> findByOwnerIdOrderByCreatedAtDesc(Long ownerId, Pageable pageable);
    List<ModelArtifact> findByOwnerIdOrderByCreatedAtDesc(Long ownerId);
    Page<ModelArtifact> findByOwnerIdAndProjectIdOrderByVersionDesc(Long ownerId, Long projectId, Pageable pageable);
    Page<ModelArtifact> findAllByOrderByCreatedAtDesc(Pageable pageable);
    Page<ModelArtifact> findByStatusOrderByCreatedAtDesc(ModelStatus status, Pageable pageable);
    Optional<ModelArtifact> findByIdAndOwnerId(Long id, Long ownerId);
    Optional<ModelArtifact> findByProjectIdAndIsActiveTrue(Long projectId);
    List<ModelArtifact> findByOwnerIdAndIsActiveTrue(Long ownerId);
    Optional<ModelArtifact> findTopByProjectIdOrderByVersionDesc(Long projectId);
    long countByStatus(ModelStatus status);
}
