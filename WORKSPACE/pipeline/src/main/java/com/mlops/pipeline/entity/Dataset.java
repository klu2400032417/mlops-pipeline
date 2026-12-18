package com.mlops.pipeline.entity;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "datasets", indexes = {
        @Index(name = "idx_dataset_owner_project_hash", columnList = "owner_id, project_id, file_hash", unique = true),
        @Index(name = "idx_dataset_owner", columnList = "owner_id"),
        @Index(name = "idx_dataset_project", columnList = "project_id"),
        @Index(name = "idx_dataset_parent", columnList = "parent_dataset_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Dataset {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(name = "file_hash", nullable = false, length = 64)
    private String fileHash;

    @Column(name = "file_path", nullable = false, length = 500)
    private String filePath;

    @Column(name = "row_count", nullable = false)
    private Integer rowCount;

    @Column(name = "schema_version", nullable = false, length = 20)
    private String schemaVersion;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "uploaded_by", nullable = false)
    @JsonIgnoreProperties({"password", "hibernateLazyInitializer", "handler"})
    private AppUser uploadedBy;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "owner_id")
    @JsonIgnoreProperties({"password", "hibernateLazyInitializer", "handler"})
    private AppUser owner;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "project_id")
    @JsonIgnoreProperties({"owner", "hibernateLazyInitializer", "handler"})
    private Project project;

    @Column(name = "parent_dataset_id")
    private Long parentDatasetId;

    @Column(name = "dataset_format", nullable = false, length = 20)
    @Builder.Default
    private String datasetFormat = "csv";

    @Column(name = "mime_type", length = 120)
    private String mimeType;

    @Column(name = "file_size_bytes")
    private Long fileSizeBytes;

    @Column(length = 255)
    private String source;

    @Column(length = 120)
    private String license;

    @Column(name = "collection_date")
    private LocalDate collectionDate;

    @Column(name = "schema_json", columnDefinition = "TEXT")
    private String schemaJson;

    @Column(length = 255)
    private String units;

    @Column(name = "missing_value_rule", nullable = false, length = 20)
    @Builder.Default
    private String missingValueRule = "drop";

    @Column(name = "retention_period", length = 60)
    @Builder.Default
    private String retentionPeriod = "365d";

    @Column(name = "duplicate_count", nullable = false)
    @Builder.Default
    private Integer duplicateCount = 0;

    @Column(name = "pii_warning_json", columnDefinition = "TEXT")
    private String piiWarningJson;

    @Column(name = "pii_confirmed", nullable = false)
    @Builder.Default
    private Boolean piiConfirmed = false;

    @Column(name = "target_column", length = 150)
    private String targetColumn;

    @Column(name = "feature_columns_json", columnDefinition = "TEXT")
    private String featureColumnsJson;

    @Column(name = "dropped_columns_json", columnDefinition = "TEXT")
    private String droppedColumnsJson;

    @Column(name = "task_type", length = 30)
    private String taskType;

    @Column(nullable = false)
    @Builder.Default
    private Integer version = 1;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
