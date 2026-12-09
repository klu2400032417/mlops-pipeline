package com.mlops.pipeline.controller;

import com.mlops.pipeline.entity.Dataset;
import com.mlops.pipeline.service.DatasetService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/v1/datasets")
@RequiredArgsConstructor
public class DatasetController {

    private final DatasetService datasetService;

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Dataset> uploadDataset(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "schemaVersion", defaultValue = "v1.0") String schemaVersion,
            Authentication authentication) {
        Dataset saved = datasetService.uploadDataset(file, schemaVersion, authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @GetMapping
    public ResponseEntity<List<Dataset>> getAllDatasets() {
        return ResponseEntity.ok(datasetService.getAllDatasets());
    }
}