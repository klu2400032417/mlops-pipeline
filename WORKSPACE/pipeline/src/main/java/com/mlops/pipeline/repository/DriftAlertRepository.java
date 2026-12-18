package com.mlops.pipeline.repository;

import com.mlops.pipeline.entity.DriftAlert;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DriftAlertRepository extends JpaRepository<DriftAlert, Long> {
    Page<DriftAlert> findByModelIdOrderByCreatedAtDesc(Long modelId, Pageable pageable);
    List<DriftAlert> findTop20ByModelIdOrderByCreatedAtDesc(Long modelId);
    Page<DriftAlert> findAllByOrderByCreatedAtDesc(Pageable pageable);
    long countByModelIdAndAcknowledgedFalse(Long modelId);
    long countByModelId(Long modelId);
}
