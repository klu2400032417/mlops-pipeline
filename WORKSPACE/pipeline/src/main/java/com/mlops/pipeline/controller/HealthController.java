package com.mlops.pipeline.controller;

import com.mlops.pipeline.dto.PredictionRequest;
import com.mlops.pipeline.dto.PredictionResponse;
import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.PredictionRecord;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.security.ApiKeyAuthenticationFilter;
import com.mlops.pipeline.service.PredictionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class HealthController {

    private final PredictionService predictionService;
    private final AccessGuard accessGuard;

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> healthCheck() {
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "service", "mlops-control-plane",
                "version", "2.0.0",
                "timestamp", LocalDateTime.now()
        ));
    }

    @PostMapping("/predict")
    public ResponseEntity<PredictionResponse> predict(
            @Valid @RequestBody PredictionRequest request,
            HttpServletRequest servletRequest,
            Authentication authentication) {
        AppUser actor = accessGuard.requireUser(authentication);
        Long apiKeyId = (Long) servletRequest.getAttribute(ApiKeyAuthenticationFilter.ATTR_API_KEY_ID);
        Long apiKeyModelId = (Long) servletRequest.getAttribute(ApiKeyAuthenticationFilter.ATTR_API_KEY_MODEL_ID);
        return ResponseEntity.ok(predictionService.predict(request, request.modelId(), actor, apiKeyId, apiKeyModelId));
    }

    @GetMapping("/predictions/history")
    public ResponseEntity<Page<PredictionRecord>> predictionHistory(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication authentication) {
        AppUser actor = accessGuard.requireUser(authentication);
        return ResponseEntity.ok(predictionService.historyForUser(actor, PageRequest.of(page, Math.min(size, 100))));
    }
}
