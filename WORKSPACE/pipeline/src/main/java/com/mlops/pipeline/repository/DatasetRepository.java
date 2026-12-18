package com.mlops.pipeline.repository;

import com.mlops.pipeline.entity.Dataset;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface DatasetRepository extends JpaRepository<Dataset, Long> {
    boolean existsByFileHash(String fileHash);
    Optional<Dataset> findByFileHash(String fileHash);
    Optional<Dataset> findByOwnerIdAndProjectIdAndFileHash(Long ownerId, Long projectId, String fileHash);
    boolean existsByOwnerIdAndProjectIdAndFileHash(Long ownerId, Long projectId, String fileHash);
    List<Dataset> findAllByOrderByCreatedAtDesc();
    Page<Dataset> findAllByOrderByCreatedAtDesc(Pageable pageable);
    Page<Dataset> findByOwnerIdOrderByCreatedAtDesc(Long ownerId, Pageable pageable);
    List<Dataset> findByOwnerIdOrderByCreatedAtDesc(Long ownerId);
    Page<Dataset> findByOwnerIdAndProjectIdOrderByCreatedAtDesc(Long ownerId, Long projectId, Pageable pageable);
    Optional<Dataset> findByIdAndOwnerId(Long id, Long ownerId);
}
