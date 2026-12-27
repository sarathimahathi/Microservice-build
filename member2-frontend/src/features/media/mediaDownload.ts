import { describeMediaApiError, isSafeHttpUrl } from '@/features/media/mediaValidation';
import { mediaApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { MediaDownloadResponse } from '@/types/media';

export interface OriginalDownloadResult {
  filename: string;
  sizeBytes: number;
  refreshedExpiredUrl: boolean;
}

export interface DownloadOriginalMediaOptions {
  mediaId: string;
  fallbackFilename?: string;
  cachedDownload?: MediaDownloadResponse | null;
  signal?: AbortSignal;
  getDownloadUrl?: typeof mediaApi.getMediaDownloadUrl;
  fetchImpl?: typeof fetch;
  nowMs?: () => number;
  createObjectUrl?: (blob: Blob) => string;
  revokeObjectUrl?: (url: string) => void;
  triggerBrowserSave?: (blobUrl: string, filename: string) => void;
}

export function isPresignedDownloadExpired(expiresAtIso: string, nowMs = Date.now()): boolean {
  const parsed = Date.parse(expiresAtIso);
  if (!Number.isFinite(parsed)) {
    return true;
  }
  // Treat URLs expiring within the next 2 seconds as expired so binary fetch doesn't race expiry.
  return parsed <= nowMs + 2000;
}

function defaultTriggerBrowserSave(blobUrl: string, filename: string): void {
  const anchor = document.createElement('a');
  anchor.href = blobUrl;
  anchor.download = filename;
  anchor.rel = 'noopener';
  anchor.style.display = 'none';
  document.body.appendChild(anchor);
  try {
    anchor.click();
  } finally {
    document.body.removeChild(anchor);
  }
}

function resolveDownloadFilename(
  responseFilename: string | null | undefined,
  fallbackFilename?: string,
): string {
  const primary = (responseFilename ?? '').trim();
  if (primary) {
    return primary;
  }
  const fallback = (fallbackFilename ?? '').trim();
  return fallback || 'circleup-image';
}

function isExpiredStorageResponse(status: number): boolean {
  return status === 401 || status === 403 || status === 410;
}

/**
 * Fetches original image bytes via Media Service's presigned download endpoint,
 * refreshes expired presigned URLs automatically, triggers a genuine file download
 * with the original filename, and revokes the temporary object URL afterwards.
 */
export async function downloadOriginalMediaFile(
  options: DownloadOriginalMediaOptions,
): Promise<OriginalDownloadResult> {
  const {
    mediaId,
    fallbackFilename,
    cachedDownload = null,
    signal,
    getDownloadUrl = mediaApi.getMediaDownloadUrl,
    fetchImpl = fetch,
    nowMs = () => Date.now(),
    createObjectUrl = (blob) => URL.createObjectURL(blob),
    revokeObjectUrl = (url) => URL.revokeObjectURL(url),
    triggerBrowserSave = defaultTriggerBrowserSave,
  } = options;

  let refreshedExpiredUrl = false;

  const acquireFreshDownloadMeta = async (): Promise<MediaDownloadResponse> => {
    const fresh = await getDownloadUrl(mediaId, { signal });
    if (!isSafeHttpUrl(fresh.downloadUrl)) {
      throw new Error('Returned download URL uses an unsupported protocol.');
    }
    return fresh;
  };

  let downloadMeta: MediaDownloadResponse;
  if (
    cachedDownload &&
    isSafeHttpUrl(cachedDownload.downloadUrl) &&
    !isPresignedDownloadExpired(cachedDownload.expiresAt, nowMs())
  ) {
    downloadMeta = cachedDownload;
  } else {
    if (cachedDownload) {
      refreshedExpiredUrl = true;
    }
    downloadMeta = await acquireFreshDownloadMeta();
  }

  let binaryResponse = await fetchImpl(downloadMeta.downloadUrl, {
    method: 'GET',
    credentials: 'omit',
    signal,
  });

  // If the presigned URL was expired/rejected by storage, request one fresh URL and retry.
  if (!binaryResponse.ok && isExpiredStorageResponse(binaryResponse.status)) {
    refreshedExpiredUrl = true;
    downloadMeta = await acquireFreshDownloadMeta();
    binaryResponse = await fetchImpl(downloadMeta.downloadUrl, {
      method: 'GET',
      credentials: 'omit',
      signal,
    });
  }

  if (!binaryResponse.ok) {
    throw new Error(
      `Storage server rejected original image download (HTTP ${binaryResponse.status}).`,
    );
  }

  const blob = await binaryResponse.blob();
  const filename = resolveDownloadFilename(downloadMeta.originalFilename, fallbackFilename);
  const objectUrl = createObjectUrl(blob);

  try {
    triggerBrowserSave(objectUrl, filename);
  } finally {
    // Allow click dispatch to initiate the browser download before revoking, while still freeing synchronously if non-DOM.
    if (typeof window !== 'undefined' && typeof window.setTimeout === 'function') {
      window.setTimeout(() => {
        revokeObjectUrl(objectUrl);
      }, 1000);
    } else {
      revokeObjectUrl(objectUrl);
    }
  }

  return {
    filename,
    sizeBytes: blob.size || downloadMeta.sizeBytes,
    refreshedExpiredUrl,
  };
}

export function describeDownloadFailure(error: unknown): { title: string; message: string } {
  if (error instanceof ApiClientError) {
    return describeMediaApiError(error);
  }
  if (error instanceof TypeError) {
    return {
      title: 'Download Blocked or Network Unavailable',
      message:
        'Could not fetch original image bytes from private storage. Check connectivity or storage CORS settings.',
    };
  }
  return {
    title: 'Download Failed',
    message: error instanceof Error ? error.message : 'Unable to download the original image.',
  };
}
