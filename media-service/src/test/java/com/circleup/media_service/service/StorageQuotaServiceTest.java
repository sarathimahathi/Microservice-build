package com.circleup.media_service.service;

import com.circleup.media_service.dto.StorageUsageResponse;
import com.circleup.media_service.entity.StorageUsage;
import com.circleup.media_service.exception.AuthenticationRequiredException;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.StorageQuotaExceededException;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StorageQuotaServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T13:00:00Z");

    @Mock
    private StorageUsageRepository storageUsageRepository;

    @Mock
    private GroupAuthorizationClient groupAuthorizationClient;

    private StorageQuotaService storageQuotaService;

    @BeforeEach
    void setUp() {
        storageQuotaService = new StorageQuotaService(
                storageUsageRepository,
                groupAuthorizationClient,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void returnsDefaultUsageWithoutPersistingRowWhenGroupHasNoUsageRecord() {
        doNothing().when(groupAuthorizationClient).verifyReadPermission("group-new", "actor-1");
        when(storageUsageRepository.findByGroupId("group-new")).thenReturn(Optional.empty());

        StorageUsageResponse response = storageQuotaService.getGroupStorageUsage("group-new", "actor-1");

        assertThat(response.groupId()).isEqualTo("group-new");
        assertThat(response.quotaLimitBytes()).isEqualTo(StorageUsage.DEFAULT_QUOTA_LIMIT_BYTES);
        assertThat(response.usedBytes()).isZero();
        assertThat(response.reservedBytes()).isZero();
        assertThat(response.availableBytes()).isEqualTo(StorageUsage.DEFAULT_QUOTA_LIMIT_BYTES);
        assertThat(response.usedPercentage()).isEqualTo(0.0);
        assertThat(response.assetCount()).isZero();
        assertThat(response.updatedAt()).isNull();
        verify(storageUsageRepository, never()).save(any());
        verify(storageUsageRepository, never()).ensureGroupRowExists(any());
    }

    @Test
    void enforcesGroupAuthorizationAndActorValidation() {
        assertThatThrownBy(() -> storageQuotaService.getGroupStorageUsage("group-1", " "))
                .isInstanceOf(AuthenticationRequiredException.class);

        doThrow(new GroupAccessDeniedException("Forbidden"))
                .when(groupAuthorizationClient).verifyReadPermission("group-1", "outsider");
        assertThatThrownBy(() -> storageQuotaService.getGroupStorageUsage("group-1", "outsider"))
                .isInstanceOf(GroupAccessDeniedException.class);

        doThrow(new AuthorizationServiceException("Unavailable"))
                .when(groupAuthorizationClient).verifyReadPermission("group-1", "actor-1");
        assertThatThrownBy(() -> storageQuotaService.getGroupStorageUsage("group-1", "actor-1"))
                .isInstanceOf(AuthorizationServiceException.class);
    }

    @Test
    void calculatesAvailableBytesPercentageAndHandlesZeroQuotaSafely() {
        StorageUsage usage = buildUsage("group-1", 1000L, 250L, 150L, 2);
        doNothing().when(groupAuthorizationClient).verifyReadPermission("group-1", "actor-1");
        when(storageUsageRepository.findByGroupId("group-1")).thenReturn(Optional.of(usage));

        StorageUsageResponse response = storageQuotaService.getGroupStorageUsage("group-1", "actor-1");
        assertThat(response.availableBytes()).isEqualTo(600L);
        assertThat(response.usedPercentage()).isEqualTo(25.0);
        assertThat(response.assetCount()).isEqualTo(2);

        StorageUsage zeroQuota = buildUsage("group-zero", 0L, 0L, 0L, 0);
        doNothing().when(groupAuthorizationClient).verifyReadPermission("group-zero", "actor-1");
        when(storageUsageRepository.findByGroupId("group-zero")).thenReturn(Optional.of(zeroQuota));

        StorageUsageResponse zeroResponse = storageQuotaService.getGroupStorageUsage("group-zero", "actor-1");
        assertThat(zeroResponse.availableBytes()).isZero();
        assertThat(zeroResponse.usedPercentage()).isEqualTo(0.0);

        // If quota is operationally reduced below current used+reserved, available never goes negative.
        StorageUsage overAllocated = buildUsage("group-over", 500L, 600L, 100L, 3);
        doNothing().when(groupAuthorizationClient).verifyReadPermission("group-over", "actor-1");
        when(storageUsageRepository.findByGroupId("group-over")).thenReturn(Optional.of(overAllocated));

        StorageUsageResponse overResponse = storageQuotaService.getGroupStorageUsage("group-over", "actor-1");
        assertThat(overResponse.availableBytes()).isZero();
        assertThat(overResponse.usedPercentage()).isEqualTo(100.0);
    }

    @Test
    void reservesAtQuotaBoundaryAndRejectsBeyondQuota() {
        StorageUsage usage = buildUsage("group-1", 10_000L, 6_000L, 1_000L, 2);
        when(storageUsageRepository.findByGroupIdForUpdate("group-1")).thenReturn(Optional.of(usage));
        when(storageUsageRepository.save(any(StorageUsage.class))).thenAnswer(inv -> inv.getArgument(0));

        // Exact boundary: 6000 + 1000 + 3000 == 10000
        storageQuotaService.reserveQuota("group-1", 3_000L, NOW);
        assertThat(usage.getReservedBytes()).isEqualTo(4_000L);
        assertThat(usage.getUpdatedAt()).isEqualTo(NOW);

        // Beyond boundary: 6000 + 4000 + 1 > 10000
        assertThatThrownBy(() -> storageQuotaService.reserveQuota("group-1", 1L, NOW))
                .isInstanceOf(StorageQuotaExceededException.class);
        assertThat(usage.getReservedBytes()).isEqualTo(4_000L);
    }

    @Test
    void reconcilesCompletionAndReleasesReservationsWithoutNegativeAccounting() {
        StorageUsage usage = buildUsage("group-1", 10_000L, 1_000L, 4_000L, 1);
        when(storageUsageRepository.findByGroupIdForUpdate("group-1")).thenReturn(Optional.of(usage));
        when(storageUsageRepository.save(any(StorageUsage.class))).thenAnswer(inv -> inv.getArgument(0));

        storageQuotaService.reconcileCompletedUpload("group-1", 1_500L, 1_500L, NOW);
        assertThat(usage.getReservedBytes()).isEqualTo(2_500L);
        assertThat(usage.getUsedBytes()).isEqualTo(2_500L);
        assertThat(usage.getAssetCount()).isEqualTo(2);

        storageQuotaService.releaseReservation("group-1", 2_500L, NOW);
        assertThat(usage.getReservedBytes()).isZero();
        assertThat(usage.getUsedBytes()).isEqualTo(2_500L);
        assertThat(usage.getAssetCount()).isEqualTo(2);

        // Attempting to release more than currently reserved throws rather than allowing negative reservedBytes.
        assertThatThrownBy(() -> storageQuotaService.releaseReservation("group-1", 1L, NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("underflow");
        assertThat(usage.getReservedBytes()).isZero();

        // Rejects invalid negative arguments and corrupted negative state
        assertThatThrownBy(() -> storageQuotaService.reserveQuota("group-1", 0L, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageQuotaService.releaseReservation("group-1", -5L, NOW))
                .isInstanceOf(IllegalArgumentException.class);

        StorageUsage negativeState = buildUsage("group-neg", 1000L, -1L, 0L, 0);
        when(storageUsageRepository.findByGroupIdForUpdate("group-neg")).thenReturn(Optional.of(negativeState));
        assertThatThrownBy(() -> storageQuotaService.reserveQuota("group-neg", 10L, NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("negative");
    }

    @Test
    void releasesCommittedUsageSafelyWithoutAffectingReservationsOrAllowingNegativeTotals() {
        StorageUsage usage = buildUsage("group-rel", 10_000L, 4_000L, 1_500L, 2);
        when(storageUsageRepository.findByGroupIdForUpdate("group-rel")).thenReturn(Optional.of(usage));
        when(storageUsageRepository.save(any(StorageUsage.class))).thenAnswer(inv -> inv.getArgument(0));

        storageQuotaService.releaseCommittedUsage("group-rel", 2_500L, NOW);
        assertThat(usage.getUsedBytes()).isEqualTo(1_500L);
        assertThat(usage.getAssetCount()).isEqualTo(1);
        assertThat(usage.getReservedBytes()).isEqualTo(1_500L);

        storageQuotaService.releaseCommittedUsage("group-rel", 1_500L, NOW);
        assertThat(usage.getUsedBytes()).isZero();
        assertThat(usage.getAssetCount()).isZero();
        assertThat(usage.getReservedBytes()).isEqualTo(1_500L);

        assertThatThrownBy(() -> storageQuotaService.releaseCommittedUsage("group-rel", 1L, NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("underflow");
        assertThatThrownBy(() -> storageQuotaService.releaseCommittedUsage("group-rel", 0L, NOW))
                .isInstanceOf(IllegalArgumentException.class);

        StorageUsage zeroAssetsButPositiveBytes = buildUsage("group-zero-cnt", 10_000L, 500L, 0L, 0);
        when(storageUsageRepository.findByGroupIdForUpdate("group-zero-cnt"))
                .thenReturn(Optional.of(zeroAssetsButPositiveBytes));
        assertThatThrownBy(() -> storageQuotaService.releaseCommittedUsage("group-zero-cnt", 500L, NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Asset count underflow");
    }

    private StorageUsage buildUsage(
            String groupId, long quotaLimit, long used, long reserved, int assetCount
    ) {
        StorageUsage usage = new StorageUsage();
        usage.setGroupId(groupId);
        usage.setQuotaLimitBytes(quotaLimit);
        usage.setUsedBytes(used);
        usage.setReservedBytes(reserved);
        usage.setAssetCount(assetCount);
        usage.setUpdatedAt(NOW);
        return usage;
    }
}
