package com.mlops.pipeline.controller;

import com.mlops.pipeline.dto.PipelineCallbackRequest;
import com.mlops.pipeline.dto.TriggerPipelineRequest;
import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.PipelineRun;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.service.PipelineService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/pipelines")
@RequiredArgsConstructor
public class PipelineController {

    private final PipelineService pipelineService;
    private final AccessGuard accessGuard;

    @PostMapping("/trigger")
    public ResponseEntity<PipelineRun> triggerPipeline(
            @Valid @RequestBody TriggerPipelineRequest request,
            Authentication authentication) {
        PipelineRun run = pipelineService.triggerPipeline(request, authentication.getName());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(run);
    }

    @PostMapping("/callback")
    public ResponseEntity<PipelineRun> handleWebhookCallback(
            @RequestHeader(value = "X-Webhook-Secret", required = false) String webhookSecret,
            @Valid @RequestBody PipelineCallbackRequest callback) {
        return ResponseEntity.ok(pipelineService.handleWebhookCallback(webhookSecret, callback));
    }

    @GetMapping
    public ResponseEntity<Page<PipelineRun>> getPipelineHistory(
            @RequestParam(value = "projectId", required = false) Long projectId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication authentication) {
        AppUser user = accessGuard.requireUser(authentication);
        return ResponseEntity.ok(pipelineService.listRuns(user, projectId, PageRequest.of(page, Math.min(size, 100))));
    }
}
