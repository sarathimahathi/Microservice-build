package com.circleup.media_service.repository;

import com.circleup.media_service.entity.AlbumItem;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link AlbumItem}.
 */
public interface AlbumItemRepository extends JpaRepository<AlbumItem, UUID> {

    List<AlbumItem> findByAlbumIdOrderBySortOrderAscCreatedAtAsc(UUID albumId);

    boolean existsByAlbumIdAndMediaAssetId(UUID albumId, UUID mediaAssetId);

    Optional<AlbumItem> findByAlbumIdAndMediaAssetId(UUID albumId, UUID mediaAssetId);
}
