package com.circleup.media_service.repository;

import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link UploadSession}.
 */
public interface UploadSessionRepository extends JpaRepository<UploadSession, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM UploadSession u WHERE u.id = :id")
    Optional<UploadSession> findByIdForUpdate(@Param("id") UUID id);

    List<UploadSession> findByMediaAssetIdOrderByCreatedAtDesc(UUID mediaAssetId);

    Optional<UploadSession> findByIdAndGroupId(UUID id, String groupId);

    List<UploadSession> findByStatusInAndExpiresAtBefore(Collection<UploadSessionStatus> statuses, Instant cutoff);

    @Query(
            "SELECT u.id FROM UploadSession u "
                    + "JOIN u.mediaAsset m "
                    + "WHERE m.status <> com.circleup.media_service.entity.MediaStatus.FAILED_RETRYABLE "
                    + "AND ((u.status IN :activeStatuses AND u.expiresAt <= :now) "
                    + "OR (u.status IN :terminalStatuses AND u.reservedBytes > 0)) "
                    + "ORDER BY u.expiresAt ASC, u.createdAt ASC, u.id ASC"
    )
    List<UUID> findCleanupCandidateIds(
            @Param("activeStatuses") Collection<UploadSessionStatus> activeStatuses,
            @Param("terminalStatuses") Collection<UploadSessionStatus> terminalStatuses,
            @Param("now") Instant now,
            Pageable pageable
    );
}
