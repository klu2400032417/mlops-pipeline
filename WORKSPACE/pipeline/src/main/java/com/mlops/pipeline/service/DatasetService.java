package com.mlops.pipeline.service;

import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.Dataset;
import com.mlops.pipeline.exception.DuplicateResourceException;
import com.mlops.pipeline.exception.PipelineExecutionException;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.AppUserRepository;
import com.mlops.pipeline.repository.DatasetRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

@Service
@RequiredArgsConstructor
public class DatasetService {

    private final DatasetRepository datasetRepository;
    private final AppUserRepository userRepository;
    private final AuditService auditService;

    @Value("${storage.datasets-dir:/app/data/datasets}")
    private String datasetsDir;

    public Dataset uploadDataset(MultipartFile file, String schemaVersion, String username) {
        if (file.isEmpty() || file.getOriginalFilename() == null || !file.getOriginalFilename().endsWith(".csv")) {
            throw new IllegalArgumentException("Only non-empty .csv files are supported");
        }

        try {
            byte[] fileBytes = file.getBytes();
            String fileHash = computeSha256(fileBytes);

            if (datasetRepository.existsByFileHash(fileHash)) {
                throw new DuplicateResourceException("Duplicate dataset detected (matching SHA-256 hash)");
            }

            int rowCount = countCsvDataRows(file);
            if (rowCount < 10) {
                throw new IllegalArgumentException("Dataset must contain at least 10 data rows for training");
            }

            Path uploadFolder = Paths.get(datasetsDir);
            Files.createDirectories(uploadFolder);
            String storedFileName = fileHash.substring(0, 12) + "_" + file.getOriginalFilename();
            Path targetPath = uploadFolder.resolve(storedFileName);
            Files.write(targetPath, fileBytes);

            AppUser user = userRepository.findByUsername(username)
                    .orElseThrow(() -> new ResourceNotFoundException("User not found: " + username));

            Dataset dataset = Dataset.builder()
                    .name(file.getOriginalFilename())
                    .fileHash(fileHash)
                    .filePath(targetPath.toString())
                    .rowCount(rowCount)
                    .schemaVersion(schemaVersion != null && !schemaVersion.isBlank() ? schemaVersion : "v1.0")
                    .uploadedBy(user)
                    .build();

            Dataset saved = datasetRepository.save(dataset);
            auditService.log(username, "UPLOAD_DATASET", String.valueOf(saved.getId()),
                    "Uploaded " + saved.getName() + " (" + rowCount + " rows)");
            return saved;

        } catch (DuplicateResourceException | IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new PipelineExecutionException("Failed to process dataset upload: " + e.getMessage());
        }
    }

    public List<Dataset> getAllDatasets() {
        return datasetRepository.findAllByOrderByCreatedAtDesc();
    }

    private String computeSha256(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(data));
    }

    private int countCsvDataRows(MultipartFile file) throws Exception {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            long totalLines = reader.lines().filter(line -> !line.isBlank()).count();
            return (int) Math.max(0, totalLines - 1); // Exclude header row
        }
    }
}