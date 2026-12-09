package com.mlops.pipeline.service;

import com.mlops.pipeline.dto.PredictionRequest;
import com.mlops.pipeline.dto.PredictionResponse;
import com.mlops.pipeline.entity.PipelineRun;
import com.mlops.pipeline.exception.PipelineExecutionException;
import com.mlops.pipeline.repository.PipelineRunRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.Map;

@Service
public class PredictionService {

    private final RestClient mlServiceRestClient;
    private final PipelineRunRepository pipelineRunRepository;

    public PredictionService(
            @Qualifier("mlServiceRestClient") RestClient mlServiceRestClient,
            PipelineRunRepository pipelineRunRepository) {
        this.mlServiceRestClient = mlServiceRestClient;
        this.pipelineRunRepository = pipelineRunRepository;
    }

    public PredictionResponse predict(PredictionRequest request) {
        long startTime = System.currentTimeMillis();
        String activeModelVersion = pipelineRunRepository.findByIsActiveTrue()
                .map(PipelineRun::getDockerImageTag)
                .orElse("baseline-v1");

        try {
            Map<String, Object> mlResponse = mlServiceRestClient.post()
                    .uri("/predict")
                    .body(Map.of("features", request.features(), "model_version", activeModelVersion))
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});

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