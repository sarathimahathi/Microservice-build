package com.circleup.media_service.repository;

import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link UploadSession}.
 */
public interface UploadSessionRepository extends JpaRepository<UploadSession, UUID> {

    List<UploadSession> findByMediaAssetIdOrderByCreatedAtDesc(UUID mediaAssetId);

    Optional<UploadSession> findByIdAndGroupId(UUID id, String groupId);

    List<UploadSession> findByStatusInAndExpiresAtBefore(Collection<UploadSessionStatus> statuses, Instant cutoff);
}
