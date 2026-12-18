package com.mlops.pipeline.service;

import com.mlops.pipeline.dto.PipelineCallbackRequest;
import com.mlops.pipeline.dto.TriggerPipelineRequest;
import com.mlops.pipeline.entity.*;
import com.mlops.pipeline.exception.PipelineExecutionException;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.ModelArtifactRepository;
import com.mlops.pipeline.repository.PipelineRunRepository;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.util.JsonCodec;
import com.mlops.pipeline.util.StorageSafetyUtil;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class PipelineService {

    private final PipelineRunRepository pipelineRunRepository;
    private final DatasetService datasetService;
    private final ModelRegistryService modelRegistryService;
    private final ModelArtifactRepository modelRepository;
    private final AccessGuard accessGuard;
    private final AuditService auditService;
    private final JsonCodec jsonCodec;
    private final RestClient githubRestClient;
    private final RestClient mlServiceRestClient;

    @Value("${github.api.token:}")
    private String githubToken;

    @Value("${github.repo.owner}")
    private String repoOwner;

    @Value("${github.repo.name}")
    private String repoName;

    @Value("${github.workflow.file:mlops.yml}")
    private String workflowFile;

    @Value("${github.workflow.ref:main}")
    private String workflowRef;

    @Value("${github.webhook.secret}")
    private String webhookSecret;

    public PipelineService(
            PipelineRunRepository pipelineRunRepository,
            DatasetService datasetService,
            ModelRegistryService modelRegistryService,
            ModelArtifactRepository modelRepository,
            AccessGuard accessGuard,
            AuditService auditService,
            JsonCodec jsonCodec,
            @Qualifier("githubRestClient") RestClient githubRestClient,
            @Qualifier("mlServiceRestClient") RestClient mlServiceRestClient) {
        this.pipelineRunRepository = pipelineRunRepository;
        this.datasetService = datasetService;
        this.modelRegistryService = modelRegistryService;
        this.modelRepository = modelRepository;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
        this.jsonCodec = jsonCodec;
        this.githubRestClient = githubRestClient;
        this.mlServiceRestClient = mlServiceRestClient;
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public PipelineRun triggerPipeline(TriggerPipelineRequest request, String username) {
        AppUser user = accessGuard.requireUserByUsername(username);
        Dataset dataset = datasetService.getAuthorizedDataset(request.datasetId(), user, true);

        Project project = dataset.getProject();
        Long projectId = project.getId();

        Optional<ModelArtifact> activeModel = modelRepository.findByProjectIdAndIsActiveTrue(projectId);
        Double currentBaseline = activeModel
                .map(ModelArtifact::getPrimaryMetricValue)
                .orElseGet(() -> pipelineRunRepository.findByProjectIdAndIsActiveTrue(projectId)
                        .map(PipelineRun::getAchievedAccuracy)
                        .orElse(0.0));

        String targetCol = (request.targetColumn() != null && !request.targetColumn().isBlank())
                ? request.targetColumn().trim()
                : dataset.getTargetColumn();

        List<String> featureCols = request.featureColumns() != null ? request.featureColumns()
                : jsonCodec.fromJson(dataset.getFeatureColumnsJson(), List.class);
        List<String> droppedCols = request.droppedColumns() != null ? request.droppedColumns()
                : jsonCodec.fromJson(dataset.getDroppedColumnsJson(), List.class);

        String missingRule = (request.missingValueRule() != null && !request.missingValueRule().isBlank())
                ? request.missingValueRule()
                : dataset.getMissingValueRule();

        String taskType = (request.taskType() != null && !request.taskType().isBlank())
                ? request.taskType().toUpperCase()
                : (dataset.getTaskType() != null ? dataset.getTaskType() : "CLASSIFICATION");

        String algo = (request.algorithm() != null && !request.algorithm().isBlank())
                ? request.algorithm()
                : defaultAlgorithmForTask(taskType);

        String requestedMode = request.dispatchMode() != null ? request.dispatchMode().trim().toUpperCase() : "";
        boolean useLocal = "LOCAL_ML_SERVICE".equals(requestedMode)
                || (requestedMode.isBlank() && (githubToken == null || githubToken.isBlank()));

        PipelineRun run = PipelineRun.builder()
                .dataset(dataset)
                .project(project)
                .baselineModelId(activeModel.map(ModelArtifact::getId).orElse(null))
                .status(PipelineStatus.QUEUED)
                .minAccuracyThreshold(request.minAccuracyThreshold())
                .baselineAccuracy(currentBaseline != null ? currentBaseline : 0.0)
                .algorithm(algo)
                .taskType(taskType)
                .targetColumn(targetCol)
                .featureColumnsJson(jsonCodec.toJson(featureCols))
                .droppedColumnsJson(jsonCodec.toJson(droppedCols))
                .missingValueRule(missingRule)
                .dispatchMode(useLocal ? "LOCAL_ML_SERVICE" : "GITHUB_ACTIONS")
                .triggeredBy(user)
                .build();

        PipelineRun savedRun = pipelineRunRepository.save(run);

        if (useLocal) {
            return runLocalTraining(savedRun, dataset, user, project, targetCol, featureCols, droppedCols,
                    taskType, algo, missingRule, request.removeDuplicates() == null || request.removeDuplicates(),
                    request.minAccuracyThreshold(), currentBaseline != null ? currentBaseline : 0.0);
        }

        // Preserve GitHub Actions workflow_dispatch flow
        try {
            Map<String, String> inputs = new LinkedHashMap<>();
            inputs.put("run_id", String.valueOf(savedRun.getId()));
            inputs.put("dataset_path", dataset.getFilePath());
            inputs.put("min_accuracy", String.valueOf(request.minAccuracyThreshold()));
            inputs.put("baseline_accuracy", String.valueOf(currentBaseline != null ? currentBaseline : 0.0));
            if (targetCol != null) inputs.put("target_column", targetCol);
            if (algo != null) inputs.put("algorithm", algo);

            Map<String, Object> payload = Map.of(
                    "ref", workflowRef,
                    "inputs", inputs
            );

            githubRestClient.post()
                    .uri("/repos/{owner}/{repo}/actions/workflows/{workflow}/dispatches",
                            repoOwner, repoName, workflowFile)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();

            savedRun.setStatus(PipelineStatus.RUNNING);
            pipelineRunRepository.save(savedRun);
            auditService.log(username, "TRIGGER_PIPELINE", String.valueOf(savedRun.getId()),
                    "Dispatched GitHub Actions CI/CD for dataset #" + dataset.getId() + " (" + algo + ")");
            return savedRun;
        } catch (Exception e) {
            savedRun.setStatus(PipelineStatus.FAILED);
            savedRun.setFailureReason("GitHub API dispatch failed: " + e.getMessage());
            savedRun.setCompletedAt(LocalDateTime.now());
            pipelineRunRepository.save(savedRun);
            throw new PipelineExecutionException("Failed to trigger GitHub Actions workflow: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private PipelineRun runLocalTraining(
            PipelineRun savedRun,
            Dataset dataset,
            AppUser user,
            Project project,
            String targetCol,
            List<String> featureCols,
            List<String> droppedCols,
            String taskType,
            String algo,
            String missingRule,
            boolean removeDuplicates,
            double minThreshold,
            double baseline) {

        int version = modelRegistryService.nextVersionForProject(project.getId());
        Path outputDir = modelRegistryService.prepareVersionedArtifactDir(user.getId(), project.getId(), version);

        savedRun.setStatus(PipelineStatus.RUNNING);
        pipelineRunRepository.save(savedRun);

        try {
            Map<String, Object> trainReq = new LinkedHashMap<>();
            trainReq.put("dataset_path", dataset.getFilePath());
            trainReq.put("dataset_format", dataset.getDatasetFormat());
            trainReq.put("output_dir", outputDir.toAbsolutePath().toString());
            trainReq.put("target_column", targetCol);
            trainReq.put("feature_columns", featureCols);
            trainReq.put("dropped_columns", droppedCols);
            trainReq.put("task_type", taskType);
            trainReq.put("algorithm", algo);
            trainReq.put("missing_value_rule", missingRule);
            trainReq.put("remove_duplicates", removeDuplicates);
            trainReq.put("min_accuracy", minThreshold);
            trainReq.put("baseline_accuracy", baseline);
            trainReq.put("model_version", "v" + version);

            Map<String, Object> result = mlServiceRestClient.post()
                    .uri("/train")
                    .body(trainReq)
                    .retrieve()
                    .body(Map.class);

            boolean passed = result != null && Boolean.TRUE.equals(result.get("passed"));
            Map<String, Object> metadata = result != null && result.get("metadata") instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : Map.of();
            Map<String, Object> metrics = metadata.get("metrics") instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : Map.of();

            Double primaryVal = toDouble(metrics.get("primary_metric_value"));
            String primaryName = metrics.get("primary_metric_name") != null
                    ? String.valueOf(metrics.get("primary_metric_name")) : "accuracy";
            Double avgLatency = toDouble(metrics.get("avg_latency_ms"));

            savedRun.setAchievedAccuracy(primaryVal);
            savedRun.setMetricsJson(jsonCodec.toJson(metrics));
            savedRun.setCompletedAt(LocalDateTime.now());

            if (!passed) {
                savedRun.setStatus(PipelineStatus.FAILED);
                savedRun.setFailureReason("Quality gate failed: " + primaryName + "=" + primaryVal
                        + " did not beat threshold=" + minThreshold + " or baseline=" + baseline);
                pipelineRunRepository.save(savedRun);
                auditService.log(user.getUsername(), "PIPELINE_FAILED", String.valueOf(savedRun.getId()),
                        savedRun.getFailureReason());
                return savedRun;
            }

            String artifactPath = String.valueOf(result.get("artifact_path"));
            String metadataPath = String.valueOf(result.get("metadata_path"));
            byte[] artifactBytes = Files.readAllBytes(Path.of(artifactPath));
            String sha256 = StorageSafetyUtil.sha256Hex(artifactBytes);

            TaskType resolvedTaskType;
            try {
                resolvedTaskType = TaskType.valueOf(String.valueOf(metadata.getOrDefault("task_type", taskType)).toUpperCase());
            } catch (Exception e) {
                resolvedTaskType = TaskType.CLASSIFICATION;
            }

            ModelArtifact model = modelRepository.save(ModelArtifact.builder()
                    .project(project)
                    .owner(user)
                    .datasetId(dataset.getId())
                    .pipelineRunId(savedRun.getId())
                    .name(dataset.getName() + " — " + algo)
                    .version(version)
                    .originType(ModelOriginType.PLATFORM_TRAINED)
                    .taskType(resolvedTaskType)
                    .algorithm(String.valueOf(metadata.getOrDefault("algorithm", algo)))
                    .artifactFormat("joblib")
                    .artifactPath(artifactPath)
                    .metadataPath(metadataPath)
                    .artifactSha256(sha256)
                    .artifactSizeBytes((long) artifactBytes.length)
                    .metricsJson(jsonCodec.toJson(metrics))
                    .primaryMetricName(primaryName)
                    .primaryMetricValue(primaryVal)
                    .trainingStatsJson(jsonCodec.toJson(metadata.getOrDefault("training_stats", Map.of())))
                    .featureSchemaJson(jsonCodec.toJson(Map.of(
                            "feature_names", metadata.getOrDefault("feature_names", List.of()),
                            "feature_types", metadata.getOrDefault("feature_types", Map.of()),
                            "categorical_options", metadata.getOrDefault("categorical_options", Map.of()),
                            "target_classes", metadata.getOrDefault("target_classes", List.of())
                    )))
                    .avgLatencyMs(avgLatency)
                    .status(ModelStatus.PENDING_REVIEW)
                    .isActive(false)
                    .build());

            savedRun.setModelId(model.getId());
            savedRun.setStatus(PipelineStatus.PASSED);
            savedRun.setDockerImageTag("local-model:" + project.getId() + "-v" + version);
            pipelineRunRepository.save(savedRun);

            auditService.log(user.getUsername(), "PIPELINE_PASSED", String.valueOf(savedRun.getId()),
                    "Trained model #" + model.getId() + " v" + version + " (" + primaryName + "=" + primaryVal + ")");
            return savedRun;
        } catch (Exception e) {
            savedRun.setStatus(PipelineStatus.FAILED);
            savedRun.setFailureReason("Local training execution failed: " + e.getMessage());
            savedRun.setCompletedAt(LocalDateTime.now());
            pipelineRunRepository.save(savedRun);
            auditService.log(user.getUsername(), "PIPELINE_FAILED", String.valueOf(savedRun.getId()),
                    savedRun.getFailureReason());
            return savedRun;
        }
    }

    @Transactional
    public PipelineRun handleWebhookCallback(String providedSecret, PipelineCallbackRequest callback) {
        if (!StorageSafetyUtil.constantTimeEquals(webhookSecret, providedSecret)) {
            throw new AccessDeniedException("Invalid webhook secret");
        }

        PipelineRun run = pipelineRunRepository.findById(callback.runId())
                .orElseThrow(() -> new ResourceNotFoundException("PipelineRun not found: " + callback.runId()));

        run.setStatus(callback.status());
        run.setAchievedAccuracy(callback.achievedAccuracy());
        run.setDockerImageTag(callback.dockerImageTag());
        run.setGitCommitSha(callback.gitCommitSha());
        run.setFailureReason(callback.failureReason());
        if (callback.metrics() != null) {
            run.setMetricsJson(jsonCodec.toJson(callback.metrics()));
        }
        if (callback.trivySummary() != null) {
            run.setTrivySummaryJson(jsonCodec.toJson(callback.trivySummary()));
        }
        run.setCompletedAt(LocalDateTime.now());

        if (callback.status() == PipelineStatus.PASSED) {
            if (run.getProject() != null) {
                pipelineRunRepository.findByProjectIdAndIsActiveTrue(run.getProject().getId()).ifPresent(prev -> {
                    prev.setIsActive(false);
                    pipelineRunRepository.save(prev);
                });
            } else {
                pipelineRunRepository.findByIsActiveTrue().ifPresent(prev -> {
                    prev.setIsActive(false);
                    pipelineRunRepository.save(prev);
                });
            }
            run.setIsActive(true);
            if (run.getModelId() != null) {
                modelRepository.findById(run.getModelId()).ifPresent(m -> {
                    if (callback.trivySummary() != null) {
                        m.setTrivySummaryJson(jsonCodec.toJson(callback.trivySummary()));
                    }
                    modelRepository.save(m);
                });
            }
        }

        PipelineRun updated = pipelineRunRepository.save(run);
        auditService.log("GITHUB_ACTIONS", "PIPELINE_" + callback.status(), String.valueOf(run.getId()),
                "Metric: " + callback.achievedAccuracy() + ", Tag: " + callback.dockerImageTag()
                        + (callback.trivySummary() != null ? ", Trivy: " + jsonCodec.toJson(callback.trivySummary()) : ""));
        return updated;
    }

    @Transactional
    public PipelineRun rollbackToRun(Long targetRunId, String adminUsername) {
        PipelineRun targetRun = pipelineRunRepository.findById(targetRunId)
                .orElseThrow(() -> new ResourceNotFoundException("PipelineRun not found: " + targetRunId));

        if (targetRun.getStatus() != PipelineStatus.PASSED && targetRun.getStatus() != PipelineStatus.ROLLED_BACK) {
            throw new IllegalArgumentException("Can only roll back to a previously PASSED pipeline build");
        }

        if (targetRun.getProject() != null) {
            pipelineRunRepository.findByProjectIdAndIsActiveTrue(targetRun.getProject().getId()).ifPresent(current -> {
                current.setIsActive(false);
                current.setStatus(PipelineStatus.ROLLED_BACK);
                pipelineRunRepository.save(current);
            });
        } else {
            pipelineRunRepository.findByIsActiveTrue().ifPresent(current -> {
                current.setIsActive(false);
                current.setStatus(PipelineStatus.ROLLED_BACK);
                pipelineRunRepository.save(current);
            });
        }

        targetRun.setIsActive(true);
        targetRun.setStatus(PipelineStatus.PASSED);
        PipelineRun restored = pipelineRunRepository.save(targetRun);

        if (restored.getModelId() != null) {
            modelRepository.findById(restored.getModelId()).ifPresent(m -> {
                modelRepository.findByProjectIdAndIsActiveTrue(m.getProject().getId()).ifPresent(prev -> {
                    prev.setIsActive(false);
                    modelRepository.save(prev);
                });
                m.setIsActive(true);
                modelRepository.save(m);
            });
        }

        auditService.log(adminUsername, "ROLLBACK_MODEL", String.valueOf(restored.getId()),
                "Rolled back active deployment to tag: " + restored.getDockerImageTag());
        return restored;
    }

    public Page<PipelineRun> listRuns(AppUser user, Long projectId, Pageable pageable) {
        if (accessGuard.isReviewerOrAdmin(user)) {
            return pipelineRunRepository.findAllByOrderByStartedAtDesc(pageable);
        }
        if (projectId != null) {
            return pipelineRunRepository.findByProjectIdAndTriggeredByIdOrderByStartedAtDesc(projectId, user.getId(), pageable);
        }
        return pipelineRunRepository.findByTriggeredByIdOrderByStartedAtDesc(user.getId(), pageable);
    }

    private String defaultAlgorithmForTask(String taskType) {
        return switch (taskType) {
            case "REGRESSION" -> "RandomForestRegressor";
            case "TEXT_CLASSIFICATION" -> "TfidfLogisticRegression";
            default -> "RandomForestClassifier";
        };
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
