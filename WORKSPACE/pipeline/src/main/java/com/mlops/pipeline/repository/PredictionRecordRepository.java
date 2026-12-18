package com.mlops.pipeline.repository;

import com.mlops.pipeline.entity.PredictionRecord;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PredictionRecordRepository extends JpaRepository<PredictionRecord, Long> {
    Page<PredictionRecord> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable pageable);
    Page<PredictionRecord> findByModelIdOrderByCreatedAtDesc(Long modelId, Pageable pageable);
    Optional<PredictionRecord> findByIdAndUserId(Long id, Long userId);
    long countByModelId(Long modelId);
}
