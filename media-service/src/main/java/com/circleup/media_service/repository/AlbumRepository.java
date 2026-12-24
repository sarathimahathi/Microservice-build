package com.circleup.media_service.repository;

import com.circleup.media_service.entity.Album;
import jakarta.persistence.LockModeType;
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
 * Spring Data JPA repository for {@link Album}.
 */
public interface AlbumRepository extends JpaRepository<Album, UUID> {

    List<Album> findByGroupIdOrderByCreatedAtDesc(String groupId);

    Optional<Album> findByIdAndGroupId(UUID id, String groupId);

    boolean existsByGroupIdAndName(String groupId, String name);

    @Query("SELECT a FROM Album a WHERE a.groupId = :groupId ORDER BY a.createdAt DESC, a.id DESC")
    Page<Album> findGroupAlbumsPage(@Param("groupId") String groupId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Album a WHERE a.id = :id")
    Optional<Album> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT a.id FROM Album a WHERE a.coverMedia.id = :mediaAssetId ORDER BY a.id ASC")
    List<UUID> findAlbumIdsByCoverMediaIdOrderByIdAsc(@Param("mediaAssetId") UUID mediaAssetId);
}
