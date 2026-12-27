package com.circleup.media_service.repository;

import com.circleup.media_service.entity.MediaAuditLog;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link MediaAuditLog}.
 */
public interface MediaAuditLogRepository extends JpaRepository<MediaAuditLog, UUID> {

    List<MediaAuditLog> findByGroupIdOrderByCreatedAtDesc(String groupId);

    List<MediaAuditLog> findByTargetTypeAndTargetIdOrderByCreatedAtDesc(String targetType, UUID targetId);

    boolean existsByTargetTypeAndTargetIdAndAction(String targetType, UUID targetId, String action);
}
