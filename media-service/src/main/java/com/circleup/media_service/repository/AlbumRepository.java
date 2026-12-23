package com.circleup.media_service.repository;

import com.circleup.media_service.entity.Album;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link Album}.
 */
public interface AlbumRepository extends JpaRepository<Album, UUID> {

    List<Album> findByGroupIdOrderByCreatedAtDesc(String groupId);

    Optional<Album> findByIdAndGroupId(UUID id, String groupId);

    boolean existsByGroupIdAndName(String groupId, String name);
}
