package com.circleup.media_service.repository;

import com.circleup.media_service.entity.StorageUsage;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link StorageUsage}.
 */
public interface StorageUsageRepository extends JpaRepository<StorageUsage, UUID> {

    Optional<StorageUsage> findByGroupId(String groupId);
}
