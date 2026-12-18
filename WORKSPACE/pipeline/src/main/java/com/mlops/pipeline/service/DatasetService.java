package com.mlops.pipeline.service;

import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.Dataset;
import com.mlops.pipeline.entity.Project;
import com.mlops.pipeline.exception.DuplicateResourceException;
import com.mlops.pipeline.exception.PipelineExecutionException;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.DatasetRepository;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.util.JsonCodec;
import com.mlops.pipeline.util.StorageSafetyUtil;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.*;

@Service
public class DatasetService {

    private final DatasetRepository datasetRepository;
    private final ProjectService projectService;
    private final PlatformConfigService configService;
    private final AuditService auditService;
    private final AccessGuard accessGuard;
    private final JsonCodec jsonCodec;
    private final RestClient mlServiceRestClient;

    @Value("${storage.datasets-dir:./data/datasets}")
    private String datasetsDir;

    public DatasetService(
            DatasetRepository datasetRepository,
            ProjectService projectService,
            PlatformConfigService configService,
            AuditService auditService,
            AccessGuard accessGuard,
            JsonCodec jsonCodec,
            @Qualifier("mlServiceRestClient") RestClient mlServiceRestClient) {
        this.datasetRepository = datasetRepository;
        this.projectService = projectService;
        this.configService = configService;
        this.auditService = auditService;
        this.accessGuard = accessGuard;
        this.jsonCodec = jsonCodec;
        this.mlServiceRestClient = mlServiceRestClient;
    }

    @Transactional
    public Dataset uploadDataset(
            MultipartFile file,
            Long projectId,
            String schemaVersion,
            String source,
            String license,
            LocalDate collectionDate,
            String units,
            String missingValueRule,
            String retentionPeriod,
            Boolean piiConfirmed,
            String username) {

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded dataset file cannot be empty.");
        }

        String sanitizedName = StorageSafetyUtil.sanitizeFilename(file.getOriginalFilename());
        String ext = StorageSafetyUtil.getExtensionLower(sanitizedName);
        if (StorageSafetyUtil.isBlockedMediaOrExecutable(sanitizedName)) {
            throw new IllegalArgumentException(
                    "Unsupported file type '" + ext + "'. Image, video, audio, and executable files are strictly prohibited.");
        }
        if (!StorageSafetyUtil.ALLOWED_DATASET_EXTENSIONS.contains(ext)) {
            throw new IllegalArgumentException(
                    "Unsupported dataset format '" + ext + "'. Allowed: " +
                            String.join(", ", StorageSafetyUtil.ALLOWED_DATASET_EXTENSIONS));
        }

        String contentType = file.getContentType() != null ? file.getContentType().toLowerCase() : "";
        if (contentType.startsWith("image/") || contentType.startsWith("video/") || contentType.startsWith("audio/")) {
            throw new IllegalArgumentException("Media MIME type '" + contentType + "' is not allowed for dataset uploads.");
        }

        long maxBytes = configService.getInt("max_upload_size_mb", 25) * 1024L * 1024L;
        if (file.getSize() > maxBytes) {
            throw new IllegalArgumentException("File exceeds configured upload limit of "
                    + configService.getInt("max_upload_size_mb", 25) + " MB.");
        }

        byte[] fileBytes;
        try {
            fileBytes = file.getBytes();
        } catch (Exception e) {
            throw new PipelineExecutionException("Failed to read uploaded file: " + e.getMessage());
        }

        if (StorageSafetyUtil.hasBlockedMediaMagicBytes(fileBytes)) {
            throw new IllegalArgumentException("Uploaded file content signature matches a blocked image/video/audio file.");
        }

        AppUser owner = accessGuard.requireUserByUsername(username);
        Project project = projectId != null
                ? projectService.getOwnedProject(projectId, owner)
                : projectService.getOrCreateDefaultProject(owner);

        String fileHash = StorageSafetyUtil.sha256Hex(fileBytes);
        Optional<Dataset> existing = datasetRepository.findByOwnerIdAndProjectIdAndFileHash(
                owner.getId(), project.getId(), fileHash);
        if (existing.isPresent()) {
            throw new DuplicateResourceException(
                    "Duplicate dataset detected in this project (matching SHA-256). Existing Dataset ID: #" + existing.get().getId());
        }

