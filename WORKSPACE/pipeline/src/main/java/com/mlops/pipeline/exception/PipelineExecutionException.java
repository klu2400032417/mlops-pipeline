package com.mlops.pipeline.exception;

public class PipelineExecutionException extends RuntimeException {
    public PipelineExecutionException(String message) {
        super(message);
    }
}