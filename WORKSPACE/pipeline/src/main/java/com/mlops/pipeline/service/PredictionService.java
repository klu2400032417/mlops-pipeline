package com.mlops.pipeline.service;

import com.mlops.pipeline.dto.PredictionRequest;
import com.mlops.pipeline.dto.PredictionResponse;
import com.mlops.pipeline.entity.PipelineRun;
import com.mlops.pipeline.exception.PipelineExecutionException;
import com.mlops.pipeline.repository.PipelineRunRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

@Service
public class PredictionService {

    private final PipelineRunRepository pipelineRunRepository;
    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${ml.service.url:http://localhost:8000}")
    private String mlServiceUrl;

    public PredictionService(PipelineRunRepository pipelineRunRepository) {
        this.pipelineRunRepository = pipelineRunRepository;
    }

    @SuppressWarnings("unchecked")
    public PredictionResponse predict(PredictionRequest request) {
        long startTime = System.currentTimeMillis();
        String activeModelVersion = pipelineRunRepository.findByIsActiveTrue()
                .map(PipelineRun::getDockerImageTag)
                .orElse("baseline-v1");

        try {
            Map<String, Object> payload = Map.of(
                    "features", request.features(),
                    "model_version", activeModelVersion
            );

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity entity = new HttpEntity<>(payload, headers);

            ResponseEntity response = restTemplate.postForEntity(
                    mlServiceUrl + "/predict",
                    entity,
                    Map.class
            );

            Map<String, Object> mlResponse = (Map<String, Object>) response.getBody();
            long latency = System.currentTimeMillis() - startTime;
            Object prediction = mlResponse != null ? mlResponse.get("prediction") : null;
            Double confidence = mlResponse != null && mlResponse.get("confidence") != null
                    ? Double.valueOf(mlResponse.get("confidence").toString())
                    : null;

            return new PredictionResponse(prediction, confidence, activeModelVersion, latency);
        } catch (Exception e) {
            throw new PipelineExecutionException("ML inference service unavailable: " + e.getMessage());
        }
    }
}