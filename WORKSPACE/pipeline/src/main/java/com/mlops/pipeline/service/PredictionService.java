package com.mlops.pipeline.service;

import com.mlops.pipeline.dto.PredictionRequest;
import com.mlops.pipeline.dto.PredictionResponse;
import com.mlops.pipeline.entity.*;
import com.mlops.pipeline.exception.PipelineExecutionException;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.DriftAlertRepository;
import com.mlops.pipeline.repository.ModelArtifactRepository;
import com.mlops.pipeline.repository.PipelineRunRepository;
import com.mlops.pipeline.repository.PredictionRecordRepository;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.util.JsonCodec;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.util.*;

@Service
public class PredictionService {

    private final PipelineRunRepository pipelineRunRepository;
    private final ModelArtifactRepository modelRepository;
    private final PredictionRecordRepository predictionRepository;
    private final DriftAlertRepository driftAlertRepository;
    private final PlatformConfigService configService;
    private final AccessGuard accessGuard;
    private final JsonCodec jsonCodec;
    private final RestClient mlServiceRestClient;

    public PredictionService(
            PipelineRunRepository pipelineRunRepository,
            ModelArtifactRepository modelRepository,
            PredictionRecordRepository predictionRepository,
            DriftAlertRepository driftAlertRepository,
            PlatformConfigService configService,
            AccessGuard accessGuard,
            JsonCodec jsonCodec,
            @Qualifier("mlServiceRestClient") RestClient mlServiceRestClient) {
        this.pipelineRunRepository = pipelineRunRepository;
        this.modelRepository = modelRepository;
        this.predictionRepository = predictionRepository;
        this.driftAlertRepository = driftAlertRepository;
        this.configService = configService;
        this.accessGuard = accessGuard;
        this.jsonCodec = jsonCodec;
        this.mlServiceRestClient = mlServiceRestClient;
    }

