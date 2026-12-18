package com.mlops.pipeline.repository;

import com.mlops.pipeline.entity.PipelineRun;
import com.mlops.pipeline.entity.PipelineStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PipelineRunRepository extends JpaRepository<PipelineRun, Long> {
    List<PipelineRun> findAllByOrderByStartedAtDesc();
    Page<PipelineRun> findAllByOrderByStartedAtDesc(Pageable pageable);
    Page<PipelineRun> findByTriggeredByIdOrderByStartedAtDesc(Long userId, Pageable pageable);
    List<PipelineRun> findByTriggeredByIdOrderByStartedAtDesc(Long userId);
    Page<PipelineRun> findByProjectIdAndTriggeredByIdOrderByStartedAtDesc(Long projectId, Long userId, Pageable pageable);
    Optional<PipelineRun> findByIsActiveTrue();
    Optional<PipelineRun> findByProjectIdAndIsActiveTrue(Long projectId);
    Optional<PipelineRun> findTopByStatusOrderByCompletedAtDesc(PipelineStatus status);
    List<PipelineRun> findByStatusOrderByStartedAtDesc(PipelineStatus status);
}
