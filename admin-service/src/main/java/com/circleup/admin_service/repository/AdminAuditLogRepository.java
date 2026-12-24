package com.circleup.admin_service.repository;

import com.circleup.admin_service.entity.AdminAuditLog;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

/**
 * Append-only repository for {@link AdminAuditLog}; intentionally omits
 * update/delete operations to preserve audit integrity.
 */
public interface AdminAuditLogRepository extends Repository<AdminAuditLog, UUID> {

    AdminAuditLog save(AdminAuditLog auditLog);

    Optional<AdminAuditLog> findById(UUID id);

    Page<AdminAuditLog> findAll(Pageable pageable);

    Page<AdminAuditLog> findByEntityTypeAndEntityIdOrderByCreatedAtDesc(
            String entityType,
            UUID entityId,
            Pageable pageable
    );

    Page<AdminAuditLog> findByActorIdOrderByCreatedAtDesc(String actorId, Pageable pageable);

    Page<AdminAuditLog> findByEventTypeOrderByCreatedAtDesc(String eventType, Pageable pageable);
}
