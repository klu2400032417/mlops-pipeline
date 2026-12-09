package com.mlops.pipeline.dto;

public record PredictionResponse(
        Object prediction,
        Double confidence,
        String modelVersion,
        Long latencyMs
) {}