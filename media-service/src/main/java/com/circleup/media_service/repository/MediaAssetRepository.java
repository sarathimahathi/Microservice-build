package com.circleup.media_service.repository;

import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ScanStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link MediaAsset}.
 */
public interface MediaAssetRepository extends JpaRepository<MediaAsset, UUID> {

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
}
