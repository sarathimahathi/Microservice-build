import { useCallback, useEffect, useId, useMemo, useRef, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { SafeImage } from '@/components/ui/SafeImage';
import { useToast } from '@/components/ui/ToastContext';
import { formatIsoDateTime } from '@/features/expenses/expenseValidation';
import {
  buildGroupRouteWithQuery,
  formatGroupDisplayName,
} from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import {
  associateReadyAssetsWithAlbum,
  type PendingUploadTarget,
} from '@/features/media/albumUploadCoordinator';
import {
  MediaPreviewDialog,
  type MediaPreviewCandidate,
} from '@/features/media/MediaPreviewDialog';
import { watchMediaProcessingBatch } from '@/features/media/mediaProcessingTracker';
import {
  describeMediaApiError,
  formatBytes,
  validateUuidInput,
} from '@/features/media/mediaValidation';
import { fetchPreferredThumbnailMap } from '@/features/media/thumbnailLoader';
import { UploadMediaDialog } from '@/features/media/UploadMediaDialog';
import { mediaApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type {
  AlbumDetailResponse,
  AlbumItemResponse,
  CompleteUploadResponse,
  MediaGalleryItemResponse,
} from '@/types/media';

type AlbumDetailLoadState =
  | { status: 'loading' }
  | {
      status: 'ready';
      album: AlbumDetailResponse;
      groupMediaOptions: MediaGalleryItemResponse[];
    }
  | { status: 'error'; title: string; message: string; isBoundaryUnavailable: boolean };

const ALBUM_ITEMS_PAGE_SIZE = 12;

export function AlbumDetailPage() {
  const { activeGroupDetails, syncGroupFromUrl } = useGroupWorkspace();
  const { pushToast } = useToast();
  const { albumId = '' } = useParams<{ albumId: string }>();
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const groupIdFromQuery = (searchParams.get('groupId') ?? '').trim();
  const mediaSelectId = useId();

  const [page, setPage] = useState(0);
  const [loadState, setLoadState] = useState<AlbumDetailLoadState>({ status: 'loading' });
  const [cachedAlbumSummary, setCachedAlbumSummary] = useState<{
    albumId: string;
    groupId: string;
    name: string;
    totalElements: number;
  } | null>(null);
  const [thumbnailUrls, setThumbnailUrls] = useState<Record<string, string>>({});
  const [previewItem, setPreviewItem] = useState<MediaPreviewCandidate | null>(null);
  const [isUploadDialogOpen, setIsUploadDialogOpen] = useState(false);

  const [selectedExistingId, setSelectedExistingId] = useState('');
  const [isAddingItem, setIsAddingItem] = useState(false);
  const addInFlightRef = useRef(false);

  const [pendingTargets, setPendingTargets] = useState<PendingUploadTarget[]>([]);
  const [processingError, setProcessingError] = useState<string | null>(null);
  const refreshedReadyIdsRef = useRef<Set<string>>(new Set());
  const associatedIdsRef = useRef<Set<string>>(new Set());

  const [pendingRemoveItem, setPendingRemoveItem] = useState<AlbumItemResponse | null>(null);
  const [isRemovingItem, setIsRemovingItem] = useState(false);

  const [showDeleteAlbumDialog, setShowDeleteAlbumDialog] = useState(false);
  const [isDeletingAlbum, setIsDeletingAlbum] = useState(false);

  const [actionError, setActionError] = useState<{ title: string; message: string } | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);

  const loadAlbum = useCallback(
    async (requestedPage: number, signal?: AbortSignal) => {
      const idError = validateUuidInput(albumId, 'Album ID');
      if (idError) {
        setLoadState({
          status: 'error',
          title: 'Invalid Album Identifier',
          message: idError,
          isBoundaryUnavailable: false,
        });
        return;
      }

      setLoadState({ status: 'loading' });
      try {
        const album = await mediaApi.getAlbumDetails(
          albumId,
          { page: requestedPage, size: ALBUM_ITEMS_PAGE_SIZE },
          { signal },
        );
        if (signal?.aborted) {
          return;
        }

        let groupMediaOptions: MediaGalleryItemResponse[] = [];
        try {
          const gallery = await mediaApi.listGroupMedia(
            album.groupId,
            { page: 0, size: 50 },
            { signal },
          );
          groupMediaOptions = gallery.items;
        } catch (galleryError) {
          if (galleryError instanceof ApiClientError && galleryError.kind === 'aborted') {
            return;
          }
          groupMediaOptions = [];
        }

        if (signal?.aborted) {
          return;
        }
        album.items.forEach((item) => associatedIdsRef.current.add(item.mediaAssetId));
        setCachedAlbumSummary({
          albumId: album.albumId,
          groupId: album.groupId,
          name: album.name,
          totalElements: album.totalElements,
        });
        setLoadState({ status: 'ready', album, groupMediaOptions });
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
    [albumId],
  );

  useEffect(() => {
    setPendingTargets([]);
    associatedIdsRef.current.clear();
    const controller = new AbortController();
    void loadAlbum(page, controller.signal);
    return () => controller.abort();
  }, [albumId, page, loadAlbum]);

  const resolvedGroupId =
    loadState.status === 'ready' ? loadState.album.groupId : groupIdFromQuery;

  useEffect(() => {
    if (resolvedGroupId) {
      syncGroupFromUrl(resolvedGroupId);
    }
  }, [resolvedGroupId, syncGroupFromUrl]);

  useEffect(() => {
    if (loadState.status !== 'ready') {
      return;
    }

    const combinedMap = new Map<
      string,
      { mediaAssetId: string; availableThumbnailVariants: AlbumItemResponse['availableThumbnailVariants'] }
    >();
    for (const item of loadState.album.items) {
      combinedMap.set(item.mediaAssetId, item);
    }
    for (const opt of loadState.groupMediaOptions) {
      if (!combinedMap.has(opt.mediaAssetId)) {
        combinedMap.set(opt.mediaAssetId, opt);
      }
    }

    const itemsWithVariants = Array.from(combinedMap.values()).filter(
      (item) => item.availableThumbnailVariants.length > 0,
    );
    if (itemsWithVariants.length === 0) {
      setThumbnailUrls({});
      return;
    }

    const controller = new AbortController();
    let active = true;

    void fetchPreferredThumbnailMap(itemsWithVariants, controller.signal).then((nextMap) => {
      if (!active || controller.signal.aborted) {
        return;
      }
      setThumbnailUrls(nextMap);
    });

    return () => {
      active = false;
      controller.abort();
    };
  }, [loadState]);

  const handleAlbumAssetsAssociated = useCallback(
    (summary: { albumId: string; addedAssetIds: string[]; failedCount: number }) => {
      if (summary.albumId !== albumId) {
        return;
      }
      if (summary.addedAssetIds.length > 0) {
        setActionSuccess(
          summary.addedAssetIds.length === 1
            ? 'Uploaded photo verified and added to this album.'
            : `${summary.addedAssetIds.length} uploaded photos verified and added to this album.`,
        );
        void loadAlbum(page);
      }
    },
    [albumId, loadAlbum, page],
  );

  // Handed-off polling watcher if user closes the upload dialog while photos are still scanning.
  const pendingKey = pendingTargets.map((item) => item.mediaAssetId).join(',');
  useEffect(() => {
    if (loadState.status !== 'ready' || !pendingKey) {
      return;
    }
    const controller = new AbortController();
    const targetIds = pendingKey.split(',').filter(Boolean);
    const currentGroupId = loadState.album.groupId;
    const currentAlbumId = loadState.album.albumId;

    void watchMediaProcessingBatch({
      mediaAssetIds: targetIds,
      signal: controller.signal,
      initialDelayMs: 1000,
      intervalMs: 1400,
      maxAttempts: 20,
      onItemUpdate: (update) => {
        if (update.outcome === 'rejected' || update.outcome === 'error' || update.outcome === 'timeout') {
          setPendingTargets((prev) =>
            prev.filter((item) => item.mediaAssetId !== update.mediaAssetId),
          );
          setProcessingError(
            update.errorMessage ?? 'One or more uploaded photos failed verification.',
          );
        }
      },
      onReadyAssets: async (readyIds) => {
        const unseen = readyIds.filter((id) => !refreshedReadyIdsRef.current.has(id));
        if (unseen.length === 0) {
          return;
        }
        unseen.forEach((id) => refreshedReadyIdsRef.current.add(id));
        setPendingTargets((prev) =>
          prev.filter((item) => !unseen.includes(item.mediaAssetId)),
        );

        const assocResult = await associateReadyAssetsWithAlbum({
          albumId: currentAlbumId,
          groupId: currentGroupId,
          readyAssetIds: unseen,
          associatedSet: associatedIdsRef.current,
          signal: controller.signal,
        });

        if (controller.signal.aborted) {
          return;
        }

        if (assocResult.failed.length > 0) {
          setActionError({
            title: assocResult.failed[0]!.title,
            message: assocResult.failed[0]!.message,
          });
        }

        if (assocResult.addedAssetIds.length > 0) {
          handleAlbumAssetsAssociated({
            albumId: currentAlbumId,
            addedAssetIds: assocResult.addedAssetIds,
            failedCount: assocResult.failed.length,
          });
        }
      },
    });

    return () => {
      controller.abort();
    };
  }, [handleAlbumAssetsAssociated, loadState, pendingKey]);

  const handlePendingHandoff = useCallback((handedOffTargets: PendingUploadTarget[]) => {
    if (handedOffTargets.length === 0) {
      return;
    }
    setPendingTargets((prev) => {
      const byId = new Map(prev.map((t) => [t.mediaAssetId, t]));
      for (const target of handedOffTargets) {
        if (!refreshedReadyIdsRef.current.has(target.mediaAssetId)) {
          byId.set(target.mediaAssetId, target);
        }
      }
      return Array.from(byId.values());
    });
  }, []);

  const handleUploadCompleted = (_result: CompleteUploadResponse) => {
    setProcessingError(null);
    setActionError(null);
  };

  const addMediaByAssetId = async (targetMediaId: string) => {
    if (addInFlightRef.current || loadState.status !== 'ready') {
      return;
    }

    const uuidError = validateUuidInput(targetMediaId, 'Media Asset ID');
    if (uuidError) {
      setActionError({ title: 'Invalid Selection', message: uuidError });
      return;
    }

    setActionError(null);
    setActionSuccess(null);
    addInFlightRef.current = true;
    setIsAddingItem(true);

    try {
      const added = await mediaApi.addMediaToAlbum(albumId, {
        mediaAssetId: targetMediaId.trim(),
      });
      associatedIdsRef.current.add(added.mediaAssetId);
      setSelectedExistingId('');
      const msg = `Added "${added.originalFilename}" to album.`;
      setActionSuccess(msg);
      pushToast({ tone: 'success', title: 'Added to Album', message: msg });
      await loadAlbum(page);
    } catch (error) {
      const described = describeMediaApiError(error);
      setActionError({ title: described.title, message: described.message });
    } finally {
      addInFlightRef.current = false;
      setIsAddingItem(false);
    }
  };

  const handleConfirmRemoveItem = async () => {
    if (!pendingRemoveItem) {
      return;
    }
    setActionError(null);
    setActionSuccess(null);
    setIsRemovingItem(true);

    try {
      await mediaApi.removeMediaFromAlbum(albumId, pendingRemoveItem.mediaAssetId);
      associatedIdsRef.current.delete(pendingRemoveItem.mediaAssetId);
      const removedFilename = pendingRemoveItem.originalFilename;
      setPendingRemoveItem(null);
      const msg = `Removed "${removedFilename}" from this album. The original photo remains in the group gallery.`;
      setActionSuccess(msg);
      pushToast({ tone: 'info', title: 'Removed from Album', message: msg });
      await loadAlbum(page);
    } catch (error) {
      setPendingRemoveItem(null);
      const described = describeMediaApiError(error);
      setActionError({ title: described.title, message: described.message });
    } finally {
      setIsRemovingItem(false);
    }
  };

  const handleConfirmDeleteAlbum = async () => {
    if (loadState.status !== 'ready') {
      return;
    }
    const targetGroupId = loadState.album.groupId || groupIdFromQuery;
    const deletedName = loadState.album.name;
    setActionError(null);
    setIsDeletingAlbum(true);

    try {
      await mediaApi.deleteAlbum(albumId);
      setShowDeleteAlbumDialog(false);
      pushToast({
        tone: 'success',
        title: 'Album Deleted',
        message: `Deleted "${deletedName}". Group photos and thumbnails remain intact.`,
      });
      navigate(buildGroupRouteWithQuery('/media', targetGroupId), { replace: true });
    } catch (error) {
      setShowDeleteAlbumDialog(false);
      const described = describeMediaApiError(error);
      setActionError({ title: described.title, message: described.message });
    } finally {
      setIsDeletingAlbum(false);
    }
  };

  const existingAlbumMediaIds = useMemo(() => {
    if (loadState.status !== 'ready') {
      return new Set<string>();
    }
    return new Set(loadState.album.items.map((item) => item.mediaAssetId));
  }, [loadState]);

  const availablePhotosToAdd = useMemo(() => {
    if (loadState.status !== 'ready') {
      return [];
    }
    return loadState.groupMediaOptions.filter(
      (item) => !existingAlbumMediaIds.has(item.mediaAssetId),
    );
  }, [existingAlbumMediaIds, loadState]);

  const albumLightboxCandidates = useMemo<MediaPreviewCandidate[]>(() => {
    if (loadState.status !== 'ready') {
      return [];
    }
    return loadState.album.items.map((item) => ({
      mediaAssetId: item.mediaAssetId,
      groupId: loadState.album.groupId,
      uploadedBy: item.uploadedBy,
      originalFilename: item.originalFilename,
      contentType: item.contentType,
      sizeBytes: item.sizeBytes,
      width: item.width,
      height: item.height,
      caption: item.caption,
      createdAt: item.mediaCreatedAt,
      initialPreviewUrl: thumbnailUrls[item.mediaAssetId] ?? null,
    }));
  }, [loadState, thumbnailUrls]);

  const backLink = buildGroupRouteWithQuery('/media', resolvedGroupId);
  const groupTitle = resolvedGroupId
    ? (activeGroupDetails?.name ?? formatGroupDisplayName(resolvedGroupId))
    : 'Shared Album';

  return (
    <div className="dashboard-stack">
      <section className="wa-section-banner">
        <div className="wa-section-banner-copy">
          <h1 className="wa-section-title">
            {loadState.status === 'ready' ? loadState.album.name : 'Album Collection'}
          </h1>
          <p className="wa-section-subtitle">
            {groupTitle}
            {loadState.status === 'ready'
              ? ` · ${loadState.album.totalElements} ${loadState.album.totalElements === 1 ? 'photo' : 'photos'}`
              : ''}
          </p>
        </div>

        <div className="page-actions-row">
          <Link to={backLink} className="btn btn-compact">
            &larr; Media &amp; Albums
          </Link>
          {loadState.status === 'ready' ? (
            <button
              type="button"
              className="btn btn-compact btn-primary"
              onClick={() => setIsUploadDialogOpen(true)}
            >
              + Upload Photos
            </button>
          ) : null}
          <button
            type="button"
            className="btn btn-compact"
            onClick={() => void loadAlbum(page)}
            disabled={loadState.status === 'loading'}
          >
            Refresh
          </button>
        </div>
      </section>

      {loadState.status === 'loading' ? (
        <div className="wa-skeleton-stack" aria-busy="true" aria-label="Loading album details">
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
                onClick={() => void loadAlbum(page)}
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
          {pendingTargets.length > 0 ? (
            <div className="alert alert-info" role="status">
              Verifying {pendingTargets.length} uploaded photo
              {pendingTargets.length === 1 ? '' : 's'} and adding to &ldquo;{loadState.album.name}
              &rdquo; once ready...
            </div>
          ) : null}

          {processingError ? (
            <div className="alert alert-danger wa-banner-with-action" role="alert">
              <span>{processingError}</span>
              <button
                type="button"
                className="btn btn-compact"
                onClick={() => setProcessingError(null)}
              >
                Dismiss
              </button>
            </div>
          ) : null}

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
                <Avatar label={loadState.album.createdBy} size="sm" kind="user" />
                <div className="wa-ledger-copy">
                  <h2 className="wa-receipt-title">{loadState.album.name}</h2>
                  <p className="wa-ledger-subline">
                    Created by <strong>{loadState.album.createdBy}</strong> ·{' '}
                    {formatIsoDateTime(loadState.album.createdAt)}
                  </p>
                </div>
              </div>
              <Badge tone="info">
                {loadState.album.totalElements}{' '}
                {loadState.album.totalElements === 1 ? 'photo' : 'photos'}
              </Badge>
            </div>

            {loadState.album.description ? (
              <p className="detail-note">{loadState.album.description}</p>
            ) : null}

            <div className="wa-receipt-actions">
              <button
                type="button"
                className="btn btn-compact btn-primary"
                onClick={() => setIsUploadDialogOpen(true)}
              >
                + Upload Photos to Album
              </button>
              <button
                type="button"
                className="btn btn-compact btn-danger"
                onClick={() => setShowDeleteAlbumDialog(true)}
                disabled={isDeletingAlbum}
              >
                Delete Album
              </button>
            </div>
          </article>

          <Card>
            <div className="wa-card-header-bar">
              <div>
                <h2 className="card-title">Album Photos ({loadState.album.totalElements})</h2>
                <p className="detail-note">
                  Select a photo for full-screen view or original download.
                </p>
              </div>
              <Badge tone="info">
                Page {loadState.album.page + 1} of {Math.max(1, loadState.album.totalPages)}
              </Badge>
            </div>

            {loadState.album.items.length === 0 ? (
              <div className="empty-state" role="status">
                <Badge tone="info">Empty</Badge>
                <h3 className="empty-state-title">This album has no photos yet</h3>
                <p className="empty-state-text">
                  Upload new photos directly into this album or pick existing group photos below.
                </p>
                <div className="action-row">
                  <button
                    type="button"
                    className="btn btn-primary"
                    onClick={() => setIsUploadDialogOpen(true)}
                  >
                    + Upload Photos
                  </button>
                </div>
              </div>
            ) : (
              <>
                <div className="wa-media-grid">
                  {albumLightboxCandidates.map((candidate) => {
                    const item = loadState.album.items.find(
                      (a) => a.mediaAssetId === candidate.mediaAssetId,
                    )!;
                    const thumbUrl = candidate.initialPreviewUrl;
                    return (
                      <article key={item.mediaAssetId} className="wa-media-tile">
                        <button
                          type="button"
                          className="wa-media-thumb-btn"
                          onClick={() => setPreviewItem(candidate)}
                          aria-label={`Preview ${item.caption ?? item.originalFilename}`}
                        >
                          {thumbUrl ? (
                            <SafeImage
                              src={thumbUrl}
                              alt={item.caption ?? item.originalFilename}
                              className="media-thumb-img"
                              loading="lazy"
                            />
                          ) : (
                            <div className="media-thumb-fallback">
                              <span className="cell-mono">{item.contentType}</span>
                              <span>
                                {item.width && item.height
                                  ? `${item.width} × ${item.height}`
                                  : 'Preview URL unavailable'}
                              </span>
                            </div>
                          )}
                        </button>

                        <div className="wa-media-tile-body">
                          <h3 className="wa-media-tile-title" title={item.originalFilename}>
                            {item.caption ? item.caption : item.originalFilename}
                          </h3>
                          <p className="wa-media-tile-sub">
                            Added by {item.addedBy} · {formatBytes(item.sizeBytes)}
                          </p>
                          <div className="wa-media-tile-footer">
                            <Link
                              to={`/media/${encodeURIComponent(item.mediaAssetId)}?groupId=${encodeURIComponent(loadState.album.groupId)}`}
                              className="wa-activity-link"
                            >
                              Details
                            </Link>
                            <button
                              type="button"
                              className="btn btn-compact btn-danger"
                              onClick={() => setPendingRemoveItem(item)}
                            >
                              Remove from Album
                            </button>
                          </div>
                        </div>
                      </article>
                    );
                  })}
                </div>

                {loadState.album.totalPages > 1 ? (
                  <div className="pagination-bar">
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={page <= 0}
                      onClick={() => setPage((prev) => Math.max(0, prev - 1))}
                    >
                      Previous Page
                    </button>
                    <span className="cell-mono">
                      Page {loadState.album.page + 1} / {loadState.album.totalPages}
                    </span>
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={!loadState.album.hasNext}
                      onClick={() => setPage((prev) => prev + 1)}
                    >
                      Next Page
                    </button>
                  </div>
                ) : null}
              </>
            )}
          </Card>

          <Card title="Add Existing Group Photos">
            {availablePhotosToAdd.length > 0 ? (
              <div className="cu-album-picker-section">
                <p className="detail-note" style={{ marginTop: 0 }}>
                  Click any verified group photo below to add it to this album without copying bytes:
                </p>
                <div className="cu-album-picker-grid">
                  {availablePhotosToAdd.map((opt) => {
                    const thumbUrl = thumbnailUrls[opt.mediaAssetId] ?? null;
                    return (
                      <button
                        key={opt.mediaAssetId}
                        type="button"
                        className="cu-album-picker-card"
                        disabled={isAddingItem}
                        onClick={() => void addMediaByAssetId(opt.mediaAssetId)}
                      >
                        <div className="cu-album-picker-thumb">
                          {thumbUrl ? (
                            <SafeImage
                              src={thumbUrl}
                              alt={opt.caption ?? opt.originalFilename}
                              className="media-thumb-img"
                            />
                          ) : (
                            <span className="cell-mono">{opt.contentType}</span>
                          )}
                        </div>
                        <div className="cu-album-picker-copy">
                          <strong title={opt.originalFilename}>
                            {opt.caption ? opt.caption : opt.originalFilename}
                          </strong>
                          <span>{formatBytes(opt.sizeBytes)} · + Add</span>
                        </div>
                      </button>
                    );
                  })}
                </div>

                <div className="form-grid-2" style={{ marginTop: '0.75rem' }}>
                  <div className="field-group">
                    <label htmlFor={mediaSelectId}>Or select from list</label>
                    <div className="wa-input-with-chip">
                      <select
                        id={mediaSelectId}
                        value={selectedExistingId}
                        disabled={isAddingItem}
                        onChange={(e) => setSelectedExistingId(e.target.value)}
                      >
                        <option value="">Choose a group photo...</option>
                        {availablePhotosToAdd.map((opt) => (
                          <option key={opt.mediaAssetId} value={opt.mediaAssetId}>
                            {opt.caption
                              ? `${opt.caption} (${opt.originalFilename})`
                              : opt.originalFilename}{' '}
                            ({formatBytes(opt.sizeBytes)})
                          </option>
                        ))}
                      </select>
                      <button
                        type="button"
                        className="btn btn-compact btn-primary"
                        disabled={!selectedExistingId || isAddingItem}
                        onClick={() => void addMediaByAssetId(selectedExistingId)}
                      >
                        Add
                      </button>
                    </div>
                  </div>
                </div>
              </div>
            ) : (
              <p className="detail-note" style={{ marginTop: 0 }}>
                {loadState.groupMediaOptions.length === 0
                  ? 'Upload photos directly into this album using the Upload Photos button above.'
                  : 'All currently loaded group photos are already in this album.'}
              </p>
            )}
          </Card>

          <ConfirmDialog
            open={pendingRemoveItem !== null}
            title="Remove Photo from Album"
            description={
              pendingRemoveItem
                ? `Remove "${pendingRemoveItem.originalFilename}" from "${loadState.album.name}"? The underlying photo remains in the group gallery.`
                : ''
            }
            confirmLabel="Remove from Album"
            cancelLabel="Keep in Album"
            isSubmitting={isRemovingItem}
            onConfirm={() => void handleConfirmRemoveItem()}
            onCancel={() => setPendingRemoveItem(null)}
          />

          <ConfirmDialog
            open={showDeleteAlbumDialog}
            title="Delete Album"
            description={`Delete album "${loadState.album.name}"? Only the album grouping is deleted; underlying photos and MinIO objects remain intact.`}
            confirmLabel="Delete Album"
            cancelLabel="Keep Album"
            isSubmitting={isDeletingAlbum}
            onConfirm={() => void handleConfirmDeleteAlbum()}
            onCancel={() => setShowDeleteAlbumDialog(false)}
          />

          <MediaPreviewDialog
            item={previewItem}
            items={albumLightboxCandidates}
            onSelectItem={setPreviewItem}
            onClose={() => setPreviewItem(null)}
            onDeleted={() => {
              setPreviewItem(null);
              void loadAlbum(page);
            }}
          />
        </>
      ) : null}

      {cachedAlbumSummary ? (
        <UploadMediaDialog
          open={isUploadDialogOpen}
          groupId={cachedAlbumSummary.groupId}
          groupAlbums={[cachedAlbumSummary]}
          defaultAlbumId={cachedAlbumSummary.albumId}
          lockAlbumDestination
          onClose={() => setIsUploadDialogOpen(false)}
          onUploadCompleted={handleUploadCompleted}
          onAlbumAssociationComplete={handleAlbumAssetsAssociated}
          onPendingHandoff={handlePendingHandoff}
        />
      ) : null}
    </div>
  );
}
