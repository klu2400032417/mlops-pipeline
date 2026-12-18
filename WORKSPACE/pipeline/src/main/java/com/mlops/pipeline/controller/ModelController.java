package com.mlops.pipeline.controller;

import com.mlops.pipeline.dto.PredictionRequest;
import com.mlops.pipeline.dto.PredictionResponse;
import com.mlops.pipeline.entity.ApiKey;
import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.DriftAlert;
import com.mlops.pipeline.entity.ModelArtifact;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.security.ApiKeyAuthenticationFilter;
import com.mlops.pipeline.service.ApiKeyService;
import com.mlops.pipeline.service.ModelRegistryService;
import com.mlops.pipeline.service.PredictionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/models")
@RequiredArgsConstructor
public class ModelController {

    private final ModelRegistryService modelRegistryService;
    private final PredictionService predictionService;
    private final ApiKeyService apiKeyService;
    private final AccessGuard accessGuard;

    public record ReviewDecisionRequest(Boolean approve, String comment) {}
    public record CreateApiKeyRequest(@NotBlank String name, String scopes, Integer expiresInDays) {}

    @GetMapping
    public ResponseEntity<Page<ModelArtifact>> listModels(
            @RequestParam(value = "projectId", required = false) Long projectId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication auth) {
        AppUser user = accessGuard.requireUser(auth);
        return ResponseEntity.ok(modelRegistryService.listModels(user, projectId, PageRequest.of(page, Math.min(size, 100))));
    }

    @GetMapping("/pending-review")
    @PreAuthorize("hasAnyRole('REVIEWER', 'ADMIN')")
    public ResponseEntity<Page<ModelArtifact>> listPending(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(modelRegistryService.listPendingReviews(PageRequest.of(page, Math.min(size, 100))));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ModelArtifact> getModel(@PathVariable Long id, Authentication auth) {
        AppUser user = accessGuard.requireUser(auth);
        return ResponseEntity.ok(modelRegistryService.getAuthorizedModel(id, user, false));
    }

    @GetMapping("/{id}/schema")
    public ResponseEntity<Map<String, Object>> getSchema(@PathVariable Long id, Authentication auth) {
        AppUser user = accessGuard.requireUser(auth);
        return ResponseEntity.ok(modelRegistryService.getModelSchema(id, user));
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ModelArtifact> uploadCustomModel(
            @RequestParam("modelFile") MultipartFile modelFile,
            @RequestParam(value = "metadataFile", required = false) MultipartFile metadataFile,
            @RequestParam(value = "metadataJson", required = false) String metadataJson,
            @RequestParam(value = "projectId", required = false) Long projectId,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "algorithm", required = false) String algorithm,
            @RequestParam(value = "securityWarningAccepted", defaultValue = "false") boolean securityWarningAccepted,
            Authentication auth) {
        AppUser user = accessGuard.requireUser(auth);
        ModelArtifact created = modelRegistryService.uploadCustomModel(
                modelFile, metadataFile, metadataJson, projectId, name, algorithm, securityWarningAccepted, user);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/{id}/review")
    @PreAuthorize("hasAnyRole('REVIEWER', 'ADMIN')")
    public ResponseEntity<ModelArtifact> reviewModel(
            @PathVariable Long id,
            @RequestBody ReviewDecisionRequest request,
            Authentication auth) {
        AppUser reviewer = accessGuard.requireUser(auth);
        boolean approve = Boolean.TRUE.equals(request.approve());
        return ResponseEntity.ok(modelRegistryService.reviewModel(id, approve, request.comment(), reviewer));
    }

    @PostMapping("/{id}/promote")
    public ResponseEntity<ModelArtifact> promoteModel(@PathVariable Long id, Authentication auth) {
        AppUser actor = accessGuard.requireUser(auth);
        return ResponseEntity.ok(modelRegistryService.promoteModel(id, actor));
    }

    @GetMapping("/compare")
    public ResponseEntity<Map<String, Object>> compareModels(
            @RequestParam("left") Long left,
            @RequestParam("right") Long right,
            Authentication auth) {
        AppUser actor = accessGuard.requireUser(auth);
        return ResponseEntity.ok(modelRegistryService.compareModels(left, right, actor));
    }

    @PostMapping("/{id}/predict")
    public ResponseEntity<PredictionResponse> predictWithModel(
            @PathVariable Long id,
            @Valid @RequestBody PredictionRequest request,
            HttpServletRequest servletRequest,
            Authentication auth) {
        AppUser actor = accessGuard.requireUser(auth);
        Long apiKeyId = (Long) servletRequest.getAttribute(ApiKeyAuthenticationFilter.ATTR_API_KEY_ID);
        Long apiKeyModelId = (Long) servletRequest.getAttribute(ApiKeyAuthenticationFilter.ATTR_API_KEY_MODEL_ID);
        return ResponseEntity.ok(predictionService.predict(request, id, actor, apiKeyId, apiKeyModelId));
    }

    @GetMapping("/{id}/drift-alerts")
    public ResponseEntity<Page<DriftAlert>> getDriftAlerts(
            @PathVariable Long id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication auth) {
        AppUser actor = accessGuard.requireUser(auth);
        return ResponseEntity.ok(modelRegistryService.listDriftAlerts(id, actor, PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping("/{id}/api-keys")
    public ResponseEntity<Map<String, Object>> createApiKey(
            @PathVariable Long id,
            @Valid @RequestBody CreateApiKeyRequest request,
            Authentication auth) {
        AppUser actor = accessGuard.requireUser(auth);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(apiKeyService.createKey(id, request.name(), request.scopes(), request.expiresInDays(), actor));
    }

    @GetMapping("/{id}/api-keys")
    public ResponseEntity<List<ApiKey>> listApiKeys(@PathVariable Long id, Authentication auth) {
        AppUser actor = accessGuard.requireUser(auth);
        return ResponseEntity.ok(apiKeyService.listForModel(id, actor));
    }

    @DeleteMapping("/api-keys/{keyId}")
    public ResponseEntity<ApiKey> revokeApiKey(@PathVariable Long keyId, Authentication auth) {
        AppUser actor = accessGuard.requireUser(auth);
        return ResponseEntity.ok(apiKeyService.revokeKey(keyId, actor));
    }
}
