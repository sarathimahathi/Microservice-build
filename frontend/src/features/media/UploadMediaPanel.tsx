import {
  useCallback,
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
  type ChangeEvent,
  type DragEvent,
  type FormEvent,
} from 'react';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { useToast } from '@/components/ui/ToastContext';
import {
  associateReadyAssetsWithAlbum,
  filterAlbumsForGroup,
  validateAlbumDestinationForGroup,
  type AlbumSummaryLike,
  type PendingUploadTarget,
} from '@/features/media/albumUploadCoordinator';
import { watchMediaProcessingBatch } from '@/features/media/mediaProcessingTracker';
import {
  formatBytes,
  getMediaStatusBadgeTone,
  getScanStatusBadgeTone,
  MAX_MEDIA_CAPTION_LENGTH,
} from '@/features/media/mediaValidation';
import {
  createQueuedPhotoItems,
  executeQueuedPhotoUpload,
  summarizeUploadBatch,
  type QueuedPhotoItem,
} from '@/features/media/multiUploadQueue';
import type { CompleteUploadResponse } from '@/types/media';
import { cn } from '@/utils/cn';

type AlbumLinkStatus = { state: 'added' } | { state: 'error'; message: string };

interface UploadMediaPanelProps {
  groupId: string;
  embeddedInDialog?: boolean;
  groupAlbums?: readonly AlbumSummaryLike[];
  defaultAlbumId?: string;
  lockAlbumDestination?: boolean;
  onUploadCompleted: (result: CompleteUploadResponse) => void;
  onAssetReady?: (readyMediaAssetIds: string[]) => void;
  onAlbumAssociationComplete?: (summary: {
    albumId: string;
    addedAssetIds: string[];
    failedCount: number;
  }) => void;
  onPendingHandoff?: (pendingTargets: PendingUploadTarget[]) => void;
  onBatchFinished?: (completedCount: number) => void;
  onCancelPanel?: () => void;
}

const MAX_BATCH_FILES = 12;

