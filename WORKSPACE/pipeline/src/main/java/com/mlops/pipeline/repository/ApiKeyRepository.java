package com.mlops.pipeline.repository;

import com.mlops.pipeline.entity.ApiKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ApiKeyRepository extends JpaRepository<ApiKey, Long> {
    Optional<ApiKey> findByKeyHash(String keyHash);
    List<ApiKey> findByModelIdAndOwnerIdOrderByCreatedAtDesc(Long modelId, Long ownerId);
    List<ApiKey> findByOwnerIdOrderByCreatedAtDesc(Long ownerId);
    Optional<ApiKey> findByIdAndOwnerId(Long id, Long ownerId);
    long countByModelIdAndRevokedFalse(Long modelId);
}
