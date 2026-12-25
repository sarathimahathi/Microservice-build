package com.circleup.media_service.repository;

import com.circleup.media_service.entity.ProcessedModerationEvent;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link ProcessedModerationEvent}.
 */
public interface ProcessedModerationEventRepository extends JpaRepository<ProcessedModerationEvent, UUID> {

    Optional<ProcessedModerationEvent> findByEventId(UUID eventId);

    boolean existsByEventId(UUID eventId);

    Optional<ProcessedModerationEvent> findByModerationActionId(UUID moderationActionId);

    boolean existsByModerationActionId(UUID moderationActionId);

    List<ProcessedModerationEvent> findByMediaAssetIdOrderByProcessedAtDesc(UUID mediaAssetId);
}
