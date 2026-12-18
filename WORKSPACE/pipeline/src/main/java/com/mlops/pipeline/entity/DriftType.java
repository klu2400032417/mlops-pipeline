package com.mlops.pipeline.entity;

public enum DriftType {
    OUT_OF_RANGE,
    Z_SCORE,
    IQR_OUTLIER,
    UNSEEN_CATEGORY
}
