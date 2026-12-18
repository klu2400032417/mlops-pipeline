package com.mlops.pipeline.entity;

public enum PipelineStatus {
    QUEUED,
    RUNNING,
    PASSED,
    FAILED,
    ROLLED_BACK
}