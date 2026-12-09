package com.mlops.pipeline.service;

import com.mlops.pipeline.dto.PipelineCallbackRequest;
import com.mlops.pipeline.dto.TriggerPipelineRequest;
import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.Dataset;
import com.mlops.pipeline.entity.PipelineRun;
import com.mlops.pipeline.entity.PipelineStatus;
import com.mlops.pipeline.exception.PipelineExecutionException;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.AppUserRepository;
import com.mlops.pipeline.repository.DatasetRepository;
import com.mlops.pipeline.repository.PipelineRunRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Service
public class PipelineService {

    private final PipelineRunRepository pipelineRunRepository;
    private final DatasetRepository datasetRepository;
    private final AppUserRepository userRepository;
    private final AuditService auditService;
    private final RestClient githubRestClient;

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
            DatasetRepository datasetRepository,
            AppUserRepository userRepository,
            AuditService auditService,
            @Qualifier("githubRestClient") RestClient githubRestClient) {
        this.pipelineRunRepository = pipelineRunRepository;
        this.datasetRepository = datasetRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.githubRestClient = githubRestClient;
    }

    @Transactional
    public PipelineRun triggerPipeline(TriggerPipelineRequest request, String username) {
        Dataset dataset = datasetRepository.findById(request.datasetId())
                .orElseThrow(() -> new ResourceNotFoundException("Dataset not found: " + request.datasetId()));

        AppUser user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + username));

        Double currentBaseline = pipelineRunRepository.findByIsActiveTrue()
                .map(PipelineRun::getAchievedAccuracy)
                .orElse(0.0);

        PipelineRun run = PipelineRun.builder()
                .dataset(dataset)
                .status(PipelineStatus.QUEUED)
                .minAccuracyThreshold(request.minAccuracyThreshold())
                .baselineAccuracy(currentBaseline)
                .triggeredBy(user)
                .build();

        PipelineRun savedRun = pipelineRunRepository.save(run);

        // Trigger GitHub Actions workflow_dispatch
        try {
            Map<String, Object> payload = Map.of(
                    "ref", workflowRef,
                    "inputs", Map.of(
                            "run_id", String.valueOf(savedRun.getId()),
                            "dataset_path", dataset.getFilePath(),
                            "min_accuracy", String.valueOf(request.minAccuracyThreshold()),
                            "baseline_accuracy", String.valueOf(currentBaseline)
                    )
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
                    "Triggered CI/CD workflow for dataset: " + dataset.getName());
            return savedRun;

        } catch (Exception e) {
            savedRun.setStatus(PipelineStatus.FAILED);
            savedRun.setFailureReason("GitHub API dispatch failed: " + e.getMessage());
            savedRun.setCompletedAt(LocalDateTime.now());
            pipelineRunRepository.save(savedRun);
            throw new PipelineExecutionException("Failed to trigger GitHub Actions workflow: " + e.getMessage());
        }
    }

    @Transactional
    public PipelineRun handleWebhookCallback(String providedSecret, PipelineCallbackRequest callback) {
        if (webhookSecret == null || !webhookSecret.equals(providedSecret)) {
            throw new AccessDeniedException("Invalid webhook secret");
        }

        PipelineRun run = pipelineRunRepository.findById(callback.runId())
                .orElseThrow(() -> new ResourceNotFoundException("PipelineRun not found: " + callback.runId()));

        run.setStatus(callback.status());
        run.setAchievedAccuracy(callback.achievedAccuracy());
        run.setDockerImageTag(callback.dockerImageTag());
        run.setGitCommitSha(callback.gitCommitSha());
        run.setFailureReason(callback.failureReason());
        run.setCompletedAt(LocalDateTime.now());

        if (callback.status() == PipelineStatus.PASSED) {
            pipelineRunRepository.findByIsActiveTrue().ifPresent(previousActive -> {
                previousActive.setIsActive(false);
                pipelineRunRepository.save(previousActive);
            });
            run.setIsActive(true);
        }

        PipelineRun updated = pipelineRunRepository.save(run);
        auditService.log("GITHUB_ACTIONS", "PIPELINE_" + callback.status(), String.valueOf(run.getId()),
                "Accuracy: " + callback.achievedAccuracy() + ", Tag: " + callback.dockerImageTag());
        return updated;
    }

    @Transactional
    public PipelineRun rollbackToRun(Long targetRunId, String adminUsername) {
        PipelineRun targetRun = pipelineRunRepository.findById(targetRunId)
                .orElseThrow(() -> new ResourceNotFoundException("PipelineRun not found: " + targetRunId));

        if (targetRun.getStatus() != PipelineStatus.PASSED && targetRun.getStatus() != PipelineStatus.ROLLED_BACK) {
            throw new IllegalArgumentException("Can only roll back to a previously PASSED pipeline build");
        }

        pipelineRunRepository.findByIsActiveTrue().ifPresent(current -> {
            current.setIsActive(false);
            current.setStatus(PipelineStatus.ROLLED_BACK);
            pipelineRunRepository.save(current);
        });

        targetRun.setIsActive(true);
        targetRun.setStatus(PipelineStatus.PASSED);
        PipelineRun restored = pipelineRunRepository.save(targetRun);

        auditService.log(adminUsername, "ROLLBACK_MODEL", String.valueOf(restored.getId()),
                "Rolled back active deployment to Docker tag: " + restored.getDockerImageTag());
        return restored;
    }

    public List<PipelineRun> getAllRuns() {
        return pipelineRunRepository.findAllByOrderByStartedAtDesc();
    }
}