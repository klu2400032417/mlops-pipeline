package com.mlops.pipeline.dto;

import java.util.List;
import java.util.Map;

public record PredictionResponse(
        Long predictionId,
        Long modelId,
        Object prediction,
        Double confidence,
        Double uncertainty,
        String modelVersion,
        String originType,
        String taskType,
        Long latencyMs,
        Map<String, Object> explanations,
        List<Map<String, Object>> driftWarnings,
        Boolean hasDrift
) {}
