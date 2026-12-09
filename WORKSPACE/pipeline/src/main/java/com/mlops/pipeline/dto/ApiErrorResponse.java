package com.mlops.pipeline.dto;

import java.time.LocalDateTime;
import java.util.Map;

public record ApiErrorResponse(
        String requestId,
        String errorCode,
        String message,
        int status,
        LocalDateTime timestamp,
        Map<String, String> fieldErrors
) {}