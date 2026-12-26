package com.circleup.admin_service.repository;

import com.circleup.admin_service.entity.ModerationEnforcementExecution;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link ModerationEnforcementExecution}.
 */
public interface ModerationEnforcementExecutionRepository extends JpaRepository<ModerationEnforcementExecution, UUID> {

    Optional<ModerationEnforcementExecution> findTopByReportIdOrderByCreatedAtDesc(UUID reportId);

    Optional<ModerationEnforcementExecution> findByOperationId(UUID operationId);

    Optional<ModerationEnforcementExecution> findByModerationActionId(UUID moderationActionId);
}
