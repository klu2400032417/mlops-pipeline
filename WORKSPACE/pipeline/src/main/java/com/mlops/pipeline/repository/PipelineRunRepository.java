package com.mlops.pipeline.repository;

import com.mlops.pipeline.entity.PipelineRun;
import com.mlops.pipeline.entity.PipelineStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PipelineRunRepository extends JpaRepository<PipelineRun, Long> {
    List<PipelineRun> findAllByOrderByStartedAtDesc();
    Optional<PipelineRun> findByIsActiveTrue();
    Optional<PipelineRun> findTopByStatusOrderByCompletedAtDesc(PipelineStatus status);
    List<PipelineRun> findByStatusOrderByStartedAtDesc(PipelineStatus status);
}