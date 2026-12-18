package com.mlops.pipeline.dto;

public record AuthResponse(
        String token,
        String username,
        String email,
        String role
) {}
