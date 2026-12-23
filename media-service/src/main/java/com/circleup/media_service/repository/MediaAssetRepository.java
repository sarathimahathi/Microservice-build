package com.circleup.media_service.repository;

import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link MediaAsset}.
 */
public interface MediaAssetRepository extends JpaRepository<MediaAsset, UUID> {

    List<MediaAsset> findByGroupIdAndStatusOrderByCreatedAtDesc(String groupId, MediaStatus status);

    Optional<MediaAsset> findByIdAndGroupId(UUID id, String groupId);

    Optional<MediaAsset> findByObjectKey(String objectKey);
}
