package com.mlops.pipeline.service;

import com.mlops.pipeline.entity.AuditLog;
import com.mlops.pipeline.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditLogRepository auditLogRepository;

    public void log(String actorUsername, String action, String targetId, String details) {
        log(actorUsername, action, targetId, details, UUID.randomUUID().toString(), null);
    }

    public void log(String actorUsername, String action, String targetId, String details,
                    String requestId, String ipAddress) {
        AuditLog entry = AuditLog.builder()
                .actorUsername(actorUsername != null ? actorUsername : "system")
                .action(action)
                .targetId(targetId)
                .details(details)
                .requestId(requestId != null ? requestId : UUID.randomUUID().toString())
                .ipAddress(ipAddress)
                .build();
        auditLogRepository.save(entry);
    }

    public List<AuditLog> getAllLogs() {
        return auditLogRepository.findAllByOrderByTimestampDesc();
    }

    public Page<AuditLog> getLogsPaged(Pageable pageable) {
        return auditLogRepository.findAllByOrderByTimestampDesc(pageable);
    }
}
