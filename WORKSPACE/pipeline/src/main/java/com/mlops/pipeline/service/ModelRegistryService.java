package com.mlops.pipeline.service;

import com.mlops.pipeline.entity.*;
import com.mlops.pipeline.exception.PipelineExecutionException;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.DriftAlertRepository;
import com.mlops.pipeline.repository.ModelArtifactRepository;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.util.JsonCodec;
import com.mlops.pipeline.util.StorageSafetyUtil;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class ModelRegistryService {

    private final ModelArtifactRepository modelRepository;
    private final DriftAlertRepository driftAlertRepository;
    private final ProjectService projectService;
    private final PlatformConfigService configService;
    private final AccessGuard accessGuard;
    private final AuditService auditService;
    private final JsonCodec jsonCodec;
    private final RestClient mlServiceRestClient;

    @Value("${storage.artifacts-dir:./data/artifacts}")
    private String artifactsDir;

    public ModelRegistryService(
            ModelArtifactRepository modelRepository,
            DriftAlertRepository driftAlertRepository,
            ProjectService projectService,
            PlatformConfigService configService,
            AccessGuard accessGuard,
            AuditService auditService,
            JsonCodec jsonCodec,
            @Qualifier("mlServiceRestClient") RestClient mlServiceRestClient) {
        this.modelRepository = modelRepository;
        this.driftAlertRepository = driftAlertRepository;
        this.projectService = projectService;
        this.configService = configService;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
        this.jsonCodec = jsonCodec;
        this.mlServiceRestClient = mlServiceRestClient;
    }

    public Page<ModelArtifact> listModels(AppUser actor, Long projectId, Pageable pageable) {
        if (projectId != null) {
            projectService.getAuthorizedProject(projectId, actor);
            if (accessGuard.isReviewerOrAdmin(actor)) {
                return modelRepository.findAllByOrderByCreatedAtDesc(pageable);
            }
            return modelRepository.findByOwnerIdAndProjectIdOrderByVersionDesc(actor.getId(), projectId, pageable);
        }
        if (accessGuard.isReviewerOrAdmin(actor)) {
            return modelRepository.findAllByOrderByCreatedAtDesc(pageable);
        }
        return modelRepository.findByOwnerIdOrderByCreatedAtDesc(actor.getId(), pageable);
    }

    public Page<ModelArtifact> listPendingReviews(Pageable pageable) {
        return modelRepository.findByStatusOrderByCreatedAtDesc(ModelStatus.PENDING_REVIEW, pageable);
    }

    public ModelArtifact getAuthorizedModel(Long modelId, AppUser actor, boolean requireOwner) {
        ModelArtifact model = modelRepository.findById(modelId)
                .orElseThrow(() -> new ResourceNotFoundException("Model not found: " + modelId));
        if (requireOwner) {
            accessGuard.assertOwnerOrAdmin(actor, model.getOwner().getId(), "model");
        } else {
            accessGuard.assertOwnerReviewerOrAdmin(actor, model.getOwner().getId(), "model");
        }
        return model;
    }

    public int nextVersionForProject(Long projectId) {
        return modelRepository.findTopByProjectIdOrderByVersionDesc(projectId)
                .map(m -> m.getVersion() + 1)
                .orElse(1);
    }

    public Path prepareVersionedArtifactDir(Long ownerId, Long projectId, int version) {
        return StorageSafetyUtil.safeResolve(
                Paths.get(artifactsDir),
                String.valueOf(ownerId),
                String.valueOf(projectId),
                "v" + version
        );
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public ModelArtifact uploadCustomModel(
            MultipartFile modelFile,
            MultipartFile metadataFile,
            String metadataJsonText,
            Long projectId,
            String modelName,
            String algorithm,
            boolean securityWarningAccepted,
            AppUser owner) {

        if (modelFile == null || modelFile.isEmpty()) {
            throw new IllegalArgumentException("Model artifact file cannot be empty.");
        }

        String safeName = StorageSafetyUtil.sanitizeFilename(modelFile.getOriginalFilename());
        String ext = StorageSafetyUtil.getExtensionLower(safeName);
        if (!StorageSafetyUtil.ALLOWED_BYOM_EXTENSIONS.contains(ext)) {
            throw new IllegalArgumentException(
                    "Unsupported model artifact format '" + ext + "'. Allowed: .onnx (recommended), .joblib, .pkl");
        }
        String fmt = ext.substring(1);

        if (Set.of("joblib", "pkl").contains(fmt)) {
            if (!configService.getBoolean("allow_pickle_byom", true)) {
                throw new IllegalArgumentException("Uploading .joblib/.pkl artifacts is disabled by platform policy. Please upload .onnx.");
            }
            if (!securityWarningAccepted) {
                throw new IllegalArgumentException(
                        "Security warning acknowledgment is required before uploading .joblib/.pkl model artifacts.");
            }
        }

        long maxBytes = configService.getInt("max_upload_size_mb", 25) * 1024L * 1024L;
        if (modelFile.getSize() > maxBytes) {
            throw new IllegalArgumentException("Model artifact exceeds maximum upload size limit.");
        }

        Map<String, Object> metadata;
        try {
            String rawMeta = (metadataFile != null && !metadataFile.isEmpty())
                    ? new String(metadataFile.getBytes(), java.nio.charset.StandardCharsets.UTF_8)
                    : metadataJsonText;
            if (rawMeta == null || rawMeta.isBlank()) {
                throw new IllegalArgumentException("metadata.json (file or JSON text) is required for custom model uploads.");
            }
            metadata = jsonCodec.toMap(rawMeta);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid metadata.json: " + e.getMessage());
        }

        if (!(metadata.get("feature_names") instanceof List<?> fn) || fn.isEmpty()) {
            throw new IllegalArgumentException("metadata.json must contain a non-empty 'feature_names' array.");
        }
        String taskStr = String.valueOf(metadata.getOrDefault("task_type", "CLASSIFICATION")).toUpperCase();
        TaskType taskType;
        try {
            taskType = TaskType.valueOf(taskStr);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid task_type in metadata.json. Allowed: CLASSIFICATION, REGRESSION, TEXT_CLASSIFICATION");
        }

        Project project = projectId != null
                ? projectService.getOwnedProject(projectId, owner)
                : projectService.getOrCreateDefaultProject(owner);
        int version = nextVersionForProject(project.getId());

        byte[] modelBytes;
        try {
            modelBytes = modelFile.getBytes();
        } catch (Exception e) {
            throw new PipelineExecutionException("Failed to read model file: " + e.getMessage());
        }
        String sha256 = StorageSafetyUtil.sha256Hex(modelBytes);

        Path versionDir = prepareVersionedArtifactDir(owner.getId(), project.getId(), version);
        Path artifactPath = StorageSafetyUtil.safeResolve(versionDir, "model." + fmt);
        Path metadataPath = StorageSafetyUtil.safeResolve(versionDir, "metadata.json");

        try {
            Files.createDirectories(versionDir);
            Files.write(artifactPath, modelBytes);
            metadata.put("origin_type", "USER_UPLOADED");
            metadata.put("artifact_format", fmt);
            metadata.put("model_version", "v" + version);
            Files.writeString(metadataPath, jsonCodec.toJson(metadata));
        } catch (Exception e) {
            throw new PipelineExecutionException("Failed to save BYOM artifact: " + e.getMessage());
        }

        // Run isolated validation + smoke-test inference in ml-service subprocess
        Map<String, Object> validationReport;
        try {
            validationReport = mlServiceRestClient.post()
                    .uri("/validate-byom")
                    .body(Map.of(
                            "artifact_path", artifactPath.toAbsolutePath().toString(),
                            "metadata_path", metadataPath.toAbsolutePath().toString()
                    ))
                    .retrieve()
                    .body(Map.class);
        } catch (Exception e) {
            // Remove invalid artifact to keep storage clean
            try { Files.deleteIfExists(artifactPath); } catch (Exception ignored) {}
            throw new IllegalArgumentException("BYOM isolated validation failed: " + e.getMessage());
        }

        Map<String, Object> metrics = metadata.get("metrics") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        String primaryMetricName = metrics.containsKey("accuracy") ? "accuracy"
                : metrics.containsKey("r2") ? "r2"
                : metrics.containsKey("f1") ? "f1" : null;
        Double primaryMetricValue = primaryMetricName != null ? toDouble(metrics.get(primaryMetricName)) : null;

        Double avgLatency = validationReport != null ? toDouble(validationReport.get("avg_latency_ms")) : null;

        ModelArtifact saved = modelRepository.save(ModelArtifact.builder()
                .project(project)
                .owner(owner)
                .name(modelName != null && !modelName.isBlank() ? modelName.trim() : safeName)
                .version(version)
                .originType(ModelOriginType.USER_UPLOADED)
                .taskType(taskType)
                .algorithm(algorithm != null && !algorithm.isBlank() ? algorithm.trim() : fmt.toUpperCase() + " Custom Model")
                .artifactFormat(fmt)
                .artifactPath(artifactPath.toAbsolutePath().toString())
                .metadataPath(metadataPath.toAbsolutePath().toString())
                .artifactSha256(sha256)
                .artifactSizeBytes((long) modelBytes.length)
                .metricsJson(jsonCodec.toJson(metrics))
                .primaryMetricName(primaryMetricName)
                .primaryMetricValue(primaryMetricValue)
                .trainingStatsJson(jsonCodec.toJson(metadata.getOrDefault("training_stats", Map.of())))
                .featureSchemaJson(jsonCodec.toJson(Map.of(
                        "feature_names", metadata.get("feature_names"),
                        "feature_types", metadata.getOrDefault("feature_types", Map.of()),
                        "categorical_options", metadata.getOrDefault("categorical_options", Map.of()),
                        "target_classes", metadata.getOrDefault("target_classes", List.of())
                )))
                .avgLatencyMs(avgLatency)
                .status(ModelStatus.PENDING_REVIEW)
                .isActive(false)
                .validationReportJson(jsonCodec.toJson(validationReport))
                .securityWarningAccepted(securityWarningAccepted)
                .build());

        auditService.log(owner.getUsername(), "UPLOAD_BYOM_MODEL", String.valueOf(saved.getId()),
                "Uploaded " + fmt + " model v" + version + " (sha256=" + sha256.substring(0, 12) + ")");
        return saved;
    }

    @Transactional
    public ModelArtifact reviewModel(Long modelId, boolean approve, String comment, AppUser reviewer) {
        if (!accessGuard.isReviewerOrAdmin(reviewer)) {
            throw new org.springframework.security.access.AccessDeniedException("Only reviewers or admins can approve/reject models.");
        }
        ModelArtifact model = modelRepository.findById(modelId)
                .orElseThrow(() -> new ResourceNotFoundException("Model not found: " + modelId));
        model.setStatus(approve ? ModelStatus.APPROVED : ModelStatus.REJECTED);
        model.setReviewedBy(reviewer);
        model.setReviewComment(comment);
        model.setReviewedAt(LocalDateTime.now());
        ModelArtifact saved = modelRepository.save(model);
        auditService.log(reviewer.getUsername(), approve ? "APPROVE_MODEL" : "REJECT_MODEL",
                String.valueOf(modelId), "v" + model.getVersion() + " comment=" + (comment != null ? comment : ""));
        return saved;
    }

    @Transactional
    public ModelArtifact promoteModel(Long modelId, AppUser actor) {
        ModelArtifact model = getAuthorizedModel(modelId, actor, false);
        if (!accessGuard.isReviewerOrAdmin(actor) && !model.getOwner().getId().equals(actor.getId())) {
            throw new org.springframework.security.access.AccessDeniedException("Insufficient privileges to promote this model.");
        }
        if (model.getStatus() != ModelStatus.APPROVED && !accessGuard.isReviewerOrAdmin(actor)) {
            throw new IllegalArgumentException("Model must be approved by a reviewer before promotion to production.");
        }

        modelRepository.findByProjectIdAndIsActiveTrue(model.getProject().getId()).ifPresent(prev -> {
            prev.setIsActive(false);
            modelRepository.save(prev);
        });
        model.setIsActive(true);
        if (model.getStatus() == ModelStatus.PENDING_REVIEW) {
            model.setStatus(ModelStatus.APPROVED);
            model.setReviewedBy(actor);
            model.setReviewedAt(LocalDateTime.now());
        }
        ModelArtifact saved = modelRepository.save(model);
        auditService.log(actor.getUsername(), "PROMOTE_MODEL", String.valueOf(modelId),
                "Promoted " + model.getName() + " v" + model.getVersion() + " to active production for project #" + model.getProject().getId());
        return saved;
    }

    public Map<String, Object> getModelSchema(Long modelId, AppUser actor) {
        ModelArtifact model = getAuthorizedModel(modelId, actor, false);
        Map<String, Object> schema = new LinkedHashMap<>(jsonCodec.toMap(model.getFeatureSchemaJson()));
        schema.put("model_id", model.getId());
        schema.put("name", model.getName());
        schema.put("version", "v" + model.getVersion());
        schema.put("origin_type", model.getOriginType().name());
        schema.put("task_type", model.getTaskType().name());
        schema.put("algorithm", model.getAlgorithm());
        schema.put("artifact_format", model.getArtifactFormat());
        return schema;
    }

    public Map<String, Object> compareModels(Long leftId, Long rightId, AppUser actor) {
        ModelArtifact left = getAuthorizedModel(leftId, actor, false);
        ModelArtifact right = getAuthorizedModel(rightId, actor, false);
        return Map.of(
                "left", toComparisonCard(left),
                "right", toComparisonCard(right)
        );
    }

    private Map<String, Object> toComparisonCard(ModelArtifact m) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("id", m.getId());
        card.put("name", m.getName());
        card.put("version", "v" + m.getVersion());
        card.put("originType", m.getOriginType().name());
        card.put("taskType", m.getTaskType().name());
        card.put("algorithm", m.getAlgorithm());
        card.put("artifactFormat", m.getArtifactFormat());
        card.put("artifactSizeBytes", m.getArtifactSizeBytes());
        card.put("datasetId", m.getDatasetId());
        card.put("status", m.getStatus().name());
        card.put("isActive", m.getIsActive());
        card.put("avgLatencyMs", m.getAvgLatencyMs());
        card.put("metrics", jsonCodec.toMap(m.getMetricsJson()));
        card.put("trivySummary", jsonCodec.toMap(m.getTrivySummaryJson()));
        card.put("driftAlertsCount", driftAlertRepository.countByModelId(m.getId()));
        card.put("createdAt", m.getCreatedAt());
        return card;
    }

    public Page<DriftAlert> listDriftAlerts(Long modelId, AppUser actor, Pageable pageable) {
        getAuthorizedModel(modelId, actor, false);
        return driftAlertRepository.findByModelIdOrderByCreatedAtDesc(modelId, pageable);
    }

    private Double toDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        try {
            return o != null ? Double.parseDouble(String.valueOf(o)) : null;
        } catch (Exception e) {
            return null;
        }
    }
}
