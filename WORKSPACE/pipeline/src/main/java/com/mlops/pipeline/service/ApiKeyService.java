package com.mlops.pipeline.service;

import com.mlops.pipeline.entity.ApiKey;
import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.ModelArtifact;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.ApiKeyRepository;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.security.ApiKeyAuthenticationFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ApiKeyService {

    private final ApiKeyRepository apiKeyRepository;
    private final ModelRegistryService modelRegistryService;
    private final PlatformConfigService configService;
    private final AccessGuard accessGuard;
    private final AuditService auditService;

    private final SecureRandom secureRandom = new SecureRandom();

    @Transactional
    public Map<String, Object> createKey(Long modelId, String name, String scopes, Integer expiresInDays, AppUser actor) {
        ModelArtifact model = modelRegistryService.getAuthorizedModel(modelId, actor, true);
        int maxKeys = configService.getInt("max_api_keys_per_model", 10);
        if (apiKeyRepository.countByModelIdAndRevokedFalse(modelId) >= maxKeys) {
            throw new IllegalArgumentException("Maximum active API keys (" + maxKeys + ") reached for this model.");
        }

        byte[] randomBytes = new byte[24];
        secureRandom.nextBytes(randomBytes);
        String rawSecret = "mlops_" + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        String prefix = rawSecret.substring(0, Math.min(14, rawSecret.length())) + "...";
        String hash = ApiKeyAuthenticationFilter.sha256Hex(rawSecret);

        LocalDateTime expiresAt = (expiresInDays != null && expiresInDays > 0)
                ? LocalDateTime.now().plusDays(expiresInDays)
                : LocalDateTime.now().plusDays(90);

        ApiKey key = ApiKey.builder()
                .modelId(model.getId())
                .ownerId(actor.getId())
                .name(name != null && !name.isBlank() ? name.trim() : "Default Inference Key")
                .keyPrefix(prefix)
                .keyHash(hash)
                .scopes(scopes != null && !scopes.isBlank() ? scopes.trim() : "predict:read")
                .expiresAt(expiresAt)
                .revoked(false)
                .build();

        ApiKey saved = apiKeyRepository.save(key);
        auditService.log(actor.getUsername(), "CREATE_API_KEY", String.valueOf(saved.getId()),
                "Created scoped key '" + saved.getName() + "' for model #" + modelId);

        return Map.of(
                "id", saved.getId(),
                "name", saved.getName(),
                "keyPrefix", saved.getKeyPrefix(),
                "plainTextKey", rawSecret, // Shown ONCE upon creation
                "scopes", saved.getScopes(),
                "expiresAt", saved.getExpiresAt(),
                "modelId", model.getId(),
                "warning", "Save this API key now. It will not be shown again."
        );
    }

    public List<ApiKey> listForModel(Long modelId, AppUser actor) {
        modelRegistryService.getAuthorizedModel(modelId, actor, true);
        return apiKeyRepository.findByModelIdAndOwnerIdOrderByCreatedAtDesc(modelId, actor.getId());
    }

    @Transactional
    public ApiKey revokeKey(Long keyId, AppUser actor) {
        ApiKey key = apiKeyRepository.findById(keyId)
                .orElseThrow(() -> new ResourceNotFoundException("API key not found: " + keyId));
        accessGuard.assertOwnerOrAdmin(actor, key.getOwnerId(), "API key");
        key.setRevoked(true);
        key.setRevokedAt(LocalDateTime.now());
        ApiKey saved = apiKeyRepository.save(key);
        auditService.log(actor.getUsername(), "REVOKE_API_KEY", String.valueOf(keyId),
                "Revoked API key '" + key.getName() + "'");
        return saved;
    }
}
