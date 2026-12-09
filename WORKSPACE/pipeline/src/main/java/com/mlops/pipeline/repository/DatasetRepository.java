package com.mlops.pipeline.repository;

import com.mlops.pipeline.entity.Dataset;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface DatasetRepository extends JpaRepository<Dataset, Long> {
    boolean existsByFileHash(String fileHash);
    Optional<Dataset> findByFileHash(String fileHash);
    List<Dataset> findAllByOrderByCreatedAtDesc();
}