package com.mlops.pipeline.entity;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "models", uniqueConstraints = {
        @UniqueConstraint(name = "uq_model_project_version", columnNames = {"project_id", "version"})
}, indexes = {
        @Index(name = "idx_models_owner", columnList = "owner_id"),
        @Index(name = "idx_models_project", columnList = "project_id"),
        @Index(name = "idx_models_status", columnList = "status"),
        @Index(name = "idx_models_active", columnList = "is_active")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ModelArtifact {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "project_id", nullable = false)
    @JsonIgnoreProperties({"owner", "hibernateLazyInitializer", "handler"})
    private Project project;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "owner_id", nullable = false)
    @JsonIgnoreProperties({"password", "hibernateLazyInitializer", "handler"})
    private AppUser owner;

    @Column(name = "dataset_id")
    private Long datasetId;

    @Column(name = "pipeline_run_id")
    private Long pipelineRunId;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(nullable = false)
    private Integer version;

    @Enumerated(EnumType.STRING)
    @Column(name = "origin_type", nullable = false, length = 30)
    private ModelOriginType originType;

    @Enumerated(EnumType.STRING)
    @Column(name = "task_type", nullable = false, length = 30)
    private TaskType taskType;

    @Column(nullable = false, length = 120)
    private String algorithm;

    @Column(name = "artifact_format", nullable = false, length = 20)
    private String artifactFormat;

    @Column(name = "artifact_path", nullable = false, length = 500)
    private String artifactPath;

    @Column(name = "metadata_path", length = 500)
    private String metadataPath;

    @Column(name = "artifact_sha256", nullable = false, length = 64)
    private String artifactSha256;

    @Column(name = "artifact_size_bytes", nullable = false)
    @Builder.Default
    private Long artifactSizeBytes = 0L;

    @Column(name = "metrics_json", columnDefinition = "TEXT")
    private String metricsJson;

    @Column(name = "primary_metric_name", length = 40)
    private String primaryMetricName;

    @Column(name = "primary_metric_value")
    private Double primaryMetricValue;

    @Column(name = "training_stats_json", columnDefinition = "TEXT")
    private String trainingStatsJson;

    @Column(name = "feature_schema_json", columnDefinition = "TEXT")
    private String featureSchemaJson;

    @Column(name = "trivy_summary_json", columnDefinition = "TEXT")
    private String trivySummaryJson;

    @Column(name = "avg_latency_ms")
    private Double avgLatencyMs;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    @Builder.Default
    private ModelStatus status = ModelStatus.PENDING_REVIEW;

    @Column(name = "is_active", nullable = false)
    @Builder.Default
    private Boolean isActive = false;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "reviewed_by")
    @JsonIgnoreProperties({"password", "hibernateLazyInitializer", "handler"})
    private AppUser reviewedBy;

    @Column(name = "review_comment", columnDefinition = "TEXT")
    private String reviewComment;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    @Column(name = "validation_report_json", columnDefinition = "TEXT")
    private String validationReportJson;

    @Column(name = "security_warning_accepted", nullable = false)
    @Builder.Default
    private Boolean securityWarningAccepted = false;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
