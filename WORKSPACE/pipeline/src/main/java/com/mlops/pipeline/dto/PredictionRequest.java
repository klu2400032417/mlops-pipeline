package com.mlops.pipeline.dto;

import jakarta.validation.constraints.NotEmpty;
import java.util.Map;

public record PredictionRequest(
        @NotEmpty(message = "Input features map cannot be empty")
        Map<String, Object> features,
        Long modelId
) {}