    @Transactional
    public PredictionResponse predict(
            PredictionRequest request,
            Long explicitModelId,
            AppUser actor,
            Long apiKeyId,
            Long apiKeyScopedModelId) {

        long startTime = System.currentTimeMillis();
        Long targetModelId = explicitModelId != null ? explicitModelId : request.modelId();

        if (apiKeyScopedModelId != null) {
            if (targetModelId != null && !targetModelId.equals(apiKeyScopedModelId)) {
                throw new AccessDeniedException("API key is not scoped for model #" + targetModelId);
            }
            targetModelId = apiKeyScopedModelId;
        }

        ModelArtifact model = null;
        if (targetModelId != null) {
            final Long resolvedModelId = targetModelId;
            model = modelRepository.findById(resolvedModelId)
                    .orElseThrow(() -> new ResourceNotFoundException("Model not found: " + resolvedModelId));
            accessGuard.assertOwnerReviewerOrAdmin(actor, model.getOwner().getId(), "model");
        } else {
            // Pick user's latest active model if present
            List<ModelArtifact> actives = modelRepository.findByOwnerIdAndIsActiveTrue(actor.getId());
            if (!actives.isEmpty()) {
                model = actives.get(0);
            }
        }

        String modelVersion = model != null
                ? "v" + model.getVersion()
                : pipelineRunRepository.findByIsActiveTrue().map(PipelineRun::getDockerImageTag).orElse("baseline-v1");

        double zscoreThreshold = configService.getDouble("drift_zscore_threshold", 3.0);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("features", request.features());
        payload.put("model_version", modelVersion);
        payload.put("drift_zscore_threshold", zscoreThreshold);
        if (model != null) {
            payload.put("artifact_path", model.getArtifactPath());
            if (model.getMetadataPath() != null) {
                payload.put("metadata_path", model.getMetadataPath());
            }
            payload.put("artifact_format", model.getArtifactFormat());
        }

        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> mlResponse = mlServiceRestClient.post()
                    .uri("/predict")
                    .body(payload)
                    .retrieve()
                    .body(Map.class);

            long latency = System.currentTimeMillis() - startTime;
            Object prediction = mlResponse != null ? mlResponse.get("prediction") : null;
            Double confidence = mlResponse != null ? toDouble(mlResponse.get("confidence")) : null;
            Double uncertainty = mlResponse != null ? toDouble(mlResponse.get("uncertainty")) : null;
            String taskType = mlResponse != null && mlResponse.get("task_type") != null
                    ? String.valueOf(mlResponse.get("task_type"))
                    : (model != null ? model.getTaskType().name() : "CLASSIFICATION");

            @SuppressWarnings("unchecked")
            Map<String, Object> explanations = mlResponse != null && mlResponse.get("explanations") instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : Map.of("method", "none", "contributions", List.of());

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> driftWarnings = mlResponse != null && mlResponse.get("drift_warnings") instanceof List<?> l
                    ? (List<Map<String, Object>>) l : List.of();
            boolean hasDrift = !driftWarnings.isEmpty();

            PredictionRecord record = predictionRepository.save(PredictionRecord.builder()
                    .modelId(model != null ? model.getId() : null)
                    .projectId(model != null ? model.getProject().getId() : null)
                    .userId(actor.getId())
                    .apiKeyId(apiKeyId)
                    .modelVersion(modelVersion)
                    .inputFeaturesJson(jsonCodec.toJson(request.features()))
                    .predictionJson(jsonCodec.toJson(prediction))
                    .confidence(confidence)
                    .uncertainty(uncertainty)
                    .latencyMs(latency)
                    .explanationJson(jsonCodec.toJson(explanations))
                    .hasDrift(hasDrift)
                    .driftSummaryJson(jsonCodec.toJson(driftWarnings))
                    .build());

            if (model != null && hasDrift) {
                for (Map<String, Object> w : driftWarnings) {
                    driftAlertRepository.save(DriftAlert.builder()
                            .modelId(model.getId())
                            .predictionId(record.getId())
                            .featureName(String.valueOf(w.getOrDefault("feature", "unknown")))
                            .severity(parseSeverity(w.get("severity")))
                            .driftType(parseDriftType(w.get("drift_type")))
                            .observedValue(String.valueOf(w.getOrDefault("observed_value", "")))
                            .expectedRange(String.valueOf(w.getOrDefault("expected_range", "")))
                            .message(String.valueOf(w.getOrDefault("message", "Input drift detected")))
                            .acknowledged(false)
                            .build());
                }
            }

            // Update rolling average latency on model
            if (model != null) {
                double prev = model.getAvgLatencyMs() != null ? model.getAvgLatencyMs() : latency;
                model.setAvgLatencyMs(Math.round(((prev * 0.8) + (latency * 0.2)) * 100.0) / 100.0);
                modelRepository.save(model);
            }

            return new PredictionResponse(
                    record.getId(),
                    model != null ? model.getId() : null,
                    prediction,
                    confidence,
                    uncertainty,
                    modelVersion,
                    model != null ? model.getOriginType().name() : "PLATFORM_TRAINED",
                    taskType,
                    latency,
                    explanations,
                    driftWarnings,
                    hasDrift
            );
        } catch (AccessDeniedException | ResourceNotFoundException e) {
            throw e;
        } catch (Exception e) {
            throw new PipelineExecutionException("ML inference service error: " + e.getMessage());
        }
    }

    public Page<PredictionRecord> historyForUser(AppUser user, Pageable pageable) {
        return predictionRepository.findByUserIdOrderByCreatedAtDesc(user.getId(), pageable);
    }

    private Double toDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        try {
            return o != null ? Double.parseDouble(String.valueOf(o)) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private DriftSeverity parseSeverity(Object o) {
        try {
            return DriftSeverity.valueOf(String.valueOf(o).toUpperCase());
        } catch (Exception e) {
            return DriftSeverity.MEDIUM;
        }
    }

    private DriftType parseDriftType(Object o) {
        try {
            return DriftType.valueOf(String.valueOf(o).toUpperCase());
        } catch (Exception e) {
            return DriftType.OUT_OF_RANGE;
        }
    }
}
