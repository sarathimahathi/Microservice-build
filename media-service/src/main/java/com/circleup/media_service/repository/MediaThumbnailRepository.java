package com.circleup.media_service.repository;

import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link MediaThumbnail}.
 */
public interface MediaThumbnailRepository extends JpaRepository<MediaThumbnail, UUID> {

    List<MediaThumbnail> findByMediaAssetId(UUID mediaAssetId);

    Optional<MediaThumbnail> findByMediaAssetIdAndVariant(UUID mediaAssetId, ThumbnailVariant variant);

    List<MediaThumbnail> findByStatusIn(Collection<ThumbnailStatus> statuses);
}
