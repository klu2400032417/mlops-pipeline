package com.mlops.pipeline.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "predictions", indexes = {
        @Index(name = "idx_predictions_model", columnList = "model_id"),
        @Index(name = "idx_predictions_user", columnList = "user_id"),
        @Index(name = "idx_predictions_created", columnList = "created_at")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PredictionRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "model_id")
    private Long modelId;

    @Column(name = "project_id")
    private Long projectId;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "api_key_id")
    private Long apiKeyId;

    @Column(name = "model_version", length = 120)
    private String modelVersion;

    @Column(name = "input_features_json", nullable = false, columnDefinition = "TEXT")
    private String inputFeaturesJson;

    @Column(name = "prediction_json", nullable = false, columnDefinition = "TEXT")
    private String predictionJson;

    private Double confidence;

    private Double uncertainty;

    @Column(name = "latency_ms", nullable = false)
    private Long latencyMs;

    @Column(name = "explanation_json", columnDefinition = "TEXT")
    private String explanationJson;

    @Column(name = "has_drift", nullable = false)
    @Builder.Default
    private Boolean hasDrift = false;

    @Column(name = "drift_summary_json", columnDefinition = "TEXT")
    private String driftSummaryJson;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
