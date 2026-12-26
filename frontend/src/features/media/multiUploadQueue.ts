import { mediaApi } from '@/services/api';
import type {
  CompleteUploadResponse,
  MediaStatus,
  ScanStatus,
  UploadIntentResponse,
} from '@/types/media';
import {
  describeMediaApiError,
  validateCaptionInput,
  validateUploadSelection,
} from '@/features/media/mediaValidation';
import {
  PresignedUploadError,
  uploadFileToPresignedTarget,
} from '@/features/media/presignedUpload';

export type QueuedPhotoStatus =
  | 'queued'
  | 'invalid'
  | 'initiating'
  | 'uploading'
  | 'completing'
  | 'scanning'
  | 'ready'
  | 'rejected'
  | 'error';

export interface QueuedPhotoItem {
  id: string;
  file: File;
  caption: string;
  validationError: string | null;
  status: QueuedPhotoStatus;
  progressPct: number;
  intent?: UploadIntentResponse;
  completion?: CompleteUploadResponse;
  liveMediaStatus?: MediaStatus;
  liveScanStatus?: ScanStatus;
  errorTitle?: string;
  errorMessage?: string;
  canRetryCompletion?: boolean;
}

export interface UploadBatchSummary {
  total: number;
  validCount: number;
  invalidCount: number;
  queuedCount: number;
  activeCount: number;
  completedCount: number;
  scanningCount: number;
  readyCount: number;
  failedCount: number;
  overallProgressPct: number;
}

export function createQueuedPhotoItems(
  groupId: string,
  files: readonly File[],
): QueuedPhotoItem[] {
  return files.map((file, index) => {
    const check = validateUploadSelection(
      groupId,
      {
        name: file.name,
        size: file.size,
        type: file.type,
      },
      '',
    );
    const validationError = check.errors.file ?? check.errors.groupId ?? null;
    const id =
      typeof globalThis.crypto?.randomUUID === 'function'
        ? globalThis.crypto.randomUUID()
        : `photo-${Date.now()}-${index}-${Math.random().toString(36).slice(2, 8)}`;

    return {
      id,
      file,
      caption: '',
      validationError,
      status: validationError ? 'invalid' : 'queued',
      progressPct: 0,
    };
  });
}

export function getItemProgressWeight(item: QueuedPhotoItem): number {
  switch (item.status) {
    case 'queued':
    case 'invalid':
      return 0;
    case 'initiating':
      return 10;
    case 'uploading':
      return 10 + Math.round(item.progressPct * 0.75);
    case 'completing':
      return 90;
    case 'scanning':
    case 'ready':
    case 'rejected':
      return 100;
    case 'error':
      return item.canRetryCompletion ? 85 : 0;
  }
}

export function summarizeUploadBatch(items: readonly QueuedPhotoItem[]): UploadBatchSummary {
  const total = items.length;
  const invalidCount = items.filter((i) => i.status === 'invalid').length;
  const validCount = total - invalidCount;
  const queuedCount = items.filter((i) => i.status === 'queued').length;
  const activeCount = items.filter(
    (i) => i.status === 'initiating' || i.status === 'uploading' || i.status === 'completing',
  ).length;
  const scanningCount = items.filter((i) => i.status === 'scanning').length;
  const readyCount = items.filter((i) => i.status === 'ready').length;
  const completedCount = scanningCount + readyCount;
  const failedCount = items.filter((i) => i.status === 'error' || i.status === 'rejected').length;

  const progressPool = items.filter((i) => i.status !== 'invalid');
  const overallProgressPct =
    progressPool.length === 0
      ? 0
      : Math.round(
          progressPool.reduce((acc, item) => acc + getItemProgressWeight(item), 0) /
            progressPool.length,
        );

  return {
    total,
    validCount,
    invalidCount,
    queuedCount,
    activeCount,
    completedCount,
    scanningCount,
    readyCount,
    failedCount,
    overallProgressPct,
  };
}

