package com.mlops.pipeline.controller;

import com.mlops.pipeline.entity.*;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.AppUserRepository;
import com.mlops.pipeline.repository.DriftAlertRepository;
import com.mlops.pipeline.repository.ModelArtifactRepository;
import com.mlops.pipeline.service.AuditService;
import com.mlops.pipeline.service.PipelineService;
import com.mlops.pipeline.service.PlatformConfigService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private final PipelineService pipelineService;
    private final AuditService auditService;
    private final AppUserRepository userRepository;
    private final PlatformConfigService configService;
    private final ModelArtifactRepository modelRepository;
    private final DriftAlertRepository driftAlertRepository;
    private final RestClient mlServiceRestClient;

    public AdminController(
            PipelineService pipelineService,
            AuditService auditService,
            AppUserRepository userRepository,
            PlatformConfigService configService,
            ModelArtifactRepository modelRepository,
            DriftAlertRepository driftAlertRepository,
            @Qualifier("mlServiceRestClient") RestClient mlServiceRestClient) {
        this.pipelineService = pipelineService;
        this.auditService = auditService;
        this.userRepository = userRepository;
        this.configService = configService;
        this.modelRepository = modelRepository;
        this.driftAlertRepository = driftAlertRepository;
        this.mlServiceRestClient = mlServiceRestClient;
    }

    public record UpdateUserRoleRequest(@NotNull Role role, Boolean active) {}
    public record UpdateConfigRequest(@NotBlank String value, String description) {}

    @PostMapping("/rollback/{runId}")
    public ResponseEntity<PipelineRun> rollbackModel(
            @PathVariable Long runId,
            Authentication authentication) {
        return ResponseEntity.ok(pipelineService.rollbackToRun(runId, authentication.getName()));
    }

    @GetMapping("/audit-logs")
    public ResponseEntity<Page<AuditLog>> getAuditLogs(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(auditService.getLogsPaged(PageRequest.of(page, Math.min(size, 200))));
    }

    @GetMapping("/users")
    public ResponseEntity<Page<AppUser>> listUsers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return ResponseEntity.ok(userRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(page, Math.min(size, 100))));
    }

    @PutMapping("/users/{id}/role")
    public ResponseEntity<AppUser> updateUserRole(
            @PathVariable Long id,
            @Valid @RequestBody UpdateUserRoleRequest request,
            Authentication authentication) {
        AppUser user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + id));
        user.setRole(request.role());
        if (request.active() != null) {
            user.setActive(request.active());
        }
        AppUser saved = userRepository.save(user);
        auditService.log(authentication.getName(), "UPDATE_USER_ROLE", String.valueOf(id),
                "User " + user.getUsername() + " -> role=" + request.role() + ", active=" + user.getActive());
        return ResponseEntity.ok(saved);
    }

    @GetMapping("/config")
    public ResponseEntity<List<PlatformConfig>> getConfig() {
        return ResponseEntity.ok(configService.getAll());
    }

    @PutMapping("/config/{key}")
    public ResponseEntity<PlatformConfig> updateConfig(
            @PathVariable String key,
            @Valid @RequestBody UpdateConfigRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(configService.upsert(key, request.value(), request.description(), authentication.getName()));
    }

    @GetMapping("/system-health")
    public ResponseEntity<Map<String, Object>> getSystemHealth() {
        Object mlHealth;
        try {
            mlHealth = mlServiceRestClient.get().uri("/health").retrieve().body(Map.class);
        } catch (Exception e) {
            mlHealth = Map.of("status", "DOWN", "error", e.getMessage());
        }
        return ResponseEntity.ok(Map.of(
                "backend", "UP",
                "mlService", mlHealth != null ? mlHealth : Map.of("status", "UNKNOWN"),
                "usersCount", userRepository.count(),
                "modelsCount", modelRepository.count(),
                "pendingReviews", modelRepository.countByStatus(ModelStatus.PENDING_REVIEW),
                "driftAlertsCount", driftAlertRepository.count()
        ));
    }
}
