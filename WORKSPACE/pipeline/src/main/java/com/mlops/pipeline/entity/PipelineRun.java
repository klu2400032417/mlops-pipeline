package com.mlops.pipeline.entity;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "pipeline_runs", indexes = {
        @Index(name = "idx_pipeline_status", columnList = "status"),
        @Index(name = "idx_pipeline_active", columnList = "is_active"),
        @Index(name = "idx_pipeline_project", columnList = "project_id"),
        @Index(name = "idx_pipeline_triggered_by", columnList = "triggered_by")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PipelineRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "dataset_id", nullable = false)
    @JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
    private Dataset dataset;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "project_id")
    @JsonIgnoreProperties({"owner", "hibernateLazyInitializer", "handler"})
    private Project project;

    @Column(name = "model_id")
    private Long modelId;

    @Column(name = "baseline_model_id")
    private Long baselineModelId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PipelineStatus status;

    @Column(name = "min_accuracy_threshold", nullable = false)
    private Double minAccuracyThreshold;

    @Column(name = "achieved_accuracy")
    private Double achievedAccuracy;

    @Column(name = "baseline_accuracy")
    private Double baselineAccuracy;

    @Column(length = 120)
    private String algorithm;

    @Column(name = "task_type", length = 30)
    private String taskType;

    @Column(name = "target_column", length = 150)
    private String targetColumn;

    @Column(name = "feature_columns_json", columnDefinition = "TEXT")
    private String featureColumnsJson;

    @Column(name = "dropped_columns_json", columnDefinition = "TEXT")
    private String droppedColumnsJson;

    @Column(name = "missing_value_rule", length = 20)
    @Builder.Default
    private String missingValueRule = "drop";

    @Column(name = "metrics_json", columnDefinition = "TEXT")
    private String metricsJson;

    @Column(name = "trivy_summary_json", columnDefinition = "TEXT")
    private String trivySummaryJson;

    @Column(name = "dispatch_mode", length = 30)
    @Builder.Default
    private String dispatchMode = "GITHUB_ACTIONS";

    @Column(name = "docker_image_tag", length = 200)
    private String dockerImageTag;

    @Column(name = "git_commit_sha", length = 40)
    private String gitCommitSha;

    @Column(name = "is_active", nullable = false)
    @Builder.Default
    private Boolean isActive = false;

    @Column(name = "failure_reason", columnDefinition = "TEXT")
    private String failureReason;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "triggered_by", nullable = false)
    @JsonIgnoreProperties({"password", "hibernateLazyInitializer", "handler"})
    private AppUser triggeredBy;

    @CreationTimestamp
    @Column(name = "started_at", updatable = false)
    private LocalDateTime startedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;
}
