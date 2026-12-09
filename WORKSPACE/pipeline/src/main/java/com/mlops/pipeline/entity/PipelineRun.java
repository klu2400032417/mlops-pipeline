package com.mlops.pipeline.entity;


import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "pipeline_runs", indexes = {
        @Index(name = "idx_pipeline_status", columnList = "status"),
        @Index(name = "idx_pipeline_active", columnList = "is_active")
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
    private Dataset dataset;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PipelineStatus status;

    @Column(name = "min_accuracy_threshold", nullable = false)
    private Double minAccuracyThreshold;

    @Column(name = "achieved_accuracy")
    private Double achievedAccuracy;

    @Column(name = "baseline_accuracy")
    private Double baselineAccuracy;

    @Column(name = "docker_image_tag", length = 100)
    private String dockerImageTag;

    @Column(name = "git_commit_sha", length = 40)
    private String gitCommitSha;

    @Column(name = "is_active", nullable = false)
    @Builder.Default
    private Boolean isActive = false;

    @Column(length = 500)
    private String failureReason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "triggered_by", nullable = false)
    private AppUser triggeredBy;

    @CreationTimestamp
    @Column(name = "started_at", updatable = false)
    private LocalDateTime startedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;
}