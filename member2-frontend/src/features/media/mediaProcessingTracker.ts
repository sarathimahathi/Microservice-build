import { describeMediaApiError, isSafeHttpUrl } from '@/features/media/mediaValidation';
import { mediaApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { MediaDetailResponse } from '@/types/media';

export type MediaPollOutcome = 'ready' | 'processing' | 'rejected' | 'error' | 'timeout';

export interface MediaPollUpdate {
  mediaAssetId: string;
  outcome: MediaPollOutcome;
  detail?: MediaDetailResponse;
  errorTitle?: string;
  errorMessage?: string;
}

export interface WatchMediaProcessingOptions {
  mediaAssetIds: readonly string[];
  signal: AbortSignal;
  initialDelayMs?: number;
  intervalMs?: number;
  maxAttempts?: number;
  getMediaDetails?: typeof mediaApi.getMediaDetails;
  onItemUpdate?: (update: MediaPollUpdate) => void;
  onReadyAssets?: (newlyReadyAssetIds: string[]) => void;
  onTimeout?: (remainingAssetIds: string[]) => void;
}

/**
 * Classifies a backend MediaDetailResponse into a terminal success ('ready'),
 * non-terminal in-progress state ('processing'), or terminal rejection ('rejected').
 */
export function classifyMediaPollResponse(detail: MediaDetailResponse): {
  outcome: 'ready' | 'processing' | 'rejected';
  errorTitle?: string;
  errorMessage?: string;
} {
  if (detail.status === 'READY' && detail.scanStatus === 'CLEAN') {
    return { outcome: 'ready' };
  }

  if (
    detail.status === 'REJECTED' ||
    detail.status === 'DELETED' ||
    detail.status === 'MODERATED_REMOVED' ||
    detail.status === 'EXPIRED' ||
    detail.scanStatus === 'INFECTED' ||
    detail.scanStatus === 'FAILED'
  ) {
    return {
      outcome: 'rejected',
      errorTitle:
        detail.scanStatus === 'INFECTED'
          ? 'Malware Scan Rejected File'
          : 'Media Processing Failed',
      errorMessage:
        detail.scanStatus === 'INFECTED'
          ? `"${detail.originalFilename}" failed ClamAV security scanning.`
          : `"${detail.originalFilename}" could not be processed (${detail.status} · Scan: ${detail.scanStatus}).`,
    };
  }

  return { outcome: 'processing' };
}

/**
 * Determines whether a polling failure indicates the backend is still processing
 * the asset (Media Service hides assets with HTTP 404 until worker completion).
 */
export function isTemporaryProcessingError(error: unknown): boolean {
  if (!(error instanceof ApiClientError)) {
    return false;
  }
  return error.status === 404;
}

/**
 * Determines whether an error is terminal (authentication/authorization denial).
 */
export function isTerminalPollError(error: unknown): boolean {
  if (!(error instanceof ApiClientError)) {
    return false;
  }
  return error.status === 401 || error.status === 403;
}

function waitWithAbort(ms: number, signal: AbortSignal): Promise<boolean> {
  if (signal.aborted) {
    return Promise.resolve(false);
  }
  if (ms <= 0) {
    return Promise.resolve(true);
  }
  return new Promise((resolve) => {
    const timer = window.setTimeout(() => {
      signal.removeEventListener('abort', onAbort);
      resolve(true);
    }, ms);
    const onAbort = () => {
      window.clearTimeout(timer);
      resolve(false);
    };
    signal.addEventListener('abort', onAbort, { once: true });
  });
}

/**
 * Polls Media Service safely for one or more uploaded assets until all reach READY,
 * terminal failure/rejection, abort cancellation, or maxAttempts timeout.
 * Fires onReadyAssets at most once per asset and batches same-tick READY completions
 * to prevent duplicate gallery reloads.
 */
export async function watchMediaProcessingBatch(
  options: WatchMediaProcessingOptions,
): Promise<void> {
  const {
    mediaAssetIds,
    signal,
    initialDelayMs = 1000,
    intervalMs = 1400,
    maxAttempts = 18,
    getMediaDetails = mediaApi.getMediaDetails,
    onItemUpdate,
    onReadyAssets,
    onTimeout,
  } = options;

  const uniquePending = new Set(
    mediaAssetIds.map((id) => id.trim()).filter(Boolean),
  );
  const notifiedReady = new Set<string>();

  if (uniquePending.size === 0 || signal.aborted) {
    return;
  }

  let delay = initialDelayMs;

  for (let attempt = 1; attempt <= maxAttempts; attempt += 1) {
    const shouldContinue = await waitWithAbort(delay, signal);
    if (!shouldContinue || signal.aborted || uniquePending.size === 0) {
      return;
    }

    const batchIds = Array.from(uniquePending);
    const newlyReadyInTick: string[] = [];

    await Promise.allSettled(
      batchIds.map(async (assetId) => {
        if (signal.aborted) {
          return;
        }
        try {
          const detail = await getMediaDetails(assetId, { signal });
          if (signal.aborted) {
            return;
          }
          const classified = classifyMediaPollResponse(detail);
          onItemUpdate?.({
            mediaAssetId: assetId,
            outcome: classified.outcome,
            detail,
            errorTitle: classified.errorTitle,
            errorMessage: classified.errorMessage,
          });

          if (classified.outcome === 'ready') {
            uniquePending.delete(assetId);
            if (!notifiedReady.has(assetId)) {
              notifiedReady.add(assetId);
              newlyReadyInTick.push(assetId);
            }
          } else if (classified.outcome === 'rejected') {
            uniquePending.delete(assetId);
          }
        } catch (error) {
          if (signal.aborted) {
            return;
          }
          if (error instanceof ApiClientError && error.kind === 'aborted') {
            return;
          }
          if (isTemporaryProcessingError(error)) {
            onItemUpdate?.({
              mediaAssetId: assetId,
              outcome: 'processing',
            });
            return;
          }
          const described = describeMediaApiError(error);
          if (isTerminalPollError(error)) {
            uniquePending.delete(assetId);
            onItemUpdate?.({
              mediaAssetId: assetId,
              outcome: 'error',
              errorTitle: described.title,
              errorMessage: described.message,
            });
          } else {
            onItemUpdate?.({
              mediaAssetId: assetId,
              outcome: 'processing',
            });
          }
        }
      }),
    );

    if (signal.aborted) {
      return;
    }

    if (newlyReadyInTick.length > 0) {
      onReadyAssets?.(newlyReadyInTick);
    }

    if (uniquePending.size === 0) {
      return;
    }

    delay = intervalMs;
  }

  if (!signal.aborted && uniquePending.size > 0) {
    const remaining = Array.from(uniquePending);
    for (const assetId of remaining) {
      onItemUpdate?.({
        mediaAssetId: assetId,
        outcome: 'timeout',
        errorTitle: 'Processing Still In Progress',
        errorMessage: 'Image validation is taking longer than expected. Click Refresh to check the gallery.',
      });
    }
    onTimeout?.(remaining);
  }
}

export function isValidPresignedUrl(url: string): boolean {
  return isSafeHttpUrl(url);
}
