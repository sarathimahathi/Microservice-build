package com.circleup.admin_service.repository;

import com.circleup.admin_service.entity.ModerationAction;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

/**
 * Append-only repository for {@link ModerationAction}; intentionally omits
 * delete operations to preserve immutable moderation history.
 */
public interface ModerationActionRepository extends Repository<ModerationAction, UUID> {

    ModerationAction save(ModerationAction action);

    Optional<ModerationAction> findById(UUID id);

    Page<ModerationAction> findByReport_IdOrderByCreatedAtDesc(UUID reportId, Pageable pageable);

    Page<ModerationAction> findByReport_IdOrderByCreatedAtAscIdAsc(UUID reportId, Pageable pageable);

    Page<ModerationAction> findByAdminIdOrderByCreatedAtDesc(String adminId, Pageable pageable);
}
