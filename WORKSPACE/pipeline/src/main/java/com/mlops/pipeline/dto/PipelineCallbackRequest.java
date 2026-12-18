package com.mlops.pipeline.dto;

import com.mlops.pipeline.entity.PipelineStatus;
import jakarta.validation.constraints.NotNull;

import java.util.Map;

public record PipelineCallbackRequest(
        @NotNull(message = "Run ID is required")
        Long runId,

        @NotNull(message = "Pipeline status is required")
        PipelineStatus status,

        Double achievedAccuracy,
        String dockerImageTag,
        String gitCommitSha,
        String failureReason,
        Map<String, Object> metrics,
        Map<String, Object> trivySummary
) {}
