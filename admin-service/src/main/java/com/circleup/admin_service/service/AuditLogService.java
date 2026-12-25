package com.circleup.admin_service.service;

import com.circleup.admin_service.config.CorrelationIdSupport;
import com.circleup.admin_service.dto.AdminAuditLogResponse;
import com.circleup.admin_service.dto.PageResponse;
import com.circleup.admin_service.entity.AdminAuditLog;
import com.circleup.admin_service.mapper.ModerationMapper;
import com.circleup.admin_service.repository.AdminAuditLogFilterRepository;
import com.circleup.admin_service.repository.AdminAuditLogRepository;
import com.circleup.admin_service.security.ActorContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditLogService {

    private final AdminAuditLogRepository auditLogRepository;
    private final AdminAuditLogFilterRepository auditLogFilterRepository;
    private final ModerationMapper mapper;

    public AuditLogService(
            AdminAuditLogRepository auditLogRepository,
            AdminAuditLogFilterRepository auditLogFilterRepository,
            ModerationMapper mapper
    ) {
        this.auditLogRepository = auditLogRepository;
        this.auditLogFilterRepository = auditLogFilterRepository;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AdminAuditLog recordEvent(
            ActorContext actor,
            String eventType,
            String entityType,
            UUID entityId,
            Map<String, Object> beforeState,
            Map<String, Object> afterState
    ) {
        String roles = actor.authorities().isEmpty()
                ? "AUTHENTICATED_USER"
                : String.join(",", actor.authorities().stream().sorted().toList());

        AdminAuditLog entry = new AdminAuditLog(
                actor.userId(),
                roles,
                eventType,
                entityType,
                entityId,
                MDC.get(CorrelationIdSupport.MDC_KEY),
                null,
                beforeState,
                afterState
        );
        return auditLogRepository.save(entry);
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminAuditLogResponse> queryAuditLogs(
            String actorId,
            String eventType,
            String entityType,
            UUID entityId,
            Instant createdFrom,
            Instant createdTo,
            int page,
            int size
    ) {
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw new IllegalArgumentException("createdFrom must not be after createdTo");
        }

        Sort sort = Sort.by(
                Sort.Order.desc("createdAt"),
                Sort.Order.desc("id")
        );
        Pageable pageable = PaginationSupport.boundedPageable(page, size, sort);

        Page<AdminAuditLogResponse> results = auditLogFilterRepository.findFiltered(
                actorId,
                eventType,
                entityType,
                entityId,
                createdFrom,
                createdTo,
                pageable
        ).map(mapper::toAuditLogResponse);
        return PageResponse.from(results);
    }
}
