import { isSafeHttpUrl } from './mediaValidation';
import type { UploadIntentResponse } from '../../types/media';

export type PresignedUploadErrorCode =
  | 'invalid_url'
  | 'unsupported_method'
  | 'expired'
  | 'storage_error'
  | 'network'
  | 'aborted';

export class PresignedUploadError extends Error {
  readonly code: PresignedUploadErrorCode;
  readonly status?: number;

  constructor(message: string, code: PresignedUploadErrorCode, status?: number) {
    super(message);
    this.name = 'PresignedUploadError';
    this.code = code;
    this.status = status;
  }
}

/**
 * Checks whether a presigned upload intent is already expired or within a 5-second safety window.
 */
export function isUploadIntentExpired(
  expiresAt: string,
  nowMs: number = Date.now(),
  safetyBufferMs: number = 5000,
): boolean {
  const parsed = Date.parse(expiresAt);
  if (Number.isNaN(parsed)) {
    return true;
  }
  return parsed - safetyBufferMs <= nowMs;
}

/**
 * Constructs multipart form data with exact signed MinIO policy fields before appending the file last.
 */
export function buildPresignedPostFormData(
  formFields: Record<string, string>,
  file: Blob,
  filename?: string,
): FormData {
  const formData = new FormData();
  for (const [key, value] of Object.entries(formFields)) {
    if (key.toLowerCase() === 'file') {
      continue;
    }
    formData.append(key, value);
  }
  if (filename) {
    formData.append('file', file, filename);
  } else {
    formData.append('file', file);
  }
  return formData;
}

function extractStorageErrorMessage(responseText: string): string | null {
  const trimmed = responseText.trim();
  if (!trimmed) {
    return null;
  }
  const xmlMessageMatch = trimmed.match(/<Message>([^<]+)<\/Message>/i);
  if (xmlMessageMatch?.[1]) {
    return xmlMessageMatch[1].trim();
  }
  const xmlCodeMatch = trimmed.match(/<Code>([^<]+)<\/Code>/i);
  if (xmlCodeMatch?.[1]) {
    return xmlCodeMatch[1].trim();
  }
  return trimmed.length > 200 ? `${trimmed.slice(0, 200)}...` : trimmed;
}

function buildStorageRejectionError(status: number, responseText: string): PresignedUploadError {
  const detail = extractStorageErrorMessage(responseText);
  if (status === 403 && detail?.toLowerCase().includes('expired')) {
    return new PresignedUploadError(
      `Presigned upload policy expired (${detail}). Request a fresh upload session.`,
      'expired',
      status,
    );
  }
  return new PresignedUploadError(
    detail
      ? `Direct storage upload rejected (HTTP ${status}): ${detail}`
      : `Direct storage upload failed with HTTP ${status}.`,
    'storage_error',
    status,
  );
}

function uploadViaXhrWithProgress(params: {
  url: string;
  method: 'POST' | 'PUT';
  body: FormData | File;
  signal?: AbortSignal;
  onProgress: (percent: number) => void;
}): Promise<void> {
  const { url, method, body, signal, onProgress } = params;

  return new Promise<void>((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open(method, url, true);
    // Do NOT attach Authorization or custom gateway headers to presigned storage requests.

    const handleAbort = () => {
      xhr.abort();
    };

    if (signal) {
      if (signal.aborted) {
        reject(new PresignedUploadError('Presigned upload was cancelled.', 'aborted'));
        return;
      }
      signal.addEventListener('abort', handleAbort, { once: true });
    }

    const cleanup = () => {
      if (signal) {
        signal.removeEventListener('abort', handleAbort);
      }
    };

    xhr.upload.addEventListener('progress', (event) => {
      if (event.lengthComputable && event.total > 0) {
        const pct = Math.min(100, Math.max(0, Math.round((event.loaded / event.total) * 100)));
        onProgress(pct);
      }
    });

    xhr.addEventListener('load', () => {
      cleanup();
      if (xhr.status >= 200 && xhr.status < 300) {
        onProgress(100);
        resolve();
        return;
      }
      reject(buildStorageRejectionError(xhr.status, xhr.responseText ?? ''));
    });

    xhr.addEventListener('abort', () => {
      cleanup();
      reject(new PresignedUploadError('Presigned upload was cancelled.', 'aborted'));
    });

    xhr.addEventListener('error', () => {
      cleanup();
      reject(
        new PresignedUploadError(
          'Unable to reach private object storage for direct presigned upload.',
          'network',
        ),
      );
    });

    xhr.send(body);
  });
}

/**
 * Uploads directly to the backend-supplied presigned storage target without forwarding
 * any APISIX Authorization bearer token or internal gateway headers.
 */
export async function uploadFileToPresignedTarget(params: {
  intent: UploadIntentResponse;
  file: File;
  fetchImpl?: typeof fetch;
  signal?: AbortSignal;
  nowMs?: number;
  onProgress?: (percent: number) => void;
}): Promise<void> {
  const { intent, file, fetchImpl, signal, nowMs, onProgress } = params;

  if (!isSafeHttpUrl(intent.uploadUrl)) {
    throw new PresignedUploadError(
      'Media Service returned an invalid presigned upload URL.',
      'invalid_url',
    );
  }

  if (isUploadIntentExpired(intent.expiresAt, nowMs)) {
    throw new PresignedUploadError(
      'The presigned upload URL expired before upload started. Initiate a new upload session.',
      'expired',
    );
  }

  const method = (intent.uploadMethod || 'POST').trim().toUpperCase();
  if (method !== 'POST' && method !== 'PUT') {
    throw new PresignedUploadError(
      `Unsupported presigned upload method '${method}'. Expected POST.`,
      'unsupported_method',
    );
  }

  const body =
    method === 'POST'
      ? buildPresignedPostFormData(intent.formFields ?? {}, file, file.name)
      : file;

  if (!fetchImpl && onProgress && typeof XMLHttpRequest !== 'undefined') {
    await uploadViaXhrWithProgress({
      url: intent.uploadUrl,
      method,
      body,
      signal,
      onProgress,
    });
    return;
  }

  const runner = fetchImpl ?? fetch;
  let response: Response;
  try {
    response = await runner(intent.uploadUrl, {
      method,
      body,
      signal,
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw new PresignedUploadError('Presigned upload was cancelled.', 'aborted');
    }
    if (error instanceof Error && error.name === 'AbortError') {
      throw new PresignedUploadError('Presigned upload was cancelled.', 'aborted');
    }
    throw new PresignedUploadError(
      'Unable to reach private object storage for direct presigned upload.',
      'network',
    );
  }

  if (!response.ok) {
    let text = '';
    try {
      text = await response.text();
    } catch {
      text = '';
    }
    throw buildStorageRejectionError(response.status, text);
  }

  onProgress?.(100);
}
