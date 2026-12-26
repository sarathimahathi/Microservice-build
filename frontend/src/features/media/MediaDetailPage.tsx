import { useCallback, useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { useToast } from '@/components/ui/ToastContext';
import { formatIsoDateTime } from '@/features/expenses/expenseValidation';
import {
  describeDownloadFailure,
  downloadOriginalMediaFile,
} from '@/features/media/mediaDownload';
import {
  buildGroupRouteWithQuery,
  formatGroupDisplayName,
} from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import { pickLightboxPreviewUrl } from '@/features/media/mediaUiModel';
import {
  canEditOrDeleteMedia,
  describeMediaApiError,
  formatBytes,
  getMediaStatusBadgeTone,
  getScanStatusBadgeTone,
  isSafeHttpUrl,
  MAX_MEDIA_CAPTION_LENGTH,
  validateCaptionInput,
  validateUuidInput,
} from '@/features/media/mediaValidation';
import { mediaApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type {
  MediaDetailResponse,
  MediaDownloadResponse,
  MediaThumbnailsResponse,
} from '@/types/media';

type MediaDetailLoadState =
  | { status: 'loading' }
  | {
      status: 'ready';
      media: MediaDetailResponse;
      thumbnails: MediaThumbnailsResponse | null;
    }
  | { status: 'error'; title: string; message: string; isBoundaryUnavailable: boolean };

export function MediaDetailPage() {
  const { syncGroupFromUrl } = useGroupWorkspace();
  const { pushToast } = useToast();
  const { mediaId = '' } = useParams<{ mediaId: string }>();
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const groupIdFromQuery = (searchParams.get('groupId') ?? '').trim();
  const captionInputId = useId();

  const [loadState, setLoadState] = useState<MediaDetailLoadState>({ status: 'loading' });
  const [captionDraft, setCaptionDraft] = useState('');
  const [captionError, setCaptionError] = useState<string | null>(null);
  const [isUpdatingCaption, setIsUpdatingCaption] = useState(false);
  const updateInFlightRef = useRef(false);

  const [downloadInfo, setDownloadInfo] = useState<MediaDownloadResponse | null>(null);
  const [isRequestingDownload, setIsRequestingDownload] = useState(false);

  const [showDeleteDialog, setShowDeleteDialog] = useState(false);
  const [isDeleting, setIsDeleting] = useState(false);

  const [actionError, setActionError] = useState<{ title: string; message: string } | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);

  const loadMediaDetails = useCallback(
    async (signal?: AbortSignal) => {
      const idError = validateUuidInput(mediaId, 'Media ID');
      if (idError) {
        setLoadState({
          status: 'error',
          title: 'Invalid Media Identifier',
          message: idError,
          isBoundaryUnavailable: false,
        });
        return;
      }

      setLoadState({ status: 'loading' });
      try {
        const media = await mediaApi.getMediaDetails(mediaId, { signal });
        if (signal?.aborted) {
          return;
        }

        let thumbnails: MediaThumbnailsResponse | null = null;
        if (media.availableThumbnailVariants.length > 0) {
          try {
            thumbnails = await mediaApi.getMediaThumbnails(mediaId, { signal });
          } catch (thumbError) {
            if (thumbError instanceof ApiClientError && thumbError.kind === 'aborted') {
              return;
            }
            thumbnails = null;
          }
        }

        if (signal?.aborted) {
          return;
        }
        setCaptionDraft(media.caption ?? '');
        setLoadState({ status: 'ready', media, thumbnails });
      } catch (error) {
        if (error instanceof ApiClientError && error.kind === 'aborted') {
          return;
        }
        const described = describeMediaApiError(error);
        setLoadState({
          status: 'error',
          title: described.title,
          message: described.message,
          isBoundaryUnavailable: described.isBoundaryUnavailable,
        });
      }
    },
    [mediaId],
  );

  useEffect(() => {
    const controller = new AbortController();
    void loadMediaDetails(controller.signal);
    return () => controller.abort();
  }, [loadMediaDetails]);

  const resolvedGroupId =
    loadState.status === 'ready' ? loadState.media.groupId : groupIdFromQuery;

  useEffect(() => {
    if (resolvedGroupId) {
      syncGroupFromUrl(resolvedGroupId);
    }
  }, [resolvedGroupId, syncGroupFromUrl]);

  const handleRequestDownload = async () => {
    if (isRequestingDownload) {
      return;
    }
    setActionError(null);
    setActionSuccess(null);
    setIsRequestingDownload(true);
    try {
      const outcome = await downloadOriginalMediaFile({
        mediaId,
        fallbackFilename: loadState.status === 'ready' ? loadState.media.originalFilename : undefined,
        cachedDownload: downloadInfo,
      });
      setDownloadInfo(null);
      const msg = `Downloaded original file "${outcome.filename}" (${formatBytes(outcome.sizeBytes)}).`;
      setActionSuccess(msg);
      pushToast({ tone: 'success', title: 'Download Complete', message: msg });
    } catch (error) {
      setDownloadInfo(null);
      const described = describeDownloadFailure(error);
      setActionError({ title: described.title, message: described.message });
    } finally {
      setIsRequestingDownload(false);
    }
  };

  const handleUpdateCaption = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (updateInFlightRef.current || loadState.status !== 'ready') {
      return;
    }

    const check = validateCaptionInput(captionDraft);
    if (check.error) {
      setCaptionError(check.error);
      return;
    }

    setCaptionError(null);
    setActionError(null);
    setActionSuccess(null);
    updateInFlightRef.current = true;
    setIsUpdatingCaption(true);

    try {
      const updated = await mediaApi.updateMediaMetadata(mediaId, { caption: check.value });
      setCaptionDraft(updated.caption ?? '');
      setLoadState((prev) => (prev.status === 'ready' ? { ...prev, media: updated } : prev));
      setActionSuccess('Updated media caption metadata.');
    } catch (error) {
      const described = describeMediaApiError(error);
      if (described.fieldErrors?.caption) {
        setCaptionError(described.fieldErrors.caption);
      }
      setActionError({ title: described.title, message: described.message });
    } finally {
      updateInFlightRef.current = false;
      setIsUpdatingCaption(false);
    }
  };

  const handleConfirmDelete = async () => {
    if (loadState.status !== 'ready') {
      return;
    }
    const targetGroupId = loadState.media.groupId || groupIdFromQuery;
    setActionError(null);
    setIsDeleting(true);
    try {
      await mediaApi.deleteMedia(mediaId);
      setShowDeleteDialog(false);
      navigate(buildGroupRouteWithQuery('/media', targetGroupId), { replace: true });
    } catch (error) {
      setShowDeleteDialog(false);
      const described = describeMediaApiError(error);
      setActionError({ title: described.title, message: described.message });
    } finally {
      setIsDeleting(false);
    }
  };

  const backLink = buildGroupRouteWithQuery('/media', resolvedGroupId);

  return (
    <div className="dashboard-stack">
      <section className="wa-section-banner">
        <div className="wa-section-banner-copy">
          <div className="wa-section-kicker-row">
            <h1 className="wa-section-title">Photo Details</h1>
            {resolvedGroupId ? (
              <Badge tone="info">{formatGroupDisplayName(resolvedGroupId)}</Badge>
            ) : null}
          </div>
          <p className="wa-section-subtitle">
            Inspect verified asset metadata, short-lived presigned downloads, edit caption, or
            delete owned photos.
          </p>
        </div>

        <div className="page-actions-row">
          <Link to={backLink} className="btn btn-compact">
            &larr; Media Gallery
          </Link>
          {resolvedGroupId ? (
            <Link
              to={buildGroupRouteWithQuery('/dashboard', resolvedGroupId)}
              className="btn btn-compact"
            >
              Timeline
            </Link>
          ) : null}
          <button
            type="button"
            className="btn btn-compact"
            onClick={() => void loadMediaDetails()}
            disabled={loadState.status === 'loading'}
          >
            Refresh
          </button>
        </div>
      </section>

      {loadState.status === 'loading' ? (
        <div className="wa-skeleton-stack" aria-busy="true" aria-label="Loading media details">
          {[1, 2].map((slot) => (
            <div key={slot} className="wa-skeleton-card">
              <div className="wa-skeleton-line wa-skeleton-line-short" />
              <div className="wa-skeleton-line wa-skeleton-line-long" />
            </div>
          ))}
        </div>
      ) : null}

      {loadState.status === 'error' ? (
        <Card title={loadState.title}>
          <div
            className={loadState.isBoundaryUnavailable ? 'notice' : 'alert alert-danger'}
            role="alert"
          >
            <h3 className="notice-title">{loadState.title}</h3>
            <p className="notice-text">{loadState.message}</p>
            <div className="action-row">
              <button
                type="button"
                className="btn btn-compact btn-primary"
                onClick={() => void loadMediaDetails()}
              >
                Retry
              </button>
              <Link to={backLink} className="btn btn-compact">
                Return to Gallery
              </Link>
            </div>
          </div>
        </Card>
      ) : null}

      {loadState.status === 'ready' ? (
        <>
          {actionError ? (
            <div className="alert alert-danger" role="alert">
              <strong>{actionError.title}:</strong> {actionError.message}
            </div>
          ) : null}

          {actionSuccess ? (
            <div className="alert alert-success" role="status">
              {actionSuccess}
            </div>
          ) : null}

          <article className="wa-receipt-card">
            <div className="wa-card-header-bar">
              <div className="wa-ledger-main">
                <Avatar label={loadState.media.uploadedBy} size="sm" kind="user" />
                <div className="wa-ledger-copy">
                  <h2 className="wa-receipt-title">{loadState.media.originalFilename}</h2>
                  <p className="wa-ledger-subline">
                    Uploaded by <strong>{loadState.media.uploadedBy}</strong> ·{' '}
                    {formatIsoDateTime(loadState.media.createdAt)}
                  </p>
                </div>
              </div>
              <div className="page-actions-row">
                <Badge tone={getMediaStatusBadgeTone(loadState.media.status)}>
                  {loadState.media.status}
                </Badge>
                <Badge tone={getScanStatusBadgeTone(loadState.media.scanStatus)}>
                  Scan: {loadState.media.scanStatus}
                </Badge>
              </div>
            </div>

            <div className="media-detail-layout">
              <div className="media-detail-preview">
                {(() => {
                  const previewUrl = loadState.thumbnails
                    ? pickLightboxPreviewUrl(loadState.thumbnails.thumbnails)
                    : null;
                  if (previewUrl) {
                    return (
                      <img
                        src={previewUrl}
                        alt={loadState.media.caption ?? loadState.media.originalFilename}
                        className="media-detail-img"
                      />
                    );
                  }
                  return (
                    <div className="media-thumb-fallback media-detail-fallback">
                      <span className="cell-mono">{loadState.media.contentType}</span>
                      <span>
                        {loadState.thumbnails
                          ? 'No preview URL returned for this asset.'
                          : 'Thumbnail preview unavailable.'}
                      </span>
                    </div>
                  );
                })()}
              </div>

              <div className="media-detail-meta">
                <dl className="meta-list">
                  <div className="meta-row">
                    <dt>Media Asset ID</dt>
                    <dd>{loadState.media.mediaAssetId}</dd>
                  </div>
                  <div className="meta-row">
                    <dt>Group ID</dt>
                    <dd>{loadState.media.groupId}</dd>
                  </div>
                  <div className="meta-row">
                    <dt>Content Type</dt>
                    <dd>{loadState.media.contentType}</dd>
                  </div>
                  <div className="meta-row">
                    <dt>Size</dt>
                    <dd>{formatBytes(loadState.media.sizeBytes)}</dd>
                  </div>
                  <div className="meta-row">
                    <dt>Dimensions</dt>
                    <dd>
                      {loadState.media.width && loadState.media.height
                        ? `${loadState.media.width} × ${loadState.media.height} px`
                        : 'Unavailable'}
                    </dd>
                  </div>
                  <div className="meta-row">
                    <dt>SHA-256</dt>
                    <dd>{loadState.media.checksumSha256 ?? 'Not recorded'}</dd>
                  </div>
                  <div className="meta-row">
                    <dt>Last Updated</dt>
                    <dd>{formatIsoDateTime(loadState.media.updatedAt)}</dd>
                  </div>
                </dl>

                <div className="form-actions">
                  <button
                    type="button"
                    className="btn btn-primary"
                    onClick={() => void handleRequestDownload()}
                    disabled={
                      isRequestingDownload ||
                      !canEditOrDeleteMedia(loadState.media.status, loadState.media.scanStatus)
                    }
                  >
                    {isRequestingDownload
                      ? 'Downloading Original...'
                      : 'Download Original'}
                  </button>
                  <button
                    type="button"
                    className="btn btn-danger"
                    onClick={() => setShowDeleteDialog(true)}
                    disabled={
                      isDeleting ||
                      !canEditOrDeleteMedia(loadState.media.status, loadState.media.scanStatus)
                    }
                  >
                    Delete Photo
                  </button>
                  <Link
                    to={`/report?targetType=MEDIA&targetId=${encodeURIComponent(loadState.media.mediaAssetId)}&targetOwnerId=${encodeURIComponent(loadState.media.uploadedBy)}`}
                    className="btn"
                  >
                    Report Photo
                  </Link>
                </div>

                {downloadInfo ? (
                  <div className="alert alert-info" role="status">
                    <div>
                      <strong>Presigned Download Ready</strong> (valid for{' '}
                      {downloadInfo.expiresInSeconds}s until{' '}
                      {formatIsoDateTime(downloadInfo.expiresAt)})
                    </div>
                    {isSafeHttpUrl(downloadInfo.downloadUrl) ? (
                      <div className="media-download-link-row">
                        <a
                          href={downloadInfo.downloadUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="btn btn-compact btn-primary"
                        >
                          Open / Download Original ({downloadInfo.originalFilename})
                        </a>
                      </div>
                    ) : (
                      <p className="field-error">
                        Returned download URL failed protocol validation.
                      </p>
                    )}
                  </div>
                ) : null}
              </div>
            </div>
          </article>

          {loadState.thumbnails && loadState.thumbnails.thumbnails.length > 0 ? (
            <Card>
              <div className="wa-card-header-bar">
                <div>
                  <h2 className="card-title">Presigned Thumbnail Variants</h2>
                  <p className="detail-note">
                    Short-lived authorized thumbnail links scoped to private MinIO storage.
                  </p>
                </div>
                <Badge tone="info">
                  Expires {formatIsoDateTime(loadState.thumbnails.expiresAt)}
                </Badge>
              </div>
              <ul className="wa-ledger-list" aria-label="Thumbnail variants">
                {loadState.thumbnails.thumbnails.map((thumb) => (
                  <li key={thumb.variant} className="wa-ledger-row">
                    <div className="wa-ledger-copy">
                      <span className="cell-primary">{thumb.variant}</span>
                      <p className="wa-ledger-subline">
                        {thumb.contentType} · {thumb.width} × {thumb.height} px ·{' '}
                        {formatBytes(thumb.sizeBytes)}
                      </p>
                    </div>
                    <div className="wa-ledger-aside">
                      {isSafeHttpUrl(thumb.url) ? (
                        <a
                          href={thumb.url}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="btn btn-compact"
                        >
                          Open Variant
                        </a>
                      ) : (
                        <span className="field-help">Invalid URL</span>
                      )}
                    </div>
                  </li>
                ))}
              </ul>
            </Card>
          ) : null}

          <Card title="Edit Media Caption">
            {canEditOrDeleteMedia(loadState.media.status, loadState.media.scanStatus) ? (
              <form className="stacked-form" onSubmit={handleUpdateCaption} noValidate>
                <div className="field-group">
                  <label htmlFor={captionInputId}>Caption (leave blank to clear)</label>
                  <textarea
                    id={captionInputId}
                    name="caption"
                    rows={3}
                    maxLength={MAX_MEDIA_CAPTION_LENGTH}
                    value={captionDraft}
                    disabled={isUpdatingCaption}
                    aria-invalid={captionError ? 'true' : undefined}
                    aria-describedby={
                      captionError ? `${captionInputId}-error` : `${captionInputId}-help`
                    }
                    onChange={(event) => {
                      setCaptionDraft(event.target.value);
                      if (captionError) {
                        setCaptionError(null);
                      }
                    }}
                  />
                  {captionError ? (
                    <span id={`${captionInputId}-error`} className="field-error" role="alert">
                      {captionError}
                    </span>
                  ) : (
                    <span id={`${captionInputId}-help`} className="field-help">
                      {captionDraft.trim().length}/{MAX_MEDIA_CAPTION_LENGTH} characters. Only the
                      uploading owner can update caption metadata for READY &amp; CLEAN assets.
                    </span>
                  )}
                </div>

                <div className="form-actions">
                  <button type="submit" className="btn btn-primary" disabled={isUpdatingCaption}>
                    {isUpdatingCaption ? 'Saving Caption...' : 'Save Caption'}
                  </button>
                </div>
              </form>
            ) : (
              <p className="detail-note">
                Metadata editing is disabled because this asset is{' '}
                <strong>
                  {loadState.media.status} / {loadState.media.scanStatus}
                </strong>{' '}
                (requires READY and CLEAN).
              </p>
            )}
          </Card>

          <ConfirmDialog
            open={showDeleteDialog}
            title="Soft-Delete Media Asset"
            description={`Are you sure you want to delete "${loadState.media.originalFilename}"? Media Service will mark it DELETED, remove album associations, release group storage quota, and delete private MinIO objects post-commit.`}
            confirmLabel="Delete Media"
            cancelLabel="Keep Media"
            isSubmitting={isDeleting}
            onConfirm={() => void handleConfirmDelete()}
            onCancel={() => setShowDeleteDialog(false)}
          />
        </>
      ) : null}
    </div>
  );
}
