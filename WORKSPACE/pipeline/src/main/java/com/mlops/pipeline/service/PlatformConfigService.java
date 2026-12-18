package com.mlops.pipeline.service;

import com.mlops.pipeline.entity.PlatformConfig;
import com.mlops.pipeline.repository.PlatformConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class PlatformConfigService {

    private final PlatformConfigRepository configRepository;
    private final AuditService auditService;

    public List<PlatformConfig> getAll() {
        return configRepository.findAll();
    }

    public String getValue(String key, String defaultValue) {
        return configRepository.findById(key)
                .map(PlatformConfig::getConfigValue)
                .orElse(defaultValue);
    }

    public int getInt(String key, int defaultValue) {
        try {
            return Integer.parseInt(getValue(key, String.valueOf(defaultValue)));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public double getDouble(String key, double defaultValue) {
        try {
            return Double.parseDouble(getValue(key, String.valueOf(defaultValue)));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        return Boolean.parseBoolean(getValue(key, String.valueOf(defaultValue)));
    }

    @Transactional
    public PlatformConfig upsert(String key, String value, String description, String adminUsername) {
        PlatformConfig cfg = configRepository.findById(key)
                .orElseGet(() -> PlatformConfig.builder().configKey(key).build());
        cfg.setConfigValue(value);
        if (description != null && !description.isBlank()) {
            cfg.setDescription(description);
        }
        cfg.setUpdatedBy(adminUsername);
        PlatformConfig saved = configRepository.save(cfg);
        auditService.log(adminUsername, "UPDATE_CONFIG", key, "Set value to " + value);
        return saved;
    }
}
