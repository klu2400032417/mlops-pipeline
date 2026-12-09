package com.mlops.pipeline.controller;

import com.mlops.pipeline.entity.AuditLog;
import com.mlops.pipeline.entity.PipelineRun;
import com.mlops.pipeline.service.AuditService;
import com.mlops.pipeline.service.PipelineService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminController {

    private final PipelineService pipelineService;
    private final AuditService auditService;

    @PostMapping("/rollback/{runId}")
    public ResponseEntity<PipelineRun> rollbackModel(
            @PathVariable Long runId,
            Authentication authentication) {
        return ResponseEntity.ok(pipelineService.rollbackToRun(runId, authentication.getName()));
    }

    @GetMapping("/audit-logs")
    public ResponseEntity<List<AuditLog>> getAuditLogs() {
        return ResponseEntity.ok(auditService.getAllLogs());
    }
}