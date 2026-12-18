package com.mlops.pipeline.controller;

import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.Dataset;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.service.DatasetService;
import com.mlops.pipeline.service.FeedbackRetrainService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/datasets")
@RequiredArgsConstructor
public class DatasetController {

    private final DatasetService datasetService;
    private final FeedbackRetrainService feedbackRetrainService;
    private final AccessGuard accessGuard;

    public record SchemaSelectionRequest(
            String targetColumn,
            List<String> featureColumns,
            List<String> droppedColumns,
            String missingValueRule,
            Boolean piiConfirmed
    ) {}

    public record RetrainFromFeedbackRequest(
            Double minAccuracyThreshold,
            String algorithm,
            String dispatchMode
    ) {}

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Dataset> uploadDataset(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "projectId", required = false) Long projectId,
            @RequestParam(value = "schemaVersion", defaultValue = "v1.0") String schemaVersion,
            @RequestParam(value = "source", required = false) String source,
            @RequestParam(value = "license", required = false) String license,
            @RequestParam(value = "collectionDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate collectionDate,
            @RequestParam(value = "units", required = false) String units,
            @RequestParam(value = "missingValueRule", defaultValue = "drop") String missingValueRule,
            @RequestParam(value = "retentionPeriod", required = false) String retentionPeriod,
            @RequestParam(value = "piiConfirmed", defaultValue = "false") Boolean piiConfirmed,
            Authentication authentication) {
        Dataset saved = datasetService.uploadDataset(
                file, projectId, schemaVersion, source, license, collectionDate,
                units, missingValueRule, retentionPeriod, piiConfirmed, authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @GetMapping
    public ResponseEntity<Page<Dataset>> getAllDatasets(
            @RequestParam(value = "projectId", required = false) Long projectId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication authentication) {
        AppUser user = accessGuard.requireUser(authentication);
        return ResponseEntity.ok(datasetService.listDatasets(user, projectId, PageRequest.of(page, Math.min(size, 100))));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Dataset> getDataset(@PathVariable Long id, Authentication authentication) {
        AppUser user = accessGuard.requireUser(authentication);
        return ResponseEntity.ok(datasetService.getAuthorizedDataset(id, user, false));
    }

    @GetMapping("/{id}/preview")
    public ResponseEntity<Map<String, Object>> previewDataset(
            @PathVariable Long id,
            @RequestParam(value = "targetColumn", required = false) String targetColumn,
            Authentication authentication) {
        AppUser user = accessGuard.requireUser(authentication);
        return ResponseEntity.ok(datasetService.previewDataset(id, targetColumn, user));
    }

    @PutMapping("/{id}/schema-selection")
    public ResponseEntity<Dataset> updateSchemaSelection(
            @PathVariable Long id,
            @RequestBody SchemaSelectionRequest request,
            Authentication authentication) {
        AppUser user = accessGuard.requireUser(authentication);
        return ResponseEntity.ok(datasetService.updateSchemaSelection(
                id,
                request.targetColumn(),
                request.featureColumns(),
                request.droppedColumns(),
                request.missingValueRule(),
                request.piiConfirmed(),
                user));
    }

    @GetMapping("/{id}/lineage")
    public ResponseEntity<List<Dataset>> getLineage(@PathVariable Long id, Authentication authentication) {
        AppUser user = accessGuard.requireUser(authentication);
        return ResponseEntity.ok(datasetService.getLineage(id, user));
    }

    @PostMapping("/{id}/retrain-from-feedback")
    public ResponseEntity<Map<String, Object>> retrainFromFeedback(
            @PathVariable Long id,
            @RequestBody(required = false) RetrainFromFeedbackRequest request,
            Authentication authentication) {
        AppUser user = accessGuard.requireUser(authentication);
        Double threshold = request != null && request.minAccuracyThreshold() != null ? request.minAccuracyThreshold() : 0.70;
        String algo = request != null ? request.algorithm() : null;
        String mode = request != null ? request.dispatchMode() : null;
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(feedbackRetrainService.mergeVerifiedFeedbackAndRetrain(id, threshold, algo, mode, user));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteDataset(@PathVariable Long id, Authentication authentication) {
        AppUser user = accessGuard.requireUser(authentication);
        datasetService.deleteDataset(id, user);
        return ResponseEntity.noContent().build();
    }
}
