package com.circleup.media_service.repository;

import com.circleup.media_service.entity.AlbumItem;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ScanStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link AlbumItem}.
 */
public interface AlbumItemRepository extends JpaRepository<AlbumItem, UUID> {

    List<AlbumItem> findByAlbumIdOrderBySortOrderAscCreatedAtAsc(UUID albumId);

    boolean existsByAlbumIdAndMediaAssetId(UUID albumId, UUID mediaAssetId);

    Optional<AlbumItem> findByAlbumIdAndMediaAssetId(UUID albumId, UUID mediaAssetId);

    @Query(
            value = "SELECT ai FROM AlbumItem ai JOIN FETCH ai.mediaAsset m "
                    + "WHERE ai.album.id = :albumId AND m.status = :status AND m.scanStatus = :scanStatus "
                    + "ORDER BY ai.sortOrder ASC, ai.createdAt ASC, ai.id ASC",
            countQuery = "SELECT COUNT(ai) FROM AlbumItem ai JOIN ai.mediaAsset m "
                    + "WHERE ai.album.id = :albumId AND m.status = :status AND m.scanStatus = :scanStatus"
    )
    Page<AlbumItem> findVisibleItemsByAlbumId(
            @Param("albumId") UUID albumId,
            @Param("status") MediaStatus status,
            @Param("scanStatus") ScanStatus scanStatus,
            Pageable pageable
    );

    @Query(
            "SELECT ai.album.id, COUNT(ai) FROM AlbumItem ai "
                    + "WHERE ai.album.id IN :albumIds "
                    + "AND ai.mediaAsset.status = :status AND ai.mediaAsset.scanStatus = :scanStatus "
                    + "GROUP BY ai.album.id"
    )
    List<Object[]> countVisibleItemsByAlbumIds(
            @Param("albumIds") Collection<UUID> albumIds,
            @Param("status") MediaStatus status,
            @Param("scanStatus") ScanStatus scanStatus
    );

    @Modifying
    @Query("DELETE FROM AlbumItem ai WHERE ai.album.id = :albumId")
    void deleteByAlbumId(@Param("albumId") UUID albumId);

    @Query("SELECT DISTINCT ai.album.id FROM AlbumItem ai WHERE ai.mediaAsset.id = :mediaAssetId ORDER BY ai.album.id ASC")
    List<UUID> findDistinctAlbumIdsByMediaAssetIdOrderByAlbumIdAsc(@Param("mediaAssetId") UUID mediaAssetId);

    @Modifying
    @Query("DELETE FROM AlbumItem ai WHERE ai.mediaAsset.id = :mediaAssetId")
    void deleteByMediaAssetId(@Param("mediaAssetId") UUID mediaAssetId);
}
