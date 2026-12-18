package com.mlops.pipeline.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "drift_alerts", indexes = {
        @Index(name = "idx_drift_alerts_model", columnList = "model_id"),
        @Index(name = "idx_drift_alerts_severity", columnList = "severity")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DriftAlert {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "model_id", nullable = false)
    private Long modelId;

    @Column(name = "prediction_id")
    private Long predictionId;

    @Column(name = "feature_name", nullable = false, length = 150)
    private String featureName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DriftSeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(name = "drift_type", nullable = false, length = 30)
    private DriftType driftType;

    @Column(name = "observed_value", columnDefinition = "TEXT")
    private String observedValue;

    @Column(name = "expected_range", columnDefinition = "TEXT")
    private String expectedRange;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String message;

    @Column(nullable = false)
    @Builder.Default
    private Boolean acknowledged = false;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
