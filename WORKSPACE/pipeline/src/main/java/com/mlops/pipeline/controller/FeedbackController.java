package com.mlops.pipeline.controller;

import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.FeedbackEntry;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.service.FeedbackRetrainService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class FeedbackController {

    private final FeedbackRetrainService feedbackService;
    private final AccessGuard accessGuard;

    public record SubmitFeedbackRequest(@NotBlank String correctedLabel, String notes) {}
    public record VerifyFeedbackRequest(Boolean verified) {}

    @PostMapping("/predictions/{predictionId}/feedback")
    public ResponseEntity<FeedbackEntry> submitFeedback(
            @PathVariable Long predictionId,
            @Valid @RequestBody SubmitFeedbackRequest request,
            Authentication auth) {
        AppUser actor = accessGuard.requireUser(auth);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(feedbackService.submitFeedback(predictionId, request.correctedLabel(), request.notes(), actor));
    }

    @GetMapping("/feedback")
    public ResponseEntity<Page<FeedbackEntry>> listFeedback(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication auth) {
        AppUser actor = accessGuard.requireUser(auth);
        return ResponseEntity.ok(feedbackService.listFeedback(actor, PageRequest.of(page, Math.min(size, 100))));
    }

    @PutMapping("/feedback/{id}/verify")
    public ResponseEntity<FeedbackEntry> verifyFeedback(
            @PathVariable Long id,
            @RequestBody VerifyFeedbackRequest request,
            Authentication auth) {
        AppUser actor = accessGuard.requireUser(auth);
        return ResponseEntity.ok(feedbackService.verifyFeedback(id, Boolean.TRUE.equals(request.verified()), actor));
    }
}
