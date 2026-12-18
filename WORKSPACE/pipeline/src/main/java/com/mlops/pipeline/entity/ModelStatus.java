package com.mlops.pipeline.entity;

public enum ModelStatus {
    VALIDATING,
    PENDING_REVIEW,
    APPROVED,
    REJECTED,
    FAILED
}
