package com.circleup.expense_service.service;

import com.circleup.expense_service.entity.ExpenseAuditLog;
import com.circleup.expense_service.repository.ExpenseAuditLogRepository;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

@Service
public class AuditLogService {

    private final ExpenseAuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;

    public AuditLogService(
            ExpenseAuditLogRepository auditLogRepository,
            ObjectMapper objectMapper) {

        this.auditLogRepository = auditLogRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * Records an audit entry inside the active transaction.
     */
    public ExpenseAuditLog record(
            String actorUserId,
            String action,
            UUID targetId,
            String reason,
            Map<String, Object> metadata) {

        ExpenseAuditLog log = new ExpenseAuditLog();
        log.setActorUserId(actorUserId);
        log.setAction(action);
        log.setTargetId(targetId);
        log.setReason(reason);

        if (metadata != null) {
            log.setMetadata(objectMapper.writeValueAsString(metadata));
        }

        return auditLogRepository.save(log);
    }
}
