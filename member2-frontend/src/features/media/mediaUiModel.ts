import { formatBytes, isSafeHttpUrl } from './mediaValidation';
import type {
  MediaGalleryItemResponse,
  MediaThumbnailItemResponse,
  StorageUsageResponse,
} from '../../types/media';

export type QuotaHealthLevel = 'normal' | 'elevated' | 'warning' | 'unavailable';

export interface StorageQuotaSummary {
  level: QuotaHealthLevel;
  badgeLabel: string;
  usedPercent: number | null;
  usedPercentLabel: string;
  usedText: string;
  reservedText: string;
  availableText: string;
  limitText: string;
}

const PREVIEW_VARIANT_ORDER: Record<MediaThumbnailItemResponse['variant'], number> = {
  LARGE: 0,
  MEDIUM: 1,
  SMALL: 2,
};

/**
 * Filters a loaded page of verified media items across real available fields only.
 */
export function filterMediaGalleryItems(
  items: readonly MediaGalleryItemResponse[],
  rawQuery: string,
): MediaGalleryItemResponse[] {
  const query = rawQuery.trim().toLowerCase();
  if (!query) {
    return items.slice();
  }
  return items.filter(
    (item) =>
      item.originalFilename.toLowerCase().includes(query) ||
      (item.caption ?? '').toLowerCase().includes(query) ||
      item.uploadedBy.toLowerCase().includes(query) ||
      item.contentType.toLowerCase().includes(query) ||
      item.mediaAssetId.toLowerCase().includes(query),
  );
}

/**
 * Summarizes group storage usage without inventing percentages when limits are unavailable.
 */
export function summarizeStorageQuota(usage: StorageUsageResponse): StorageQuotaSummary {
  const hasValidLimit =
    Number.isFinite(usage.quotaLimitBytes) && usage.quotaLimitBytes > 0;
  const hasValidUsedPct =
    hasValidLimit &&
    Number.isFinite(usage.usedPercentage) &&
    usage.usedPercentage >= 0;

  let usedPercent: number | null = null;
  if (hasValidUsedPct) {
    usedPercent = Math.min(100, Math.max(0, usage.usedPercentage));
  } else if (
    hasValidLimit &&
    Number.isFinite(usage.usedBytes) &&
    usage.usedBytes >= 0
  ) {
    usedPercent = Math.min(100, Math.max(0, (usage.usedBytes / usage.quotaLimitBytes) * 100));
  }

  if (usedPercent === null) {
    return {
      level: 'unavailable',
      badgeLabel: 'Limit Unavailable',
      usedPercent: null,
      usedPercentLabel: 'N/A',
      usedText: formatBytes(usage.usedBytes),
      reservedText: formatBytes(usage.reservedBytes),
      availableText: Number.isFinite(usage.availableBytes) ? formatBytes(usage.availableBytes) : 'Unavailable',
      limitText: 'Unavailable',
    };
  }

  let level: QuotaHealthLevel = 'normal';
  let badgeLabel = `${usedPercent.toFixed(1)}% Used`;
  if (usedPercent >= 90) {
    level = 'warning';
    badgeLabel = `Near Limit (${usedPercent.toFixed(1)}%)`;
  } else if (usedPercent >= 75) {
    level = 'elevated';
    badgeLabel = `High Usage (${usedPercent.toFixed(1)}%)`;
  }

  return {
    level,
    badgeLabel,
    usedPercent,
    usedPercentLabel: `${usedPercent.toFixed(1)}%`,
    usedText: formatBytes(usage.usedBytes),
    reservedText: formatBytes(usage.reservedBytes),
    availableText: formatBytes(usage.availableBytes),
    limitText: formatBytes(usage.quotaLimitBytes),
  };
}

/**
 * Picks the highest-resolution safe presigned thumbnail URL for lightbox previews.
 */
export function pickLightboxPreviewUrl(
  thumbnails: readonly MediaThumbnailItemResponse[],
): string | null {
  const sorted = thumbnails
    .filter((item) => isSafeHttpUrl(item.url))
    .slice()
    .sort(
      (a, b) =>
        (PREVIEW_VARIANT_ORDER[a.variant] ?? 99) - (PREVIEW_VARIANT_ORDER[b.variant] ?? 99),
    );
  return sorted[0]?.url ?? null;
}