        String normalizedMissing = normalizeMissingRule(missingValueRule);

        // Inspect schema, row counts, duplicate rows, and PII warnings via ml-service (with basic fallback)
        Map<String, Object> report = inspectBytesWithMlService(sanitizedName, fileBytes, ext);
        int rowCount = toInt(report.get("row_count"), 0);
        if (rowCount < 10 && !Set.of(".txt", ".md", ".ipynb").contains(ext)) {
            throw new IllegalArgumentException("Dataset must contain at least 10 usable rows for training (found " + rowCount + ").");
        }
        if (rowCount < 1) {
            throw new IllegalArgumentException("Parsed dataset contains no usable records.");
        }

        int duplicateCount = toInt(report.get("duplicate_count"), 0);
        String suggestedTarget = report.get("suggested_target") != null ? String.valueOf(report.get("suggested_target")) : null;
        String taskType = report.get("task_type") != null ? String.valueOf(report.get("task_type")) : "CLASSIFICATION";
        String schemaJson = jsonCodec.toJson(report.getOrDefault("columns", List.of()));
        String piiJson = jsonCodec.toJson(report.getOrDefault("pii_warnings", List.of()));

        try {
            Path userProjDir = StorageSafetyUtil.safeResolve(
                    Paths.get(datasetsDir),
                    String.valueOf(owner.getId()),
                    String.valueOf(project.getId())
            );
            Files.createDirectories(userProjDir);
            String storedFileName = fileHash.substring(0, 12) + "_" + sanitizedName;
            Path targetPath = StorageSafetyUtil.safeResolve(userProjDir, storedFileName);
            Files.write(targetPath, fileBytes);

            List<String> defaultFeatures = new ArrayList<>();
            Object colsObj = report.get("columns");
            if (colsObj instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> m && m.get("name") != null) {
                        String cname = String.valueOf(m.get("name"));
                        if (!cname.equals(suggestedTarget)) {
                            defaultFeatures.add(cname);
                        }
                    }
                }
            }

            Dataset dataset = Dataset.builder()
                    .name(sanitizedName)
                    .fileHash(fileHash)
                    .filePath(targetPath.toAbsolutePath().toString())
                    .rowCount(rowCount)
                    .duplicateCount(duplicateCount)
                    .schemaVersion(schemaVersion != null && !schemaVersion.isBlank() ? schemaVersion : "v1.0")
                    .datasetFormat(ext.substring(1))
                    .mimeType(contentType.isBlank() ? "application/octet-stream" : contentType)
                    .fileSizeBytes((long) fileBytes.length)
                    .source(source)
                    .license(license)
                    .collectionDate(collectionDate)
                    .units(units)
                    .missingValueRule(normalizedMissing)
                    .retentionPeriod(retentionPeriod != null && !retentionPeriod.isBlank()
                            ? retentionPeriod : configService.getValue("default_retention_days", "365") + "d")
                    .schemaJson(schemaJson)
                    .piiWarningJson(piiJson)
                    .piiConfirmed(Boolean.TRUE.equals(piiConfirmed))
                    .targetColumn(suggestedTarget)
                    .featureColumnsJson(jsonCodec.toJson(defaultFeatures))
                    .droppedColumnsJson("[]")
                    .taskType(taskType)
                    .uploadedBy(owner)
                    .owner(owner)
                    .project(project)
                    .version(1)
                    .build();

            Dataset saved = datasetRepository.save(dataset);
            auditService.log(username, "UPLOAD_DATASET", String.valueOf(saved.getId()),
                    "Uploaded " + saved.getName() + " (format=" + saved.getDatasetFormat()
                            + ", rows=" + rowCount + ", duplicates=" + duplicateCount
                            + ", project=" + project.getId() + ")");
            return saved;
        } catch (DuplicateResourceException | IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new PipelineExecutionException("Failed to persist dataset upload: " + e.getMessage());
        }
    }

    @Transactional
    public Dataset updateSchemaSelection(
            Long datasetId,
            String targetColumn,
            List<String> featureColumns,
            List<String> droppedColumns,
            String missingValueRule,
            Boolean piiConfirmed,
            AppUser actor) {
        Dataset ds = getAuthorizedDataset(datasetId, actor, true);
        if (targetColumn != null && !targetColumn.isBlank()) {
            ds.setTargetColumn(targetColumn.trim());
        }
        if (featureColumns != null) {
            ds.setFeatureColumnsJson(jsonCodec.toJson(featureColumns));
        }
        if (droppedColumns != null) {
            ds.setDroppedColumnsJson(jsonCodec.toJson(droppedColumns));
        }
        if (missingValueRule != null && !missingValueRule.isBlank()) {
            ds.setMissingValueRule(normalizeMissingRule(missingValueRule));
        }
        if (piiConfirmed != null) {
            ds.setPiiConfirmed(piiConfirmed);
        }

        // Ask ml-service for updated task_type inference when target changes
        try {
            Map<String, Object> report = mlServiceRestClient.post()
                    .uri("/inspect-path")
                    .body(Map.of(
                            "dataset_path", ds.getFilePath(),
                            "dataset_format", ds.getDatasetFormat(),
                            "target_column", ds.getTargetColumn() != null ? ds.getTargetColumn() : ""
                    ))
                    .retrieve()
                    .body(Map.class);
            if (report != null && report.get("task_type") != null) {
                ds.setTaskType(String.valueOf(report.get("task_type")));
            }
        } catch (Exception ignored) {
            // Keep existing taskType if ml-service is temporarily unreachable
        }

        Dataset saved = datasetRepository.save(ds);
        auditService.log(actor.getUsername(), "UPDATE_DATASET_SCHEMA", String.valueOf(saved.getId()),
                "Target=" + saved.getTargetColumn() + ", missingRule=" + saved.getMissingValueRule()
                        + ", piiConfirmed=" + saved.getPiiConfirmed());
        return saved;
    }

    public Page<Dataset> listDatasets(AppUser user, Long projectId, Pageable pageable) {
        if (projectId != null) {
            projectService.getAuthorizedProject(projectId, user);
            if (accessGuard.isReviewerOrAdmin(user)) {
                return datasetRepository.findAllByOrderByCreatedAtDesc(pageable);
            }
            return datasetRepository.findByOwnerIdAndProjectIdOrderByCreatedAtDesc(user.getId(), projectId, pageable);
        }
        if (accessGuard.isReviewerOrAdmin(user)) {
            return datasetRepository.findAllByOrderByCreatedAtDesc(pageable);
        }
        return datasetRepository.findByOwnerIdOrderByCreatedAtDesc(user.getId(), pageable);
    }

    public Dataset getAuthorizedDataset(Long datasetId, AppUser actor, boolean requireOwner) {
        Dataset ds = datasetRepository.findById(datasetId)
                .orElseThrow(() -> new ResourceNotFoundException("Dataset not found: " + datasetId));
        Long ownerId = ds.getOwner() != null ? ds.getOwner().getId() : ds.getUploadedBy().getId();
        if (requireOwner) {
            accessGuard.assertOwnerOrAdmin(actor, ownerId, "dataset");
        } else {
            accessGuard.assertOwnerReviewerOrAdmin(actor, ownerId, "dataset");
        }
        return ds;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> previewDataset(Long datasetId, String targetColumn, AppUser actor) {
        Dataset ds = getAuthorizedDataset(datasetId, actor, false);
        try {
            Map<String, Object> req = new HashMap<>();
            req.put("dataset_path", ds.getFilePath());
            req.put("dataset_format", ds.getDatasetFormat());
            if (targetColumn != null && !targetColumn.isBlank()) {
                req.put("target_column", targetColumn);
            } else if (ds.getTargetColumn() != null) {
                req.put("target_column", ds.getTargetColumn());
            }
            Map<String, Object> resp = mlServiceRestClient.post()
                    .uri("/inspect-path")
                    .body(req)
                    .retrieve()
                    .body(Map.class);
            if (resp != null) return resp;
        } catch (Exception e) {
            // Fall back to stored metadata without failing the UI completely
            return Map.of(
                    "dataset_format", ds.getDatasetFormat(),
                    "row_count", ds.getRowCount(),
                    "duplicate_count", ds.getDuplicateCount(),
                    "columns", jsonCodec.fromJson(ds.getSchemaJson(), List.class) != null
                            ? jsonCodec.fromJson(ds.getSchemaJson(), List.class) : List.of(),
                    "pii_warnings", jsonCodec.fromJson(ds.getPiiWarningJson(), List.class) != null
                            ? jsonCodec.fromJson(ds.getPiiWarningJson(), List.class) : List.of(),
                    "suggested_target", ds.getTargetColumn() != null ? ds.getTargetColumn() : "",
                    "task_type", ds.getTaskType() != null ? ds.getTaskType() : "CLASSIFICATION",
                    "preview", List.of(),
                    "warning", "Live preview unavailable (" + e.getMessage() + ")"
            );
        }
        return Map.of("preview", List.of());
    }

    public List<Dataset> getLineage(Long datasetId, AppUser actor) {
        Dataset current = getAuthorizedDataset(datasetId, actor, false);
        List<Dataset> chain = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        Dataset node = current;
        while (node != null && visited.add(node.getId())) {
            chain.add(node);
            Long parentId = node.getParentDatasetId();
            if (parentId == null) break;
            node = datasetRepository.findById(parentId).orElse(null);
        }
        Collections.reverse(chain);
        return chain;
    }

    @Transactional
    public void deleteDataset(Long datasetId, AppUser actor) {
        Dataset ds = getAuthorizedDataset(datasetId, actor, true);
        try {
            if (ds.getFilePath() != null) {
                Files.deleteIfExists(Paths.get(ds.getFilePath()));
            }
        } catch (Exception ignored) {}
        datasetRepository.delete(ds);
        auditService.log(actor.getUsername(), "DELETE_DATASET", String.valueOf(datasetId),
                "Deleted dataset " + ds.getName());
    }

    private String normalizeMissingRule(String rule) {
        if (rule == null || rule.isBlank()) return "drop";
        String r = rule.trim().toLowerCase();
        if (!Set.of("drop", "mean", "median", "mode").contains(r)) {
            throw new IllegalArgumentException("Invalid missing_value_rule. Allowed: drop, mean, median, mode");
        }
        return r;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> inspectBytesWithMlService(String filename, byte[] bytes, String ext) {
        try {
            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("file", new ByteArrayResource(bytes) {
                @Override
                public String getFilename() {
                    return filename;
                }
            });
            Map<String, Object> report = mlServiceRestClient.post()
                    .uri("/inspect")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .retrieve()
                    .body(Map.class);
            if (report != null) {
                return report;
            }
        } catch (Exception e) {
            if (e.getMessage() != null && e.getMessage().contains("400")) {
                throw new IllegalArgumentException("Dataset validation failed: " + e.getMessage());
            }
        }

        // Fallback minimal inspection for plain CSV/TSV/TXT if ml-service is unreachable
        if (Set.of(".csv", ".tsv", ".txt", ".md").contains(ext)) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(
                    new java.io.ByteArrayInputStream(bytes), StandardCharsets.UTF_8))) {
                List<String> lines = br.lines().filter(l -> !l.isBlank()).toList();
                int rowCount = Set.of(".csv", ".tsv").contains(ext) ? Math.max(0, lines.size() - 1) : lines.size();
                return Map.of(
                        "row_count", rowCount,
                        "duplicate_count", 0,
                        "columns", List.of(),
                        "pii_warnings", List.of(),
                        "task_type", Set.of(".txt", ".md").contains(ext) ? "TEXT_CLASSIFICATION" : "CLASSIFICATION"
                );
            } catch (Exception ex) {
                throw new IllegalArgumentException("Unable to inspect uploaded file: " + ex.getMessage());
            }
        }
        throw new PipelineExecutionException("Dataset inspection service (ml-service) is required to parse " + ext + " files and is currently unavailable.");
    }

    private int toInt(Object o, int fallback) {
        if (o instanceof Number n) return n.intValue();
        try {
            return o != null ? Integer.parseInt(String.valueOf(o)) : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }
}
