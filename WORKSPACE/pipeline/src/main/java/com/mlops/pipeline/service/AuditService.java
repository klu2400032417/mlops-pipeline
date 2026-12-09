package com.mlops.pipeline.service;

import com.mlops.pipeline.entity.AuditLog;
import com.mlops.pipeline.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditLogRepository auditLogRepository;

    public void log(String actorUsername, String action, String targetId, String details) {
        AuditLog entry = AuditLog.builder()
                .actorUsername(actorUsername)
                .action(action)
                .targetId(targetId)
                .details(details)
                .build();
        auditLogRepository.save(entry);
    }

    public List<AuditLog> getAllLogs() {
        return auditLogRepository.findAllByOrderByTimestampDesc();
    }
}