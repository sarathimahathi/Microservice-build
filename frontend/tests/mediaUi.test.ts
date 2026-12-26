import assert from 'node:assert/strict';
import test from 'node:test';
import {
  filterMediaGalleryItems,
  pickLightboxPreviewUrl,
  summarizeStorageQuota,
} from '../src/features/media/mediaUiModel';
import type { MediaGalleryItemResponse, StorageUsageResponse } from '../src/types/media';

const GROUP_ID = '11111111-1111-4111-8111-111111111111';

test('filterMediaGalleryItems filters across filename, caption, uploader, type, and ID without inventing records', () => {
  const items: MediaGalleryItemResponse[] = [
    {
      mediaAssetId: '11111111-aaaa-4111-8111-000000000001',
      groupId: GROUP_ID,
      uploadedBy: 'dev-user-alice',
      originalFilename: 'dinner-receipt.png',
      contentType: 'image/png',
      sizeBytes: 2048,
      width: 640,
      height: 480,
      caption: 'Harbor lunch bill',
      createdAt: '2026-12-26T10:00:00.000Z',
      availableThumbnailVariants: ['SMALL', 'MEDIUM'],
    },
    {
      mediaAssetId: '11111111-bbbb-4111-8111-000000000002',
      groupId: GROUP_ID,
      uploadedBy: 'dev-user-bob',
      originalFilename: 'beach.jpg',
      contentType: 'image/jpeg',
      sizeBytes: 4096,
      width: 1200,
      height: 800,
      caption: null,
      createdAt: '2026-12-26T11:00:00.000Z',
      availableThumbnailVariants: ['LARGE'],
    },
  ];

  assert.equal(filterMediaGalleryItems(items, '').length, 2);
  assert.deepEqual(
    filterMediaGalleryItems(items, 'harbor').map((i) => i.mediaAssetId),
    ['11111111-aaaa-4111-8111-000000000001'],
  );
  assert.deepEqual(
    filterMediaGalleryItems(items, 'bob').map((i) => i.mediaAssetId),
    ['11111111-bbbb-4111-8111-000000000002'],
  );
  assert.equal(filterMediaGalleryItems(items, 'nonexistent').length, 0);
});

test('summarizeStorageQuota calculates honest quota warnings and refuses misleading percentages on zero limits', () => {
  const normal: StorageUsageResponse = {
    groupId: GROUP_ID,
    quotaLimitBytes: 1000,
    usedBytes: 200,
    reservedBytes: 50,
    availableBytes: 750,
    usedPercentage: 20,
    assetCount: 1,
    updatedAt: '2026-12-26T12:00:00.000Z',
  };
  assert.equal(summarizeStorageQuota(normal).level, 'normal');
  assert.equal(summarizeStorageQuota(normal).usedPercentLabel, '20.0%');

  const high: StorageUsageResponse = { ...normal, usedBytes: 800, usedPercentage: 80 };
  assert.equal(summarizeStorageQuota(high).level, 'elevated');

  const nearLimit: StorageUsageResponse = { ...normal, usedBytes: 940, usedPercentage: 94 };
  assert.equal(summarizeStorageQuota(nearLimit).level, 'warning');

  const unavailable: StorageUsageResponse = {
    ...normal,
    quotaLimitBytes: 0,
    usedPercentage: Number.NaN,
    availableBytes: Number.NaN,
  };
  const summaryUnavailable = summarizeStorageQuota(unavailable);
  assert.equal(summaryUnavailable.level, 'unavailable');
  assert.equal(summaryUnavailable.usedPercent, null);
  assert.equal(summaryUnavailable.usedPercentLabel, 'N/A');
  assert.equal(summaryUnavailable.limitText, 'Unavailable');
});

test('pickLightboxPreviewUrl prefers LARGE -> MEDIUM -> SMALL safe URLs only', () => {
  const url = pickLightboxPreviewUrl([
    {
      variant: 'SMALL',
      contentType: 'image/webp',
      width: 256,
      height: 256,
      sizeBytes: 100,
      url: 'https://minio.local/small',
      expiresAt: '2026-12-26T12:05:00.000Z',
    },
    {
      variant: 'LARGE',
      contentType: 'image/webp',
      width: 1024,
      height: 1024,
      sizeBytes: 400,
      url: 'https://minio.local/large',
      expiresAt: '2026-12-26T12:05:00.000Z',
    },
    {
      variant: 'MEDIUM',
      contentType: 'image/webp',
      width: 512,
      height: 512,
      sizeBytes: 200,
      url: 'javascript:alert(1)',
      expiresAt: '2026-12-26T12:05:00.000Z',
    },
  ]);

  assert.equal(url, 'https://minio.local/large');
  assert.equal(
    pickLightboxPreviewUrl([
      {
        variant: 'MEDIUM',
        contentType: 'image/webp',
        width: 512,
        height: 512,
        sizeBytes: 200,
        url: 'javascript:alert(1)',
        expiresAt: '2026-12-26T12:05:00.000Z',
      },
    ]),
    null,
  );
});