export function UploadMediaPanel({
  groupId,
  embeddedInDialog = false,
  groupAlbums = [],
  defaultAlbumId = '',
  lockAlbumDestination = false,
  onUploadCompleted,
  onAssetReady,
  onAlbumAssociationComplete,
  onPendingHandoff,
  onBatchFinished,
  onCancelPanel,
}: UploadMediaPanelProps) {
  const fileInputId = useId();
  const albumSelectId = useId();
  const batchCaptionId = useId();
  const fileInputRef = useRef<HTMLInputElement>(null);
  const abortControllerRef = useRef<AbortController | null>(null);
  const assocAbortControllerRef = useRef<AbortController | null>(null);
  const inFlightRef = useRef(false);
  const previewUrlMapRef = useRef<Map<string, string>>(new Map());
  const associatedAssetIdsRef = useRef<Set<string>>(new Set());

  const onAssetReadyRef = useRef(onAssetReady);
  const onAlbumAssocRef = useRef(onAlbumAssociationComplete);
  const onUploadCompletedRef = useRef(onUploadCompleted);
  const onPendingHandoffRef = useRef(onPendingHandoff);
  const onBatchFinishedRef = useRef(onBatchFinished);

  onAssetReadyRef.current = onAssetReady;
  onAlbumAssocRef.current = onAlbumAssociationComplete;
  onUploadCompletedRef.current = onUploadCompleted;
  onPendingHandoffRef.current = onPendingHandoff;
  onBatchFinishedRef.current = onBatchFinished;

  const { pushToast } = useToast();

  const validGroupAlbums = useMemo(
    () => filterAlbumsForGroup(groupAlbums, groupId),
    [groupAlbums, groupId],
  );

  const [selectedAlbumId, setSelectedAlbumId] = useState<string>(defaultAlbumId);

  // Reset album destination only when group or explicit defaultAlbumId changes,
  // preserving the user's dropdown selection while parent gallery data refreshes.
  useEffect(() => {
    setSelectedAlbumId(defaultAlbumId);
  }, [groupId, defaultAlbumId]);

  useEffect(() => {
    const assocController = new AbortController();
    assocAbortControllerRef.current = assocController;
    return () => {
      assocController.abort();
    };
  }, []);

  const validatedTargetAlbum = useMemo(
    () => validateAlbumDestinationForGroup(selectedAlbumId, validGroupAlbums, groupId),
    [selectedAlbumId, validGroupAlbums, groupId],
  );

  const targetAlbumRef = useRef(validatedTargetAlbum);
  targetAlbumRef.current = validatedTargetAlbum;

  const [queue, setQueue] = useState<QueuedPhotoItem[]>([]);
  const [previewUrls, setPreviewUrls] = useState<Record<string, string>>({});
  const [albumLinkByAssetId, setAlbumLinkByAssetId] = useState<Record<string, AlbumLinkStatus>>(
    {},
  );
  const [sharedCaption, setSharedCaption] = useState('');
  const [isDragging, setIsDragging] = useState(false);
  const [isProcessingBatch, setIsProcessingBatch] = useState(false);
  const [batchNotice, setBatchNotice] = useState<string | null>(null);

  // Maintain object URLs strictly synced with active queued items.
  useEffect(() => {
    if (typeof URL.createObjectURL !== 'function') {
      return;
    }
    const activeIds = new Set(queue.map((item) => item.id));
    let changed = false;

    for (const [id, url] of previewUrlMapRef.current.entries()) {
      if (!activeIds.has(id)) {
        URL.revokeObjectURL(url);
        previewUrlMapRef.current.delete(id);
        changed = true;
      }
    }

    for (const item of queue) {
      if (!previewUrlMapRef.current.has(item.id)) {
        previewUrlMapRef.current.set(item.id, URL.createObjectURL(item.file));
        changed = true;
      }
    }

    if (changed) {
      setPreviewUrls(Object.fromEntries(previewUrlMapRef.current.entries()));
    }
  }, [queue]);

  useEffect(() => {
    const map = previewUrlMapRef.current;
    return () => {
      for (const url of map.values()) {
        URL.revokeObjectURL(url);
      }
      map.clear();
    };
  }, []);

  const handleReadyBatchSideEffects = useCallback(
    async (readyAssetIds: string[], signal?: AbortSignal) => {
      if (readyAssetIds.length === 0) {
        return;
      }
      onAssetReadyRef.current?.(readyAssetIds);

      const destinationAlbum = targetAlbumRef.current;
      if (!destinationAlbum) {
        return;
      }

      const result = await associateReadyAssetsWithAlbum({
        albumId: destinationAlbum.albumId,
        groupId,
        readyAssetIds,
        associatedSet: associatedAssetIdsRef.current,
        signal,
      });

      if (signal?.aborted) {
        return;
      }

      setAlbumLinkByAssetId((prev) => {
        const next = { ...prev };
        for (const id of result.addedAssetIds) {
          next[id] = { state: 'added' };
        }
        for (const failure of result.failed) {
          next[failure.mediaAssetId] = { state: 'error', message: failure.message };
        }
        return next;
      });

      if (result.addedAssetIds.length > 0 || result.failed.length > 0) {
        onAlbumAssocRef.current?.({
          albumId: destinationAlbum.albumId,
          addedAssetIds: result.addedAssetIds,
          failedCount: result.failed.length,
        });
      }

      if (result.addedAssetIds.length > 0) {
        pushToast({
          tone: result.failed.length > 0 ? 'warning' : 'success',
          title:
            result.failed.length > 0 ? 'Partially Added to Album' : 'Added to Album',
          message: `${result.addedAssetIds.length} photo${result.addedAssetIds.length === 1 ? '' : 's'} added to "${destinationAlbum.name}".`,
        });
      } else if (result.failed.length > 0) {
        pushToast({
          tone: 'danger',
          title: 'Album Association Failed',
          message: result.failed[0]?.message ?? `Could not add photos to "${destinationAlbum.name}".`,
        });
      }
    },
    [groupId, pushToast],
  );

  // Poll backend ClamAV / thumbnail readiness for any uploaded items in 'scanning' state.
  const scanningAssetIds = useMemo(
    () =>
      queue
        .filter((item) => item.status === 'scanning' && item.completion?.mediaAssetId)
        .map((item) => item.completion!.mediaAssetId),
    [queue],
  );

  const scanningAssetIdsRef = useRef<string[]>(scanningAssetIds);
  scanningAssetIdsRef.current = scanningAssetIds;

  // Hand off any still-scanning assets + validated destination album on unmount.
  useEffect(() => {
    return () => {
      const remaining = scanningAssetIdsRef.current;
      if (remaining.length > 0) {
        const albumId = targetAlbumRef.current?.albumId ?? null;
        onPendingHandoffRef.current?.(
          remaining.map((mediaAssetId) => ({
            mediaAssetId,
            targetAlbumId: albumId,
          })),
        );
      }
    };
  }, []);

  const scanningKey = scanningAssetIds.join(',');

  useEffect(() => {
    if (!scanningKey) {
      return;
    }
    const ids = scanningKey.split(',').filter(Boolean);
    const controller = new AbortController();

    void watchMediaProcessingBatch({
      mediaAssetIds: ids,
      signal: controller.signal,
      initialDelayMs: 1000,
      intervalMs: 1400,
      maxAttempts: 20,
      onItemUpdate: (update) => {
        setQueue((prev) =>
          prev.map((item) => {
            if (item.completion?.mediaAssetId !== update.mediaAssetId) {
              return item;
            }
            if (update.outcome === 'ready' && update.detail) {
              return {
                ...item,
                status: 'ready',
                liveMediaStatus: update.detail.status,
                liveScanStatus: update.detail.scanStatus,
                errorTitle: undefined,
                errorMessage: undefined,
              };
            }
            if (update.outcome === 'rejected') {
              return {
                ...item,
                status: 'rejected',
                liveMediaStatus: update.detail?.status,
                liveScanStatus: update.detail?.scanStatus,
                errorTitle: update.errorTitle,
                errorMessage: update.errorMessage,
              };
            }
            if (update.outcome === 'error' || update.outcome === 'timeout') {
              return {
                ...item,
                status: 'error',
                errorTitle: update.errorTitle,
                errorMessage: update.errorMessage,
              };
            }
            return update.detail
              ? {
                  ...item,
                  liveMediaStatus: update.detail.status,
                  liveScanStatus: update.detail.scanStatus,
                }
              : item;
          }),
        );
      },
      onReadyAssets: (newlyReadyIds) => {
        if (newlyReadyIds.length > 0) {
          void handleReadyBatchSideEffects(
            newlyReadyIds,
            assocAbortControllerRef.current?.signal,
          );
        }
      },
    });

    return () => {
      controller.abort();
    };
  }, [handleReadyBatchSideEffects, scanningKey]);

  const appendFiles = useCallback(
    (incomingFiles: File[]) => {
      if (incomingFiles.length === 0) {
        return;
      }
      setBatchNotice(null);
      setQueue((prev) => {
        const remainingCapacity = Math.max(0, MAX_BATCH_FILES - prev.length);
        const accepted = incomingFiles.slice(0, remainingCapacity);
        if (incomingFiles.length > remainingCapacity) {
          pushToast({
            tone: 'warning',
            title: 'Batch Limit Reached',
            message: `Added ${accepted.length} files. Up to ${MAX_BATCH_FILES} photos can be queued per batch.`,
          });
        }
        const created = createQueuedPhotoItems(groupId, accepted).map((entry) => ({
          ...entry,
          caption: sharedCaption.trim() ? sharedCaption.trim() : entry.caption,
        }));
        return [...prev, ...created];
      });
    },
    [groupId, pushToast, sharedCaption],
  );

  const handleFileChange = (event: ChangeEvent<HTMLInputElement>) => {
    const selected = event.target.files ? Array.from(event.target.files) : [];
    appendFiles(selected);
    event.target.value = '';
  };

  const handleDragOver = (event: DragEvent<HTMLDivElement>) => {
    event.preventDefault();
    event.stopPropagation();
    if (!isProcessingBatch) {
      setIsDragging(true);
    }
  };

  const handleDragLeave = (event: DragEvent<HTMLDivElement>) => {
    event.preventDefault();
    event.stopPropagation();
    setIsDragging(false);
  };

  const handleDrop = (event: DragEvent<HTMLDivElement>) => {
    event.preventDefault();
    event.stopPropagation();
    setIsDragging(false);
    if (isProcessingBatch) {
      return;
    }
    const droppedFiles = event.dataTransfer?.files ? Array.from(event.dataTransfer.files) : [];
    appendFiles(droppedFiles);
  };

  const patchQueueItem = useCallback((itemId: string, patch: Partial<QueuedPhotoItem>) => {
    setQueue((prev) =>
      prev.map((item) => (item.id === itemId ? { ...item, ...patch } : item)),
    );
  }, []);

  const removeQueueItem = (itemId: string) => {
    setQueue((prev) => prev.filter((item) => item.id !== itemId));
  };

  const applySharedCaptionToQueued = () => {
    const nextCaption = sharedCaption.trim();
    setQueue((prev) =>
      prev.map((item) =>
        item.status === 'queued' || item.status === 'error'
          ? { ...item, caption: nextCaption }
          : item,
      ),
    );
  };

  const resetAll = () => {
    abortControllerRef.current?.abort();
    abortControllerRef.current = null;
    inFlightRef.current = false;
    setIsProcessingBatch(false);
    setQueue([]);
    setAlbumLinkByAssetId({});
    setSharedCaption('');
    setBatchNotice(null);
    if (fileInputRef.current) {
      fileInputRef.current.value = '';
    }
  };

  const handleUploadItems = async (targetIds?: string[]) => {
    if (inFlightRef.current) {
      return;
    }
    const eligibleItems = queue.filter((item) => {
      if (targetIds && !targetIds.includes(item.id)) {
        return false;
      }
      return item.status === 'queued' || item.status === 'error';
    });

    if (eligibleItems.length === 0) {
      return;
    }

    inFlightRef.current = true;
    setIsProcessingBatch(true);
    setBatchNotice(null);
    const controller = new AbortController();
    abortControllerRef.current = controller;

    let succeededCount = 0;
    let failedCount = 0;

    try {
      for (const item of eligibleItems) {
        if (controller.signal.aborted) {
          break;
        }
        const completion = await executeQueuedPhotoUpload({
          groupId,
          item,
          signal: controller.signal,
          onPatch: (patch) => patchQueueItem(item.id, patch),
        });
        if (completion) {
          succeededCount += 1;
          onUploadCompletedRef.current(completion);
          if (completion.mediaStatus === 'READY' && completion.scanStatus === 'CLEAN') {
            await handleReadyBatchSideEffects([completion.mediaAssetId], controller.signal);
          }
        } else if (!controller.signal.aborted) {
          failedCount += 1;
        }
      }

      if (!controller.signal.aborted) {
        if (succeededCount > 0) {
          onBatchFinishedRef.current?.(succeededCount);
          const targetLabel = validatedTargetAlbum
            ? ` (adding to "${validatedTargetAlbum.name}" once verified)`
            : '';
          const toastMsg =
            failedCount > 0
              ? `${succeededCount} photo${succeededCount === 1 ? '' : 's'} uploaded; ${failedCount} failed (click Retry on failed item).`
              : `${succeededCount} photo${succeededCount === 1 ? '' : 's'} uploaded and queued for safety scan${targetLabel}.`;
          setBatchNotice(toastMsg);
          pushToast({
            tone: failedCount > 0 ? 'warning' : 'success',
            title: failedCount > 0 ? 'Partial Upload Complete' : 'Photos Uploaded',
            message: toastMsg,
          });
        } else if (failedCount > 0) {
          pushToast({
            tone: 'danger',
            title: 'Upload Failed',
            message: `${failedCount} photo${failedCount === 1 ? '' : 's'} could not be uploaded.`,
          });
        }
      }
    } finally {
      inFlightRef.current = false;
      abortControllerRef.current = null;
      setIsProcessingBatch(false);
    }
  };

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    await handleUploadItems();
  };

  const summary = useMemo(() => summarizeUploadBatch(queue), [queue]);
  const uploadableCount = queue.filter((i) => i.status === 'queued' || i.status === 'error').length;

  const formMarkup = (
    <form className="stacked-form" onSubmit={(e) => void handleSubmit(e)} noValidate>
      {/* Album Destination Selector */}
      <div className="field-group">
        <label htmlFor={albumSelectId}>Destination</label>
        <select
          id={albumSelectId}
          name="destinationAlbumId"
          value={validatedTargetAlbum?.albumId ?? ''}
          disabled={isProcessingBatch || lockAlbumDestination}
          onChange={(e) => setSelectedAlbumId(e.target.value)}
        >
          {!lockAlbumDestination ? (
            <option value="">General Group Photos (Group Gallery)</option>
          ) : null}
          {validGroupAlbums.map((album) => (
            <option key={album.albumId} value={album.albumId}>
              Album: {album.name}
              {typeof album.mediaCount === 'number' ? ` (${album.mediaCount} photos)` : ''}
            </option>
          ))}
        </select>
        <span className="field-help">
          {validatedTargetAlbum
            ? `Photos passing safety checks are automatically added to "${validatedTargetAlbum.name}".`
            : 'Uploaded photos appear in your shared group gallery once safety scanning passes.'}
        </span>
      </div>

      <div
        className={cn(
          'cu-dropzone',
          isDragging && 'is-dragging',
          isProcessingBatch && 'is-disabled',
        )}
        onDragEnter={handleDragOver}
        onDragOver={handleDragOver}
        onDragLeave={handleDragLeave}
        onDrop={handleDrop}
      >
        <input
          ref={fileInputRef}
          id={fileInputId}
          name="mediaFile"
          type="file"
          multiple
          accept="image/jpeg,image/png,image/gif"
          disabled={isProcessingBatch}
          className="cu-dropzone-input"
          onChange={handleFileChange}
        />
        <label htmlFor={fileInputId} className="cu-dropzone-label">
          <span className="cu-dropzone-badge">Multi-Photo Composer</span>
          <strong>Drop photos here or click to browse</strong>
          <span className="field-help">
            Select one or multiple images (JPEG, PNG, GIF · up to 10 MB each · max {MAX_BATCH_FILES}{' '}
            per batch).
          </span>
        </label>
      </div>

      {queue.length > 0 ? (
        <>
          <div className="cu-batch-caption-bar">
            <div className="field-group" style={{ flex: '1 1 16rem' }}>
              <label htmlFor={batchCaptionId}>Quick Caption (optional, apply to queued photos)</label>
              <div className="wa-input-with-chip">
                <input
                  id={batchCaptionId}
                  type="text"
                  maxLength={MAX_MEDIA_CAPTION_LENGTH}
                  value={sharedCaption}
                  disabled={isProcessingBatch}
                  placeholder="Optional group caption..."
                  onChange={(e) => setSharedCaption(e.target.value)}
                />
                <button
                  type="button"
                  className="btn btn-compact"
                  disabled={isProcessingBatch || uploadableCount === 0}
                  onClick={applySharedCaptionToQueued}
                >
                  Apply to Queued
                </button>
              </div>
            </div>
          </div>

          <div className="cu-batch-summary-bar" role="status">
            <div className="wa-summary-chips">
              <span className="wa-summary-chip">
                Selected: <strong>{summary.total}</strong>
              </span>
              {summary.readyCount > 0 ? (
                <span className="wa-summary-chip wa-summary-chip-accent">
                  Ready: <strong>{summary.readyCount}</strong>
                </span>
              ) : null}
              {summary.scanningCount > 0 ? (
                <span className="wa-summary-chip">
                  Scanning: <strong>{summary.scanningCount}</strong>
                </span>
              ) : null}
              {summary.failedCount + summary.invalidCount > 0 ? (
                <span className="wa-summary-chip">
                  Needs attention: <strong>{summary.failedCount + summary.invalidCount}</strong>
                </span>
              ) : null}
            </div>
            {(isProcessingBatch || summary.completedCount > 0) && summary.validCount > 0 ? (
              <div className="cu-batch-progress-wrap">
                <progress
                  className="quota-progress wa-upload-progress-bar"
                  max={100}
                  value={summary.overallProgressPct}
                  aria-label="Overall batch upload progress"
                />
                <span className="cell-mono">{summary.overallProgressPct}%</span>
              </div>
            ) : null}
          </div>

          <ul className="cu-upload-queue-list" aria-label="Queued photos">
            {queue.map((item) => {
              const previewUrl = previewUrls[item.id];
              const mediaStatus = item.liveMediaStatus ?? item.completion?.mediaStatus;
              const scanStatus = item.liveScanStatus ?? item.completion?.scanStatus;
              const assetId = item.completion?.mediaAssetId;
              const albumLink = assetId ? albumLinkByAssetId[assetId] : undefined;
              const canEditCaption = item.status === 'queued' || item.status === 'error';
              const isItemBusy =
                item.status === 'initiating' ||
                item.status === 'uploading' ||
                item.status === 'completing';

              return (
                <li
                  key={item.id}
                  className={cn(
                    'cu-upload-queue-item',
                    item.status === 'invalid' || item.status === 'error' || item.status === 'rejected'
                      ? 'is-error'
                      : item.status === 'ready'
                        ? 'is-ready'
                        : undefined,
                  )}
                >
                  <div className="cu-upload-thumb-wrap">
                    {previewUrl ? (
                      <img
                        src={previewUrl}
                        alt={`Preview of ${item.file.name}`}
                        className="cu-upload-thumb-img"
                      />
                    ) : (
                      <span className="cell-mono">{item.file.type || 'image'}</span>
                    )}
                  </div>

                  <div className="cu-upload-queue-body">
                    <div className="cu-upload-queue-head">
                      <div className="cu-upload-queue-title">
                        <strong title={item.file.name}>{item.file.name}</strong>
                        <span className="field-help">{formatBytes(item.file.size)}</span>
                      </div>
                      <div className="page-actions-row">
                        {item.status === 'queued' ? <Badge tone="info">Queued</Badge> : null}
                        {item.status === 'invalid' ? <Badge tone="danger">Invalid File</Badge> : null}
                        {item.status === 'initiating' ? (
                          <Badge tone="info">Preparing…</Badge>
                        ) : null}
                        {item.status === 'uploading' ? (
                          <Badge tone="info">Uploading {item.progressPct}%</Badge>
                        ) : null}
                        {item.status === 'completing' ? (
                          <Badge tone="info">Verifying…</Badge>
                        ) : null}
                        {item.status === 'scanning' ||
                        item.status === 'ready' ||
                        item.status === 'rejected' ? (
                          <>
                            {mediaStatus ? (
                              <Badge tone={getMediaStatusBadgeTone(mediaStatus)}>
                                {mediaStatus}
                              </Badge>
                            ) : null}
                            {scanStatus ? (
                              <Badge tone={getScanStatusBadgeTone(scanStatus)}>
                                Scan: {scanStatus}
                              </Badge>
                            ) : null}
                          </>
                        ) : null}
                        {albumLink?.state === 'added' && validatedTargetAlbum ? (
                          <Badge tone="success">In Album</Badge>
                        ) : null}
                        {albumLink?.state === 'error' ? (
                          <Badge tone="danger">Album Error</Badge>
                        ) : null}
                        {item.status === 'error' ? <Badge tone="danger">Failed</Badge> : null}
                      </div>
                    </div>

                    {item.status === 'uploading' ? (
                      <progress
                        className="quota-progress wa-upload-progress-bar"
                        max={100}
                        value={item.progressPct}
                        aria-label={`Upload progress for ${item.file.name}`}
                      />
                    ) : null}

                    {item.validationError ? (
                      <p className="field-error" role="alert" style={{ margin: 0 }}>
                        {item.validationError}
                      </p>
                    ) : item.errorMessage ? (
                      <p className="field-error" role="alert" style={{ margin: 0 }}>
                        <strong>{item.errorTitle}:</strong> {item.errorMessage}
                      </p>
                    ) : albumLink?.state === 'error' ? (
                      <p className="field-error" role="alert" style={{ margin: 0 }}>
                        Album association failed: {albumLink.message}
                      </p>
                    ) : canEditCaption ? (
                      <div className="field-group">
                        <label htmlFor={`caption-${item.id}`} className="sr-only">
                          Caption for {item.file.name}
                        </label>
                        <input
                          id={`caption-${item.id}`}
                          type="text"
                          maxLength={MAX_MEDIA_CAPTION_LENGTH}
                          value={item.caption}
                          disabled={isProcessingBatch}
                          placeholder="Add caption (optional)"
                          onChange={(e) => patchQueueItem(item.id, { caption: e.target.value })}
                        />
                      </div>
                    ) : item.caption.trim() ? (
                      <p className="detail-note" style={{ margin: 0 }}>
                        Caption: {item.caption}
                      </p>
                    ) : null}
                  </div>

                  <div className="cu-upload-queue-actions">
                    {item.status === 'error' ? (
                      <button
                        type="button"
                        className="btn btn-compact btn-primary"
                        disabled={isProcessingBatch}
                        onClick={() => void handleUploadItems([item.id])}
                      >
                        Retry
                      </button>
                    ) : null}
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={isItemBusy}
                      aria-label={`Remove ${item.file.name}`}
                      onClick={() => removeQueueItem(item.id)}
                    >
                      Remove
                    </button>
                  </div>
                </li>
              );
            })}
          </ul>
        </>
      ) : null}

      {batchNotice ? (
        <div className="alert alert-success" role="status">
          {batchNotice}
        </div>
      ) : null}

      <div className="form-actions">
        <button
          type="submit"
          className="btn btn-primary"
          disabled={isProcessingBatch || uploadableCount === 0}
        >
          {isProcessingBatch
            ? 'Uploading Photos...'
            : uploadableCount > 1
              ? `Upload All (${uploadableCount} Photos)`
              : 'Upload Photo'}
        </button>

        {queue.length > 0 ? (
          <button type="button" className="btn" onClick={resetAll}>
            {isProcessingBatch ? 'Abort & Clear' : 'Clear Queue'}
          </button>
        ) : null}

        {onCancelPanel ? (
          <button
            type="button"
            className="btn"
            disabled={isProcessingBatch}
            onClick={onCancelPanel}
          >
            Close
          </button>
        ) : null}
      </div>
    </form>
  );

  if (embeddedInDialog) {
    return formMarkup;
  }

  return <Card title="Upload Photos">{formMarkup}</Card>;
}
