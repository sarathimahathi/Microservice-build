package com.circleup.media_service.repository;

import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ScanStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link MediaAsset}.
 */
public interface MediaAssetRepository extends JpaRepository<MediaAsset, UUID> {

    /**
     * Acquires a PostgreSQL {@code SELECT ... FOR UPDATE} row lock on a media asset.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM MediaAsset m WHERE m.id = :id")
    Optional<MediaAsset> findByIdForUpdate(@Param("id") UUID id);

    List<MediaAsset> findByGroupIdAndStatusOrderByCreatedAtDesc(String groupId, MediaStatus status);

    List<MediaAsset> findByGroupIdAndStatusAndScanStatusOrderByCreatedAtDesc(
            String groupId,
            MediaStatus status,
            ScanStatus scanStatus
    );

    Optional<MediaAsset> findByIdAndGroupId(UUID id, String groupId);

    Optional<MediaAsset> findByIdAndGroupIdAndStatusAndScanStatus(
            UUID id,
            String groupId,
            MediaStatus status,
            ScanStatus scanStatus
    );

    Optional<MediaAsset> findByObjectKey(String objectKey);

    List<MediaAsset> findByScanStatusInOrderByUpdatedAtAsc(Collection<ScanStatus> scanStatuses);

    List<MediaAsset> findByStatusAndScanStatusOrderByUpdatedAtAsc(MediaStatus status, ScanStatus scanStatus);

    /**
     * Fetches paginated group gallery assets filtered strictly in PostgreSQL using the
     * {@code idx_media_assets_group_status_scan_created} composite index.
     */
    @Query(
            "SELECT m FROM MediaAsset m "
                    + "WHERE m.groupId = :groupId AND m.status = :status AND m.scanStatus = :scanStatus "
                    + "ORDER BY m.createdAt DESC, m.id DESC"
    )
    Page<MediaAsset> findGalleryPage(
            @Param("groupId") String groupId,
            @Param("status") MediaStatus status,
            @Param("scanStatus") ScanStatus scanStatus,
            Pageable pageable
    );

    /**
     * Fetches an individual asset only if it satisfies the visibility status and scan gates.
     */
    @Query("SELECT m FROM MediaAsset m WHERE m.id = :id AND m.status = :status AND m.scanStatus = :scanStatus")
    Optional<MediaAsset> findVisibleById(
            @Param("id") UUID id,
            @Param("status") MediaStatus status,
            @Param("scanStatus") ScanStatus scanStatus
    );
}
