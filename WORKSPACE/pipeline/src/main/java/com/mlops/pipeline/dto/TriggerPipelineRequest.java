package com.mlops.pipeline.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

public record TriggerPipelineRequest(
        @NotNull(message = "Dataset ID is required")
        Long datasetId,

        @NotNull(message = "Minimum accuracy threshold is required")
        @DecimalMin(value = "0.0", message = "Accuracy threshold cannot be negative")
        @DecimalMax(value = "1.0", message = "Accuracy threshold cannot exceed 1.0")
        Double minAccuracyThreshold
) {}