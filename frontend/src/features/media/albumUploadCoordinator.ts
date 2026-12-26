import { describeMediaApiError } from '@/features/media/mediaValidation';
import { mediaApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { AlbumResponse, MediaDetailResponse } from '@/types/media';

export interface AlbumSummaryLike {
  albumId: string;
  groupId: string;
  name: string;
  mediaCount?: number;
}

export interface PendingUploadTarget {
  mediaAssetId: string;
  targetAlbumId: string | null;
}

export interface AlbumAssociationFailure {
  mediaAssetId: string;
  title: string;
  message: string;
}

export interface AlbumAssociationResult {
  albumId: string;
  addedAssetIds: string[];
  skippedAssetIds: string[];
  failed: AlbumAssociationFailure[];
}

/**
 * Filters candidate albums strictly to the currently active group.
 */
export function filterAlbumsForGroup<T extends AlbumSummaryLike>(
  albums: readonly T[],
  activeGroupId: string,
): T[] {
  const normalizedGroupId = activeGroupId.trim();
  if (!normalizedGroupId) {
    return [];
  }
  return albums.filter((album) => album.groupId === normalizedGroupId);
}

/**
 * Validates that a selected destination album exists and belongs strictly
 * to the currently active group. Never allows cross-group album selection.
 */
export function validateAlbumDestinationForGroup<T extends AlbumSummaryLike>(
  selectedAlbumId: string | null | undefined,
  groupAlbums: readonly T[],
  activeGroupId: string,
): T | null {
  const targetId = (selectedAlbumId ?? '').trim();
  const normalizedGroupId = activeGroupId.trim();
  if (!targetId || !normalizedGroupId) {
    return null;
  }
  return (
    groupAlbums.find(
      (album) => album.albumId === targetId && album.groupId === normalizedGroupId,
    ) ?? null
  );
}

export function isMediaEligibleForAlbumAssociation(
  detail: Pick<MediaDetailResponse, 'groupId' | 'status' | 'scanStatus'>,
  expectedGroupId: string,
): boolean {
  return (
    detail.groupId === expectedGroupId.trim() &&
    detail.status === 'READY' &&
    detail.scanStatus === 'CLEAN'
  );
}

/**
 * Associates READY + CLEAN media assets with a validated same-group album.
 * - Never associates assets still uploading/processing or rejected/infected.
 * - Skips duplicates already tracked in associatedSet.
 * - Preserves partial batch successes and collects per-asset errors cleanly.
 */
export async function associateReadyAssetsWithAlbum(options: {
  albumId: string;
  groupId: string;
  readyAssetIds: readonly string[];
  associatedSet?: Set<string>;
  signal?: AbortSignal;
  verifyEligibility?: boolean;
  getMediaDetails?: typeof mediaApi.getMediaDetails;
  addMediaToAlbum?: typeof mediaApi.addMediaToAlbum;
}): Promise<AlbumAssociationResult> {
  const {
    albumId,
    groupId,
    readyAssetIds,
    associatedSet = new Set<string>(),
    signal,
    verifyEligibility = false,
    getMediaDetails = mediaApi.getMediaDetails,
    addMediaToAlbum = mediaApi.addMediaToAlbum,
  } = options;

  const addedAssetIds: string[] = [];
  const skippedAssetIds: string[] = [];
  const failed: AlbumAssociationFailure[] = [];

  for (const rawId of readyAssetIds) {
    const mediaAssetId = rawId.trim();
    if (!mediaAssetId || signal?.aborted) {
      continue;
    }
    if (associatedSet.has(mediaAssetId)) {
      skippedAssetIds.push(mediaAssetId);
      continue;
    }

    // Optimistically claim ID before awaiting network requests to avoid duplicate
    // concurrent POST calls (e.g. React StrictMode double effects). Release if retryable error.
    associatedSet.add(mediaAssetId);
    try {
      if (verifyEligibility) {
        const detail = await getMediaDetails(mediaAssetId, { signal });
        if (!isMediaEligibleForAlbumAssociation(detail, groupId)) {
          associatedSet.delete(mediaAssetId);
          failed.push({
            mediaAssetId,
            title: 'Not Ready for Album',
            message: `Photo must be READY & CLEAN in the same group (current: ${detail.status} / ${detail.scanStatus}).`,
          });
          continue;
        }
      }

      await addMediaToAlbum(albumId, { mediaAssetId }, { signal });
      addedAssetIds.push(mediaAssetId);
    } catch (error) {
      if (error instanceof ApiClientError && error.kind === 'aborted') {
        associatedSet.delete(mediaAssetId);
        continue;
      }
      // Backend returns HTTP 409 when asset is already in the album (keep claimed).
      if (error instanceof ApiClientError && error.status === 409) {
        skippedAssetIds.push(mediaAssetId);
        continue;
      }
      associatedSet.delete(mediaAssetId);
      const described = describeMediaApiError(error);
      failed.push({
        mediaAssetId,
        title: described.title,
        message: described.message,
      });
    }
  }

  return {
    albumId,
    addedAssetIds,
    skippedAssetIds,
    failed,
  };
}

/**
 * Resolves representative thumbnail URLs for non-empty group albums by loading
 * each album's first item via existing GET /albums/{albumId} endpoint.
 */
export async function fetchAlbumCoverMediaCandidates(
  albums: readonly AlbumResponse[],
  signal?: AbortSignal,
  getAlbumDetails: typeof mediaApi.getAlbumDetails = mediaApi.getAlbumDetails,
): Promise<Record<string, { mediaAssetId: string; availableThumbnailVariants: AlbumResponse['albumId'] extends never ? never : readonly ('SMALL' | 'MEDIUM' | 'LARGE')[] }>> {
  const nonEmptyAlbums = albums.filter((album) => album.mediaCount > 0);
  if (nonEmptyAlbums.length === 0) {
    return {};
  }

  const results = await Promise.allSettled(
    nonEmptyAlbums.map(async (album) => {
      const detail = await getAlbumDetails(album.albumId, { page: 0, size: 1 }, { signal });
      const firstItem = detail.items[0];
      return { albumId: album.albumId, firstItem };
    }),
  );

  const coverMap: Record<
    string,
    {
      mediaAssetId: string;
      availableThumbnailVariants: readonly ('SMALL' | 'MEDIUM' | 'LARGE')[];
    }
  > = {};

  for (const res of results) {
    if (res.status === 'fulfilled' && res.value.firstItem) {
      coverMap[res.value.albumId] = {
        mediaAssetId: res.value.firstItem.mediaAssetId,
        availableThumbnailVariants: res.value.firstItem.availableThumbnailVariants,
      };
    }
  }

  return coverMap;
}
