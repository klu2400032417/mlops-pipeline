package com.mlops.pipeline.repository;

import com.mlops.pipeline.entity.FeedbackEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FeedbackRepository extends JpaRepository<FeedbackEntry, Long> {
    Page<FeedbackEntry> findBySubmittedByIdOrderByCreatedAtDesc(Long userId, Pageable pageable);
    Page<FeedbackEntry> findByModelIdOrderByCreatedAtDesc(Long modelId, Pageable pageable);
    Page<FeedbackEntry> findAllByOrderByCreatedAtDesc(Pageable pageable);
    List<FeedbackEntry> findByDatasetIdAndVerifiedTrueAndUsedInDatasetIdIsNull(Long datasetId);
    List<FeedbackEntry> findByModelIdAndVerifiedTrueAndUsedInDatasetIdIsNull(Long modelId);
    long countByDatasetIdAndVerifiedTrueAndUsedInDatasetIdIsNull(Long datasetId);
}
