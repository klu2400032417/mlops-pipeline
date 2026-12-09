package com.mlops.pipeline.dto;

import com.mlops.pipeline.entity.PipelineStatus;
import jakarta.validation.constraints.NotNull;

public record PipelineCallbackRequest(
        @NotNull(message = "Run ID is required")
        Long runId,

        @NotNull(message = "Pipeline status is required")
        PipelineStatus status,

        Double achievedAccuracy,
        String dockerImageTag,
        String gitCommitSha,
        String failureReason
) {}