export function isCompletionTerminalReady(completion: CompleteUploadResponse): boolean {
  return completion.mediaStatus === 'READY' && completion.scanStatus === 'CLEAN';
}

export function isCompletionRejected(
  mediaStatus?: MediaStatus,
  scanStatus?: ScanStatus,
): boolean {
  return (
    mediaStatus === 'REJECTED' ||
    scanStatus === 'INFECTED' ||
    scanStatus === 'FAILED'
  );
}

export async function executeQueuedPhotoUpload(params: {
  groupId: string;
  item: QueuedPhotoItem;
  signal: AbortSignal;
  onPatch: (patch: Partial<QueuedPhotoItem>) => void;
}): Promise<CompleteUploadResponse | null> {
  const { groupId, item, signal, onPatch } = params;

  const captionCheck = validateCaptionInput(item.caption);
  if (captionCheck.error) {
    onPatch({
      status: 'error',
      errorTitle: 'Invalid Caption',
      errorMessage: captionCheck.error,
      canRetryCompletion: false,
    });
    return null;
  }

  let currentIntent = item.intent;

  try {
    if (!item.canRetryCompletion || !currentIntent) {
      const validation = validateUploadSelection(
        groupId,
        {
          name: item.file.name,
          size: item.file.size,
          type: item.file.type,
        },
        item.caption,
      );
      if (!validation.value) {
        const message =
          validation.errors.file ??
          validation.errors.caption ??
          validation.errors.groupId ??
          'Invalid media file.';
        onPatch({
          status: 'error',
          errorTitle: 'File Validation Failed',
          errorMessage: message,
          canRetryCompletion: false,
        });
        return null;
      }

      onPatch({
        status: 'initiating',
        progressPct: 0,
        errorTitle: undefined,
        errorMessage: undefined,
        canRetryCompletion: false,
      });

      currentIntent = await mediaApi.initiateUpload(groupId, validation.value, { signal });
      if (signal.aborted) {
        return null;
      }

      onPatch({
        status: 'uploading',
        intent: currentIntent,
        progressPct: 0,
      });

      await uploadFileToPresignedTarget({
        intent: currentIntent,
        file: item.file,
        signal,
        onProgress: (pct) => {
          if (!signal.aborted) {
            onPatch({ progressPct: pct });
          }
        },
      });
      if (signal.aborted) {
        return null;
      }
    }

    onPatch({
      status: 'completing',
      intent: currentIntent,
      errorTitle: undefined,
      errorMessage: undefined,
    });

    const completion = await mediaApi.completeUpload(
      currentIntent.mediaAssetId,
      { uploadSessionId: currentIntent.uploadSessionId },
      { signal },
    );
    if (signal.aborted) {
      return null;
    }

    const nextStatus: QueuedPhotoStatus = isCompletionRejected(
      completion.mediaStatus,
      completion.scanStatus,
    )
      ? 'rejected'
      : isCompletionTerminalReady(completion)
        ? 'ready'
        : 'scanning';

    onPatch({
      status: nextStatus,
      intent: currentIntent,
      completion,
      liveMediaStatus: completion.mediaStatus,
      liveScanStatus: completion.scanStatus,
      progressPct: 100,
      canRetryCompletion: false,
    });
    return completion;
  } catch (error) {
    if (signal.aborted) {
      return null;
    }
    if (error instanceof PresignedUploadError) {
      onPatch({
        status: 'error',
        intent: currentIntent,
        errorTitle:
          error.code === 'expired'
            ? 'Upload Session Expired'
            : 'Direct Object Upload Failed',
        errorMessage: error.message,
        canRetryCompletion: false,
      });
      return null;
    }

    const described = describeMediaApiError(error);
    onPatch({
      status: 'error',
      intent: currentIntent,
      errorTitle: described.title,
      errorMessage: described.message,
      canRetryCompletion: Boolean(currentIntent && item.progressPct >= 95),
    });
    return null;
  }
}
