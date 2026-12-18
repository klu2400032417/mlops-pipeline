package com.mlops.pipeline.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AuthRequest(
        @NotBlank(message = "Username or email is required")
        @Size(min = 3, max = 150, message = "Username/email must be between 3 and 150 characters")
        String username,

        @Email(message = "Please enter a valid email address (e.g. name@gmail.com)")
        @Size(max = 150, message = "Email cannot exceed 150 characters")
        String email,

        @NotBlank(message = "Password is required")
        @Size(min = 6, max = 100, message = "Password must be at least 6 characters")
        String password
) {}
