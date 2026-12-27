package com.circleup.media_service.repository;

import com.circleup.media_service.entity.StorageUsage;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link StorageUsage}.
 */
public interface StorageUsageRepository extends JpaRepository<StorageUsage, UUID> {

    Optional<StorageUsage> findByGroupId(String groupId);

    /**
     * Atomically initializes a default quota row for {@code groupId} if absent,
     * avoiding unique-constraint transaction aborts under concurrent first uploads.
     */
    @Modifying
    @Query(
            value = "INSERT INTO storage_usage (id, group_id) VALUES (gen_random_uuid(), :groupId) "
                    + "ON CONFLICT (group_id) DO NOTHING",
            nativeQuery = true
    )
    void ensureGroupRowExists(@Param("groupId") String groupId);

    /**
     * Acquires a PostgreSQL {@code SELECT ... FOR UPDATE} row lock on the group's quota record.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM StorageUsage s WHERE s.groupId = :groupId")
    Optional<StorageUsage> findByGroupIdForUpdate(@Param("groupId") String groupId);
}
