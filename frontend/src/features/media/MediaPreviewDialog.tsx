import { useCallback, useEffect, useId, useRef, useState, type TouchEvent } from 'react';
import { Link } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { SafeImage } from '@/components/ui/SafeImage';
import { useToast } from '@/components/ui/ToastContext';
import { formatIsoDateTime } from '@/features/expenses/expenseValidation';
import {
  describeDownloadFailure,
  downloadOriginalMediaFile,
} from '@/features/media/mediaDownload';
import { pickLightboxPreviewUrl } from '@/features/media/mediaUiModel';
import {
  canEditOrDeleteMedia,
  describeMediaApiError,
  formatBytes,
} from '@/features/media/mediaValidation';
import { mediaApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { MediaDetailResponse } from '@/types/media';
import { cn } from '@/utils/cn';

export interface MediaPreviewCandidate {
  mediaAssetId: string;
  groupId: string;
  uploadedBy: string;
  originalFilename: string;
  contentType: string;
  sizeBytes: number;
  width: number | null;
  height: number | null;
  caption: string | null;
  createdAt: string;
  initialPreviewUrl: string | null;
}

interface MediaPreviewDialogProps {
  item: MediaPreviewCandidate | null;
  items?: readonly MediaPreviewCandidate[];
  onSelectItem?: (next: MediaPreviewCandidate) => void;
  onClose: () => void;
  onDeleted: (deletedMediaAssetId: string) => void;
}

/**
 * Full-screen WhatsApp Web style media viewer supporting filmstrip thumbnails,
 * previous/next controls, ArrowLeft/ArrowRight keyboard shortcuts, touch swipe,
 * presigned downloads, and soft delete confirmation.
 */
export function MediaPreviewDialog({
  item,
  items = [],
  onSelectItem,
  onClose,
  onDeleted,
}: MediaPreviewDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const touchStartXRef = useRef<number | null>(null);
  const titleId = useId();
  const { pushToast } = useToast();

  const [detail, setDetail] = useState<MediaDetailResponse | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [isLoadingPreview, setIsLoadingPreview] = useState(false);
  const [isLoadingDownload, setIsLoadingDownload] = useState(false);
  const [downloadStatus, setDownloadStatus] = useState<string | null>(null);
  const [actionError, setActionError] = useState<{ title: string; message: string } | null>(null);
  const [confirmDeleteOpen, setConfirmDeleteOpen] = useState(false);
  const [isDeleting, setIsDeleting] = useState(false);

  const orderedItems = items.length > 0 ? items : item ? [item] : [];
  const currentIndex =
    item && orderedItems.length > 0
      ? orderedItems.findIndex((candidate) => candidate.mediaAssetId === item.mediaAssetId)
      : -1;
  const hasCarousel = orderedItems.length > 1 && currentIndex !== -1 && Boolean(onSelectItem);

  const stepToIndex = useCallback(
    (delta: -1 | 1) => {
      if (!hasCarousel || !onSelectItem) {
        return;
      }
      const nextIndex = (currentIndex + delta + orderedItems.length) % orderedItems.length;
      const nextCandidate = orderedItems[nextIndex];
      if (nextCandidate) {
        onSelectItem(nextCandidate);
      }
    },
    [currentIndex, hasCarousel, onSelectItem, orderedItems],
  );

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) {
      return;
    }
    if (item && !dialog.open) {
      dialog.showModal();
    } else if (!item && dialog.open) {
      dialog.close();
    }
  }, [item]);

  useEffect(() => {
    if (!item || !hasCarousel) {
      return;
    }
    const handleKeyDown = (event: KeyboardEvent) => {
      if (confirmDeleteOpen) {
        return;
      }
      const activeTag = document.activeElement?.tagName.toLowerCase();
      if (activeTag === 'input' || activeTag === 'textarea' || activeTag === 'select') {
        return;
      }
      if (event.key === 'ArrowLeft') {
        event.preventDefault();
        stepToIndex(-1);
      } else if (event.key === 'ArrowRight') {
        event.preventDefault();
        stepToIndex(1);
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [confirmDeleteOpen, hasCarousel, item, stepToIndex]);

  useEffect(() => {
    if (!item) {
      setDetail(null);
      setPreviewUrl(null);
      setDownloadStatus(null);
      setActionError(null);
      setConfirmDeleteOpen(false);
      return;
    }

    setDetail(null);
    setPreviewUrl(item.initialPreviewUrl);
    setDownloadStatus(null);
    setActionError(null);
    setConfirmDeleteOpen(false);

    const controller = new AbortController();
    let active = true;
    setIsLoadingPreview(true);

    void Promise.allSettled([
      mediaApi.getMediaDetails(item.mediaAssetId, { signal: controller.signal }),
      mediaApi.getMediaThumbnails(item.mediaAssetId, { signal: controller.signal }),
    ]).then(([detailRes, thumbRes]) => {
      if (!active || controller.signal.aborted) {
        return;
      }
      if (detailRes.status === 'fulfilled') {
        setDetail(detailRes.value);
      }
      if (thumbRes.status === 'fulfilled') {
        const picked = pickLightboxPreviewUrl(thumbRes.value.thumbnails);
        if (picked) {
          setPreviewUrl(picked);
        }
      }
      setIsLoadingPreview(false);
    });

    return () => {
      active = false;
      controller.abort();
    };
  }, [item]);

  const handleRequestDownload = async () => {
    if (!item || isLoadingDownload) {
      return;
    }
    setActionError(null);
    setDownloadStatus(null);
    setIsLoadingDownload(true);
    try {
      const outcome = await downloadOriginalMediaFile({
        mediaId: item.mediaAssetId,
        fallbackFilename: item.originalFilename,
      });
      setDownloadStatus(`Downloaded ${outcome.filename} (${formatBytes(outcome.sizeBytes)}).`);
      pushToast({
        tone: 'success',
        title: 'Download Started',
        message: `Saving original file "${outcome.filename}".`,
      });
    } catch (error) {
      if (error instanceof ApiClientError && error.kind === 'aborted') {
        return;
      }
      const described = describeDownloadFailure(error);
      setActionError({ title: described.title, message: described.message });
    } finally {
      setIsLoadingDownload(false);
    }
  };

  const handleConfirmDelete = async () => {
    if (!item || isDeleting) {
      return;
    }
    setActionError(null);
    setIsDeleting(true);
    try {
      await mediaApi.deleteMedia(item.mediaAssetId);
      setConfirmDeleteOpen(false);
      pushToast({
        tone: 'success',
        title: 'Photo Deleted',
        message: `"${item.originalFilename}" removed from group media.`,
      });
      onDeleted(item.mediaAssetId);
    } catch (error) {
      setConfirmDeleteOpen(false);
      const described = describeMediaApiError(error);
      setActionError({ title: described.title, message: described.message });
    } finally {
      setIsDeleting(false);
    }
  };

  const handleTouchStart = (event: TouchEvent<HTMLDivElement>) => {
    touchStartXRef.current = event.changedTouches[0]?.clientX ?? null;
  };

  const handleTouchEnd = (event: TouchEvent<HTMLDivElement>) => {
    if (!hasCarousel || touchStartXRef.current === null) {
      return;
    }
    const endX = event.changedTouches[0]?.clientX ?? touchStartXRef.current;
    const deltaX = endX - touchStartXRef.current;
    touchStartXRef.current = null;
    if (Math.abs(deltaX) >= 48) {
      stepToIndex(deltaX > 0 ? -1 : 1);
    }
  };

  const effectiveCaption = detail?.caption ?? item?.caption ?? null;
  const effectiveWidth = detail?.width ?? item?.width ?? null;
  const effectiveHeight = detail?.height ?? item?.height ?? null;
  const canDelete = detail ? canEditOrDeleteMedia(detail.status, detail.scanStatus) : true;

  return (
    <>
      <dialog
        ref={dialogRef}
        className="cu-fullscreen-lightbox"
        aria-labelledby={titleId}
        onCancel={(event) => {
          event.preventDefault();
          onClose();
        }}
      >
        {item ? (
          <div className="cu-fs-shell">
            {/* Top Bar */}
            <header className="cu-fs-topbar">
              <div className="cu-fs-sender">
                <Avatar label={item.uploadedBy} size="md" kind="user" />
                <div className="cu-fs-sender-meta">
                  <h1 id={titleId} className="cu-fs-sender-name">
                    {item.uploadedBy}
                  </h1>
                  <span className="cu-fs-timestamp">
                    {formatIsoDateTime(item.createdAt)} · {formatBytes(item.sizeBytes)}
                    {effectiveWidth && effectiveHeight ? ` · ${effectiveWidth}×${effectiveHeight}` : ''}
                    {hasCarousel ? ` · ${currentIndex + 1} of ${orderedItems.length}` : ''}
                  </span>
                </div>
              </div>

              <div className="cu-fs-actions">
                <button
                  type="button"
                  className="cu-fs-btn"
                  disabled={isLoadingDownload}
                  onClick={() => void handleRequestDownload()}
                  title="Download original photo"
                >
                  {isLoadingDownload ? 'Downloading...' : 'Download'}
                </button>
                <Link
                  to={`/media/${encodeURIComponent(item.mediaAssetId)}?groupId=${encodeURIComponent(item.groupId)}`}
                  className="cu-fs-btn"
                  onClick={onClose}
                >
                  Details &amp; Caption
                </Link>
                <button
                  type="button"
                  className="cu-fs-btn cu-fs-btn-danger"
                  disabled={!canDelete || isDeleting}
                  onClick={() => setConfirmDeleteOpen(true)}
                >
                  Delete
                </button>
                <button
                  type="button"
                  className="cu-fs-close-btn"
                  aria-label="Close photo viewer"
                  onClick={onClose}
                >
                  &times;
                </button>
              </div>
            </header>

            {actionError ? (
              <div className="alert alert-danger cu-fs-error-bar" role="alert">
                <strong>{actionError.title}:</strong> {actionError.message}
              </div>
            ) : null}

            {downloadStatus ? (
              <div className="cu-fs-download-note" role="status">
                <span>{downloadStatus}</span>
              </div>
            ) : null}

            {/* Fullscreen Stage */}
            <div
              className="cu-fs-stage"
              onTouchStart={handleTouchStart}
              onTouchEnd={handleTouchEnd}
            >
              {hasCarousel ? (
                <button
                  type="button"
                  className="cu-fs-nav cu-fs-prev"
                  aria-label="Previous photo"
                  onClick={() => stepToIndex(-1)}
                >
                  &#8249;
                </button>
              ) : null}

              <div className="cu-fs-image-wrap">
                {previewUrl ? (
                  <SafeImage
                    src={previewUrl}
                    alt={effectiveCaption ?? item.originalFilename}
                    className="cu-fs-img"
                    loading="eager"
                    fallback={
                      <span className="cu-fs-placeholder">
                        {isLoadingPreview
                          ? 'Loading full preview...'
                          : 'Preview unavailable for this photo.'}
                      </span>
                    }
                  />
                ) : (
                  <div className="cu-fs-placeholder">
                    {isLoadingPreview
                      ? 'Loading photo preview...'
                      : 'No preview available for this asset.'}
                  </div>
                )}
              </div>

              {hasCarousel ? (
                <button
                  type="button"
                  className="cu-fs-nav cu-fs-next"
                  aria-label="Next photo"
                  onClick={() => stepToIndex(1)}
                >
                  &#8250;
                </button>
              ) : null}
            </div>

            {/* Caption + Filmstrip Footer */}
            <footer className="cu-fs-footer">
              <p className="cu-fs-caption">
                {effectiveCaption ? effectiveCaption : item.originalFilename}
              </p>

              {hasCarousel && onSelectItem ? (
                <div className="cu-fs-filmstrip" role="listbox" aria-label="Group photos">
                  {orderedItems.map((candidate, idx) => {
                    const isCurrent = candidate.mediaAssetId === item.mediaAssetId;
                    return (
                      <button
                        key={candidate.mediaAssetId}
                        type="button"
                        role="option"
                        aria-selected={isCurrent}
                        className={cn('cu-fs-thumb', isCurrent && 'is-active')}
                        aria-label={`Photo ${idx + 1}: ${candidate.caption ?? candidate.originalFilename}`}
                        onClick={() => onSelectItem(candidate)}
                      >
                        {candidate.initialPreviewUrl ? (
                          <img
                            src={candidate.initialPreviewUrl}
                            alt=""
                            className="cu-fs-thumb-img"
                          />
                        ) : (
                          <span>{idx + 1}</span>
                        )}
                      </button>
                    );
                  })}
                </div>
              ) : null}
            </footer>
          </div>
        ) : null}
      </dialog>

      <ConfirmDialog
        open={confirmDeleteOpen}
        title="Delete Photo"
        description={
          item ? `Delete "${item.originalFilename}" from this group and release quota?` : ''
        }
        confirmLabel="Delete Photo"
        cancelLabel="Keep Photo"
        isSubmitting={isDeleting}
        onConfirm={() => void handleConfirmDelete()}
        onCancel={() => setConfirmDeleteOpen(false)}
      />
    </>
  );
}
