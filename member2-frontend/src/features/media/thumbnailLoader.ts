import { pickPreferredThumbnailUrl } from './mediaValidation';
import { mediaApi } from '../../services/api';
import type { ThumbnailVariant } from '../../types/media';

export interface ThumbnailCandidate {
  mediaAssetId: string;
  availableThumbnailVariants: readonly ThumbnailVariant[];
}

/**
 * Fetches short-lived presigned thumbnail URLs only for items that declare available variants.
 */
export async function fetchPreferredThumbnailMap(
  items: readonly ThumbnailCandidate[],
  signal?: AbortSignal,
  getThumbnails: typeof mediaApi.getMediaThumbnails = mediaApi.getMediaThumbnails,
): Promise<Record<string, string>> {
  const candidates = items.filter((item) => item.availableThumbnailVariants.length > 0);
  if (candidates.length === 0) {
    return {};
  }

  const results = await Promise.allSettled(
    candidates.map(async (item) => {
      const response = await getThumbnails(item.mediaAssetId, { signal });
      return {
        mediaAssetId: item.mediaAssetId,
        preferredUrl: pickPreferredThumbnailUrl(response.thumbnails),
      };
    }),
  );

  const resolvedMap: Record<string, string> = {};
  for (const result of results) {
    if (result.status === 'fulfilled' && result.value.preferredUrl) {
      resolvedMap[result.value.mediaAssetId] = result.value.preferredUrl;
    }
  }
  return resolvedMap;
}
