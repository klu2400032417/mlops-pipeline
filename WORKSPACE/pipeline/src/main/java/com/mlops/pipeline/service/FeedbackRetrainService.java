package com.mlops.pipeline.service;

import com.mlops.pipeline.dto.TriggerPipelineRequest;
import com.mlops.pipeline.entity.*;
import com.mlops.pipeline.exception.PipelineExecutionException;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.DatasetRepository;
import com.mlops.pipeline.repository.FeedbackRepository;
import com.mlops.pipeline.repository.ModelArtifactRepository;
import com.mlops.pipeline.repository.PredictionRecordRepository;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.util.JsonCodec;
import com.mlops.pipeline.util.StorageSafetyUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class FeedbackRetrainService {

    private final FeedbackRepository feedbackRepository;
    private final PredictionRecordRepository predictionRepository;
    private final ModelArtifactRepository modelRepository;
    private final DatasetRepository datasetRepository;
    private final DatasetService datasetService;
    private final PipelineService pipelineService;
    private final AccessGuard accessGuard;
    private final AuditService auditService;
    private final JsonCodec jsonCodec;

    @Value("${storage.datasets-dir:./data/datasets}")
    private String datasetsDir;

    @Transactional
    public FeedbackEntry submitFeedback(Long predictionId, String correctedLabel, String notes, AppUser actor) {
        PredictionRecord pred = predictionRepository.findById(predictionId)
                .orElseThrow(() -> new ResourceNotFoundException("Prediction not found: " + predictionId));
        if (!accessGuard.isReviewerOrAdmin(actor) && !Objects.equals(pred.getUserId(), actor.getId())) {
            throw new org.springframework.security.access.AccessDeniedException("You cannot submit feedback on another user's prediction.");
        }

        Long datasetId = null;
        if (pred.getModelId() != null) {
            datasetId = modelRepository.findById(pred.getModelId())
                    .map(ModelArtifact::getDatasetId)
                    .orElse(null);
        }

        FeedbackEntry entry = feedbackRepository.save(FeedbackEntry.builder()
                .predictionId(pred.getId())
                .modelId(pred.getModelId())
                .datasetId(datasetId)
                .submittedBy(actor)
                .correctedLabel(correctedLabel.trim())
                .notes(notes)
                .verified(false)
                .build());

        auditService.log(actor.getUsername(), "SUBMIT_FEEDBACK", String.valueOf(entry.getId()),
                "Override for prediction #" + predictionId + " -> " + correctedLabel);
        return entry;
    }

    @Transactional
    public FeedbackEntry verifyFeedback(Long feedbackId, boolean verified, AppUser actor) {
        FeedbackEntry entry = feedbackRepository.findById(feedbackId)
                .orElseThrow(() -> new ResourceNotFoundException("Feedback entry not found: " + feedbackId));
        if (!accessGuard.isReviewerOrAdmin(actor) && !entry.getSubmittedBy().getId().equals(actor.getId())) {
            throw new org.springframework.security.access.AccessDeniedException("Not permitted to verify this feedback entry.");
        }
        entry.setVerified(verified);
        entry.setVerifiedBy(actor);
        entry.setVerifiedAt(LocalDateTime.now());
        FeedbackEntry saved = feedbackRepository.save(entry);
        auditService.log(actor.getUsername(), "VERIFY_FEEDBACK", String.valueOf(feedbackId),
                "Verified=" + verified);
        return saved;
    }

    public Page<FeedbackEntry> listFeedback(AppUser actor, Pageable pageable) {
        if (accessGuard.isReviewerOrAdmin(actor)) {
            return feedbackRepository.findAllByOrderByCreatedAtDesc(pageable);
        }
        return feedbackRepository.findBySubmittedByIdOrderByCreatedAtDesc(actor.getId(), pageable);
    }

    @Transactional
    public Map<String, Object> mergeVerifiedFeedbackAndRetrain(
            Long parentDatasetId,
            Double minAccuracyThreshold,
            String algorithm,
            String dispatchMode,
            AppUser actor) {

        Dataset parent = datasetService.getAuthorizedDataset(parentDatasetId, actor, true);
        if (!Set.of("csv", "tsv").contains(parent.getDatasetFormat().toLowerCase())) {
            throw new IllegalArgumentException("One-click feedback merge currently supports CSV/TSV parent datasets.");
        }

        List<FeedbackEntry> entries = feedbackRepository.findByDatasetIdAndVerifiedTrueAndUsedInDatasetIdIsNull(parent.getId());
        if (entries.isEmpty()) {
            throw new IllegalArgumentException("No verified, unmerged feedback entries exist for dataset #" + parent.getId() + ".");
        }

        String delimiter = parent.getDatasetFormat().equalsIgnoreCase("tsv") ? "\t" : ",";
        try {
            List<String> lines = Files.readAllLines(Path.of(parent.getFilePath()), StandardCharsets.UTF_8);
            if (lines.isEmpty()) {
                throw new IllegalArgumentException("Parent dataset file is empty.");
            }
            String header = lines.get(0);
            List<String> cols = Arrays.stream(header.split(java.util.regex.Pattern.quote(delimiter), -1))
                    .map(String::trim)
                    .toList();
            String targetCol = parent.getTargetColumn() != null ? parent.getTargetColumn() : cols.get(cols.size() - 1);

            StringBuilder merged = new StringBuilder();
            for (String line : lines) {
                if (!line.isBlank()) {
                    merged.append(line).append("\n");
                }
            }

            int appended = 0;
            for (FeedbackEntry fb : entries) {
                PredictionRecord pred = predictionRepository.findById(fb.getPredictionId()).orElse(null);
                if (pred == null) continue;
                Map<String, Object> features = jsonCodec.toMap(pred.getInputFeaturesJson());
                List<String> rowVals = new ArrayList<>();
                for (String col : cols) {
                    if (col.equals(targetCol)) {
                        rowVals.add(escapeCsv(fb.getCorrectedLabel(), delimiter));
                    } else {
                        Object v = features.get(col);
                        rowVals.add(escapeCsv(v != null ? String.valueOf(v) : "", delimiter));
                    }
                }
                merged.append(String.join(delimiter, rowVals)).append("\n");
                appended++;
            }

            byte[] mergedBytes = merged.toString().getBytes(StandardCharsets.UTF_8);
            String newHash = StorageSafetyUtil.sha256Hex(mergedBytes);
            int nextVersion = parent.getVersion() + 1;
            String newName = parent.getName().replaceAll("(\\.[^.]+)$", "_fb_v" + nextVersion + "$1");

            Path targetDir = StorageSafetyUtil.safeResolve(
                    Paths.get(datasetsDir),
                    String.valueOf(actor.getId()),
                    String.valueOf(parent.getProject().getId())
            );
            Files.createDirectories(targetDir);
            Path targetPath = StorageSafetyUtil.safeResolve(targetDir, newHash.substring(0, 12) + "_" + newName);
            Files.write(targetPath, mergedBytes);

            Dataset child = datasetRepository.save(Dataset.builder()
                    .name(newName)
                    .fileHash(newHash)
                    .filePath(targetPath.toAbsolutePath().toString())
                    .rowCount(parent.getRowCount() + appended)
                    .duplicateCount(parent.getDuplicateCount())
                    .schemaVersion("v" + nextVersion + ".0")
                    .datasetFormat(parent.getDatasetFormat())
                    .mimeType(parent.getMimeType())
                    .fileSizeBytes((long) mergedBytes.length)
                    .source("Feedback-merged from dataset #" + parent.getId())
                    .license(parent.getLicense())
                    .collectionDate(parent.getCollectionDate())
                    .schemaJson(parent.getSchemaJson())
                    .units(parent.getUnits())
                    .missingValueRule(parent.getMissingValueRule())
                    .retentionPeriod(parent.getRetentionPeriod())
                    .piiWarningJson(parent.getPiiWarningJson())
                    .piiConfirmed(parent.getPiiConfirmed())
                    .targetColumn(targetCol)
                    .featureColumnsJson(parent.getFeatureColumnsJson())
                    .droppedColumnsJson(parent.getDroppedColumnsJson())
                    .taskType(parent.getTaskType())
                    .parentDatasetId(parent.getId())
                    .owner(actor)
                    .uploadedBy(actor)
                    .project(parent.getProject())
                    .version(nextVersion)
                    .build());

            for (FeedbackEntry fb : entries) {
                fb.setUsedInDatasetId(child.getId());
                feedbackRepository.save(fb);
            }

            auditService.log(actor.getUsername(), "FEEDBACK_MERGE_DATASET", String.valueOf(child.getId()),
                    "Merged " + appended + " verified feedback rows into dataset #" + child.getId()
                            + " (parent=#" + parent.getId() + ")");

            PipelineRun run = pipelineService.triggerPipeline(
                    new TriggerPipelineRequest(
                            child.getId(),
                            minAccuracyThreshold != null ? minAccuracyThreshold : 0.70,
                            algorithm,
                            child.getTaskType(),
                            targetCol,
                            null,
                            null,
                            child.getMissingValueRule(),
                            true,
                            dispatchMode
                    ),
                    actor.getUsername()
            );

            return Map.of(
                    "parentDatasetId", parent.getId(),
                    "mergedDataset", child,
                    "mergedFeedbackCount", appended,
                    "pipelineRun", run
            );
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new PipelineExecutionException("Failed to merge verified feedback and retrain: " + e.getMessage());
        }
    }

    private String escapeCsv(String val, String delimiter) {
        if (val == null) return "";
        if (val.contains(delimiter) || val.contains("\"") || val.contains("\n")) {
            return "\"" + val.replace("\"", "\"\"") + "\"";
        }
        return val;
    }
}
