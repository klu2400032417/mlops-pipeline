package com.mlops.pipeline.controller;

import com.mlops.pipeline.dto.PipelineCallbackRequest;
import com.mlops.pipeline.dto.TriggerPipelineRequest;
import com.mlops.pipeline.entity.PipelineRun;
import com.mlops.pipeline.service.PipelineService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/pipelines")
@RequiredArgsConstructor
public class PipelineController {

    private final PipelineService pipelineService;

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
    public ResponseEntity<List<PipelineRun>> getPipelineHistory() {
        return ResponseEntity.ok(pipelineService.getAllRuns());
    }
}