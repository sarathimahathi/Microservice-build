import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { SafeImage } from '@/components/ui/SafeImage';
import { formatIsoDateTime } from '@/features/expenses/expenseValidation';
import {
  buildGroupRouteWithQuery,
  formatGroupDisplayName,
} from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import {
  associateReadyAssetsWithAlbum,
  fetchAlbumCoverMediaCandidates,
  validateAlbumDestinationForGroup,
  type PendingUploadTarget,
} from '@/features/media/albumUploadCoordinator';
import { CreateAlbumDialog } from '@/features/media/CreateAlbumDialog';
import {
  MediaPreviewDialog,
  type MediaPreviewCandidate,
} from '@/features/media/MediaPreviewDialog';
import { watchMediaProcessingBatch } from '@/features/media/mediaProcessingTracker';
import {
  filterMediaGalleryItems,
  summarizeStorageQuota,
} from '@/features/media/mediaUiModel';
import {
  describeMediaApiError,
  formatBytes,
  validateMediaGroupId,
} from '@/features/media/mediaValidation';
import { fetchPreferredThumbnailMap } from '@/features/media/thumbnailLoader';
import { UploadMediaDialog } from '@/features/media/UploadMediaDialog';
import { mediaApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type {
  AlbumListResponse,
  AlbumResponse,
  CompleteUploadResponse,
  MediaGalleryResponse,
  StorageUsageResponse,
} from '@/types/media';

type MediaPageLoadState =
  | { status: 'no-group' }
  | { status: 'loading' }
  | {
      status: 'ready';
      gallery: MediaGalleryResponse;
      albums: AlbumListResponse;
      usage: StorageUsageResponse;
    }
  | { status: 'error'; title: string; message: string; isBoundaryUnavailable: boolean };

const GALLERY_PAGE_SIZE = 12;
const ALBUMS_PAGE_SIZE = 10;

export function MediaPage() {
  const { activeGroupId, activeGroupDetails, syncGroupFromUrl, setMobilePane, setDevToolsOpen } =
    useGroupWorkspace();
  const [searchParams] = useSearchParams();
  const urlGroupId = (searchParams.get('groupId') ?? '').trim();
  const effectiveGroupId = urlGroupId || activeGroupId;

  const [trackedGroupId, setTrackedGroupId] = useState(effectiveGroupId);
  const [mediaPage, setMediaPage] = useState(0);
  const [albumPage, setAlbumPage] = useState(0);
  if (trackedGroupId !== effectiveGroupId) {
    setTrackedGroupId(effectiveGroupId);
    setMediaPage(0);
    setAlbumPage(0);
  }

  const [loadState, setLoadState] = useState<MediaPageLoadState>(
    effectiveGroupId ? { status: 'loading' } : { status: 'no-group' },
  );
  const [thumbnailUrls, setThumbnailUrls] = useState<Record<string, string>>({});
  const [albumCoverUrls, setAlbumCoverUrls] = useState<Record<string, string>>({});
  const [gallerySearch, setGallerySearch] = useState('');

  const [isUploadDialogOpen, setIsUploadDialogOpen] = useState(false);
  const [isCreateAlbumOpen, setIsCreateAlbumOpen] = useState(false);
  const [previewItem, setPreviewItem] = useState<MediaPreviewCandidate | null>(null);
  const [pendingTargets, setPendingTargets] = useState<PendingUploadTarget[]>([]);
  const [processingFailureNotice, setProcessingFailureNotice] = useState<string | null>(null);
  const refreshedReadyIdsRef = useRef<Set<string>>(new Set());
  const associatedAlbumIdsRef = useRef<Set<string>>(new Set());

  if (trackedGroupId !== effectiveGroupId && pendingTargets.length > 0) {
    setPendingTargets([]);
    setProcessingFailureNotice(null);
  }

  const [actionSuccess, setActionSuccess] = useState<string | null>(null);

  useEffect(() => {
    if (urlGroupId) {
      syncGroupFromUrl(urlGroupId);
    }
  }, [urlGroupId, syncGroupFromUrl]);

  const loadGroupMediaWorkspace = useCallback(
    async (
      groupId: string,
      requestedMediaPage: number,
      requestedAlbumPage: number,
      signal?: AbortSignal,
    ) => {
      if (!groupId) {
        setLoadState({ status: 'no-group' });
        return;
      }

      const groupValidationError = validateMediaGroupId(groupId);
      if (groupValidationError) {
        setLoadState({
          status: 'error',
          title: 'Invalid Group Identifier',
          message: groupValidationError,
          isBoundaryUnavailable: false,
        });
        return;
      }

      setLoadState({ status: 'loading' });
      try {
        const [gallery, albums, usage] = await Promise.all([
          mediaApi.listGroupMedia(
            groupId,
            { page: requestedMediaPage, size: GALLERY_PAGE_SIZE },
            { signal },
          ),
          mediaApi.listGroupAlbums(
            groupId,
            { page: requestedAlbumPage, size: ALBUMS_PAGE_SIZE },
            { signal },
          ),
          mediaApi.getGroupStorageUsage(groupId, { signal }),
        ]);
        if (signal?.aborted) {
          return;
        }
        setLoadState({ status: 'ready', gallery, albums, usage });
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
    [],
  );

  useEffect(() => {
    if (!effectiveGroupId) {
      setLoadState({ status: 'no-group' });
      setThumbnailUrls({});
      return;
    }

    const controller = new AbortController();
    void loadGroupMediaWorkspace(effectiveGroupId, mediaPage, albumPage, controller.signal);
    return () => controller.abort();
  }, [effectiveGroupId, mediaPage, albumPage, loadGroupMediaWorkspace]);

  useEffect(() => {
    if (loadState.status !== 'ready') {
      return;
    }

    const itemsWithVariants = loadState.gallery.items.filter(
      (item) => item.availableThumbnailVariants.length > 0,
    );
    if (itemsWithVariants.length === 0) {
      setThumbnailUrls({});
      return;
    }

    const controller = new AbortController();
    let active = true;

    void fetchPreferredThumbnailMap(itemsWithVariants, controller.signal).then((resolvedMap) => {
      if (!active || controller.signal.aborted) {
        return;
      }
      setThumbnailUrls(resolvedMap);
    });

    return () => {
      active = false;
      controller.abort();
    };
  }, [loadState]);

  // Resolve representative first-photo thumbnails for non-empty group albums.
  useEffect(() => {
    if (loadState.status !== 'ready') {
      setAlbumCoverUrls({});
      return;
    }
    const nonEmptyAlbums = loadState.albums.albums.filter((album) => album.mediaCount > 0);
    if (nonEmptyAlbums.length === 0) {
      setAlbumCoverUrls({});
      return;
    }

    const controller = new AbortController();
    let active = true;

    void fetchAlbumCoverMediaCandidates(nonEmptyAlbums, controller.signal)
      .then(async (coverCandidates) => {
        if (!active || controller.signal.aborted) {
          return;
        }
        const uniqueMedia = Array.from(
          new Map(
            Object.values(coverCandidates).map((item) => [item.mediaAssetId, item]),
          ).values(),
        );
        if (uniqueMedia.length === 0) {
          setAlbumCoverUrls({});
          return;
        }
        const thumbMap = await fetchPreferredThumbnailMap(uniqueMedia, controller.signal);
        if (!active || controller.signal.aborted) {
          return;
        }
        const resolvedCovers: Record<string, string> = {};
        for (const [albumId, mediaCandidate] of Object.entries(coverCandidates)) {
          const url = thumbMap[mediaCandidate.mediaAssetId];
          if (url) {
            resolvedCovers[albumId] = url;
          }
        }
        setAlbumCoverUrls(resolvedCovers);
      })
      .catch(() => {
        if (active) {
          setAlbumCoverUrls({});
        }
      });

    return () => {
      active = false;
      controller.abort();
    };
  }, [loadState]);

  const handleAssetsReady = useCallback(
    (readyAssetIds: string[]) => {
      if (!effectiveGroupId || readyAssetIds.length === 0) {
        return;
      }
      const unseenReady = readyAssetIds.filter((id) => !refreshedReadyIdsRef.current.has(id));
      if (unseenReady.length === 0) {
        return;
      }
      unseenReady.forEach((id) => refreshedReadyIdsRef.current.add(id));
      setPendingTargets((prev) => prev.filter((item) => !unseenReady.includes(item.mediaAssetId)));
      setMediaPage(0);
      setActionSuccess(
        unseenReady.length === 1
          ? 'Uploaded photo verified CLEAN and added to the gallery.'
          : `${unseenReady.length} uploaded photos verified CLEAN and added to the gallery.`,
      );
      void loadGroupMediaWorkspace(effectiveGroupId, 0, albumPage);
    },
    [albumPage, effectiveGroupId, loadGroupMediaWorkspace],
  );

  // Continue watching any uploaded assets handed off when the upload dialog closed early,
  // including associating ready photos with any selected destination album for this group.
  const pendingKey = pendingTargets
    .map((item) => `${item.mediaAssetId}:${item.targetAlbumId ?? ''}`)
    .join(',');

  const loadedAlbumsForGroup = useMemo(
    () => (loadState.status === 'ready' ? loadState.albums.albums : []),
    [loadState],
  );

  useEffect(() => {
    if (!effectiveGroupId || !pendingKey) {
      return;
    }
    const controller = new AbortController();
    const targetIds = pendingTargets.map((t) => t.mediaAssetId);
    const targetAlbumByAsset = new Map(
      pendingTargets.map((t) => [t.mediaAssetId, t.targetAlbumId]),
    );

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
          setProcessingFailureNotice(
            update.errorMessage ?? 'An uploaded image could not be processed.',
          );
        }
      },
      onReadyAssets: async (readyIds) => {
        // Associate ready items into any same-group album selected at upload time.
        const byAlbum = new Map<string, string[]>();
        for (const id of readyIds) {
          const requestedAlbumId = targetAlbumByAsset.get(id);
          const validated = validateAlbumDestinationForGroup(
            requestedAlbumId,
            loadedAlbumsForGroup,
            effectiveGroupId,
          );
          if (validated) {
            const list = byAlbum.get(validated.albumId) ?? [];
            list.push(id);
            byAlbum.set(validated.albumId, list);
          }
        }
        for (const [albumId, ids] of byAlbum.entries()) {
          await associateReadyAssetsWithAlbum({
            albumId,
            groupId: effectiveGroupId,
            readyAssetIds: ids,
            associatedSet: associatedAlbumIdsRef.current,
            signal: controller.signal,
          });
        }
        if (!controller.signal.aborted) {
          handleAssetsReady(readyIds);
        }
      },
    });

    return () => {
      controller.abort();
    };
  }, [effectiveGroupId, handleAssetsReady, loadedAlbumsForGroup, pendingKey, pendingTargets]);

  const handleAlbumCreated = (created: AlbumResponse) => {
    setIsCreateAlbumOpen(false);
    setActionSuccess(`Created album "${created.name}".`);
    setAlbumPage(0);
    void loadGroupMediaWorkspace(effectiveGroupId, mediaPage, 0);
  };

  const handleUploadCompleted = (result: CompleteUploadResponse) => {
    setProcessingFailureNotice(null);
    if (result.mediaStatus === 'READY' && result.scanStatus === 'CLEAN') {
      handleAssetsReady([result.mediaAssetId]);
      return;
    }
    setActionSuccess('Upload received and queued for safety verification.');
  };

  const handleAlbumAssociationComplete = useCallback(() => {
    if (effectiveGroupId) {
      void loadGroupMediaWorkspace(effectiveGroupId, 0, albumPage);
    }
  }, [albumPage, effectiveGroupId, loadGroupMediaWorkspace]);

  const handlePendingHandoff = useCallback((handedOffTargets: PendingUploadTarget[]) => {
    if (handedOffTargets.length === 0) {
      return;
    }
    setPendingTargets((prev) => {
      const byId = new Map(prev.map((item) => [item.mediaAssetId, item]));
      for (const item of handedOffTargets) {
        if (!refreshedReadyIdsRef.current.has(item.mediaAssetId)) {
          byId.set(item.mediaAssetId, item);
        }
      }
      return Array.from(byId.values());
    });
  }, []);

  const quotaSummary = useMemo(
    () => (loadState.status === 'ready' ? summarizeStorageQuota(loadState.usage) : null),
    [loadState],
  );

  const groupTitle = effectiveGroupId
    ? (activeGroupDetails?.name ?? formatGroupDisplayName(effectiveGroupId))
    : 'Shared Media & Albums';

  const filteredGalleryItems = useMemo(
    () =>
      loadState.status === 'ready'
        ? filterMediaGalleryItems(loadState.gallery.items, gallerySearch)
        : [],
    [loadState, gallerySearch],
  );

  const galleryLightboxCandidates = useMemo<MediaPreviewCandidate[]>(
    () =>
      filteredGalleryItems.map((item) => ({
        mediaAssetId: item.mediaAssetId,
        groupId: item.groupId,
        uploadedBy: item.uploadedBy,
        originalFilename: item.originalFilename,
        contentType: item.contentType,
        sizeBytes: item.sizeBytes,
        width: item.width,
        height: item.height,
        caption: item.caption,
        createdAt: item.createdAt,
        initialPreviewUrl: thumbnailUrls[item.mediaAssetId] ?? null,
      })),
    [filteredGalleryItems, thumbnailUrls],
  );

  return (
    <div className="dashboard-stack">
      <section className="wa-section-banner">
        <div className="wa-section-banner-copy">
          <h1 className="wa-section-title">Shared Media &amp; Albums</h1>
          <p className="wa-section-subtitle">
            {effectiveGroupId
              ? `${groupTitle} · Photos, uploads, and albums`
              : 'Select a group to view its shared gallery and albums.'}
          </p>
        </div>

        <div className="page-actions-row">
          <Link
            to={buildGroupRouteWithQuery('/dashboard', effectiveGroupId)}
            className="btn btn-compact"
          >
            &larr; Back to Timeline
          </Link>
          <button
            type="button"
            className="btn btn-compact"
            disabled={!effectiveGroupId}
            onClick={() => setIsCreateAlbumOpen(true)}
          >
            + Create Album
          </button>
          <button
            type="button"
            className="btn btn-compact btn-primary"
            disabled={!effectiveGroupId}
            onClick={() => setIsUploadDialogOpen(true)}
          >
            + Share Photos
          </button>
        </div>
      </section>

      {pendingTargets.length > 0 ? (
        <div className="alert alert-info wa-banner-with-action" role="status">
          <span>
            Verifying {pendingTargets.length} uploaded photo
            {pendingTargets.length === 1 ? '' : 's'} (ClamAV &amp; thumbnail processing).
            Gallery refreshes automatically once ready.
          </span>
        </div>
      ) : null}

      {processingFailureNotice ? (
        <div className="alert alert-danger wa-banner-with-action" role="alert">
          <span>{processingFailureNotice}</span>
          <button
            type="button"
            className="btn btn-compact"
            onClick={() => setProcessingFailureNotice(null)}
          >
            Dismiss
          </button>
        </div>
      ) : null}

      {actionSuccess ? (
        <div className="alert alert-success wa-banner-with-action" role="status">
          <span>{actionSuccess}</span>
          <button
            type="button"
            className="btn btn-compact"
            onClick={() => setActionSuccess(null)}
          >
            Dismiss
          </button>
        </div>
      ) : null}

      {loadState.status === 'no-group' ? (
        <Card title="Shared Media Gallery">
          <div className="empty-state" role="status">
            <h3 className="empty-state-title">No group selected</h3>
            <p className="empty-state-text">
              Choose a group from the conversation list to browse shared photos and albums.
            </p>
            <div className="action-row">
              <button
                type="button"
                className="btn btn-primary wa-mobile-only-inline"
                onClick={() => setMobilePane('list')}
              >
                Browse Groups
              </button>
              <button
                type="button"
                className="btn"
                onClick={() => setDevToolsOpen(true)}
              >
                Open Group by ID
              </button>
            </div>
          </div>
        </Card>
      ) : null}

      {loadState.status === 'loading' ? (
        <div className="wa-skeleton-stack" aria-busy="true" aria-label="Loading media workspace">
          {[1, 2, 3].map((slot) => (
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
                className="btn btn-compact"
                onClick={() => void loadGroupMediaWorkspace(effectiveGroupId, mediaPage, albumPage)}
              >
                Retry
              </button>
            </div>
          </div>
        </Card>
      ) : null}

      {loadState.status === 'ready' && quotaSummary ? (
        <>
          <section className="wa-quota-card" aria-label="Group storage quota">
            <div className="wa-card-header-bar">
              <div>
                <h2 className="card-title">Storage Quota</h2>
                <p className="detail-note">
                  Updated {formatIsoDateTime(loadState.usage.updatedAt)} ·{' '}
                  {loadState.usage.assetCount} active asset
                  {loadState.usage.assetCount === 1 ? '' : 's'}
                </p>
              </div>
              <Badge
                tone={
                  quotaSummary.level === 'warning'
                    ? 'danger'
                    : quotaSummary.level === 'elevated'
                      ? 'warning'
                      : 'info'
                }
              >
                {quotaSummary.badgeLabel}
              </Badge>
            </div>

            {quotaSummary.usedPercent !== null ? (
              <div className="quota-meter-row">
                <progress
                  className="quota-progress"
                  max={100}
                  value={quotaSummary.usedPercent}
                  aria-label="Group storage usage percentage"
                />
                <span className="cell-mono">{quotaSummary.usedPercentLabel}</span>
              </div>
            ) : null}

            <div className="wa-summary-chips">
              <span className="wa-summary-chip">
                Used: <strong>{quotaSummary.usedText}</strong>
              </span>
              <span className="wa-summary-chip">
                Reserved: <strong>{quotaSummary.reservedText}</strong>
              </span>
              <span className="wa-summary-chip wa-summary-chip-accent">
                Available: <strong>{quotaSummary.availableText}</strong>
              </span>
              <span className="wa-summary-chip">
                Limit: <strong>{quotaSummary.limitText}</strong>
              </span>
            </div>
          </section>

          <Card>
            <div className="wa-card-header-bar">
              <div>
                <h2 className="card-title">Photos ({loadState.gallery.totalElements})</h2>
                <p className="detail-note">
                  Select any photo to open the full-screen viewer.
                </p>
              </div>
              <Badge tone="info">
                Page {loadState.gallery.page + 1} of {Math.max(1, loadState.gallery.totalPages)}
              </Badge>
            </div>

            {loadState.gallery.items.length > 0 ? (
              <search className="wa-filter-toolbar">
                <form className="wa-filter-form" onSubmit={(event) => event.preventDefault()}>
                  <label htmlFor="media-gallery-search" className="sr-only">
                    Filter photos by filename, caption, or uploader
                  </label>
                  <input
                    id="media-gallery-search"
                    type="search"
                    className="wa-search-input"
                    value={gallerySearch}
                    placeholder="Filter loaded photos by filename, caption, or uploader..."
                    onChange={(event) => setGallerySearch(event.target.value)}
                  />
                </form>
                {gallerySearch.trim() ? (
                  <button
                    type="button"
                    className="btn btn-compact"
                    onClick={() => setGallerySearch('')}
                  >
                    Clear
                  </button>
                ) : null}
              </search>
            ) : null}

            {loadState.gallery.items.length === 0 ? (
              <div className="empty-state" role="status">
                <Badge tone="info">Empty</Badge>
                <h3 className="empty-state-title">No shared photos yet</h3>
                <p className="empty-state-text">
                  Only images passing format checks and ClamAV malware scanning (<code>READY</code>{' '}
                  / <code>CLEAN</code>) appear here.
                </p>
                <div className="action-row">
                  <button
                    type="button"
                    className="btn btn-primary"
                    onClick={() => setIsUploadDialogOpen(true)}
                  >
                    + Share First Photos
                  </button>
                </div>
              </div>
            ) : filteredGalleryItems.length === 0 ? (
              <div className="empty-state" role="status">
                <Badge tone="info">No Matches</Badge>
                <h3 className="empty-state-title">No loaded photos match your filter</h3>
                <p className="empty-state-text">
                  Try clearing your search query to view all {loadState.gallery.items.length} loaded
                  photos on this page.
                </p>
              </div>
            ) : (
              <>
                <div className="wa-media-grid">
                  {galleryLightboxCandidates.map((candidate) => {
                    const thumbUrl = candidate.initialPreviewUrl;
                    return (
                      <article key={candidate.mediaAssetId} className="wa-media-tile">
                        <button
                          type="button"
                          className="wa-media-thumb-btn"
                          onClick={() => setPreviewItem(candidate)}
                          aria-label={`Preview ${candidate.caption ?? candidate.originalFilename}`}
                        >
                          {thumbUrl ? (
                            <SafeImage
                              src={thumbUrl}
                              alt={candidate.caption ?? candidate.originalFilename}
                              className="media-thumb-img"
                              loading="lazy"
                            />
                          ) : (
                            <div className="media-thumb-fallback">
                              <span className="cell-mono">{candidate.contentType}</span>
                              <span>
                                {candidate.width && candidate.height
                                  ? `${candidate.width} × ${candidate.height}`
                                  : 'Preview URL loading'}
                              </span>
                            </div>
                          )}
                          <span className="wa-media-tile-status">
                            <Badge tone="success">READY</Badge>
                          </span>
                        </button>

                        <div className="wa-media-tile-body">
                          <h3 className="wa-media-tile-title" title={candidate.originalFilename}>
                            {candidate.caption ? candidate.caption : candidate.originalFilename}
                          </h3>
                          <p className="wa-media-tile-sub">
                            {candidate.caption ? `${candidate.originalFilename} · ` : ''}
                            {formatBytes(candidate.sizeBytes)}
                          </p>
                          <div className="wa-media-tile-footer">
                            <span className="wa-media-tile-uploader">
                              <Avatar label={candidate.uploadedBy} size="sm" kind="user" />
                              <span>{candidate.uploadedBy}</span>
                            </span>
                            <Link
                              to={`/media/${encodeURIComponent(candidate.mediaAssetId)}?groupId=${encodeURIComponent(effectiveGroupId)}`}
                              className="wa-activity-link"
                            >
                              Details
                            </Link>
                          </div>
                        </div>
                      </article>
                    );
                  })}
                </div>

                {loadState.gallery.totalPages > 1 ? (
                  <div className="pagination-bar">
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={mediaPage <= 0}
                      onClick={() => setMediaPage((prev) => Math.max(0, prev - 1))}
                    >
                      Previous Page
                    </button>
                    <span className="cell-mono">
                      Page {loadState.gallery.page + 1} / {loadState.gallery.totalPages}
                    </span>
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={!loadState.gallery.hasNext}
                      onClick={() => setMediaPage((prev) => prev + 1)}
                    >
                      Next Page
                    </button>
                  </div>
                ) : null}
              </>
            )}
          </Card>

          <Card>
            <div className="wa-card-header-bar">
              <div>
                <h2 className="card-title">Albums ({loadState.albums.totalElements})</h2>
                <p className="detail-note">
                  Shared group albums for trips, events, and memories.
                </p>
              </div>
              <div className="page-actions-row">
                <button
                  type="button"
                  className="btn btn-compact btn-primary"
                  onClick={() => setIsCreateAlbumOpen(true)}
                >
                  + Create Album
                </button>
                <Badge tone="info">
                  Page {loadState.albums.page + 1} of {Math.max(1, loadState.albums.totalPages)}
                </Badge>
              </div>
            </div>

            {loadState.albums.albums.length === 0 ? (
              <div className="empty-state" role="status">
                <Badge tone="info">Empty</Badge>
                <h3 className="empty-state-title">No albums created yet</h3>
                <p className="empty-state-text">
                  Create a group album to collect related receipts or event photos.
                </p>
                <div className="action-row">
                  <button
                    type="button"
                    className="btn btn-compact btn-primary"
                    onClick={() => setIsCreateAlbumOpen(true)}
                  >
                    + Create Album
                  </button>
                </div>
              </div>
            ) : (
              <>
                <div className="wa-album-grid">
                  {loadState.albums.albums.map((album) => {
                    const coverUrl = albumCoverUrls[album.albumId] ?? null;
                    const albumHref = `/albums/${encodeURIComponent(album.albumId)}?groupId=${encodeURIComponent(effectiveGroupId)}`;
                    return (
                      <article key={album.albumId} className="wa-album-tile cu-album-card">
                        <Link
                          to={albumHref}
                          className="cu-album-cover-link"
                          aria-label={`Open album ${album.name}`}
                        >
                          {coverUrl ? (
                            <SafeImage
                              src={coverUrl}
                              alt={`Cover photo for ${album.name}`}
                              className="media-thumb-img"
                              loading="eager"
                            />
                          ) : (
                            <div className="cu-album-cover-empty">
                              <span>{album.mediaCount > 0 ? 'Album preview' : 'Empty album'}</span>
                            </div>
                          )}
                          <span className="cu-album-count-pill">
                            {album.mediaCount} {album.mediaCount === 1 ? 'photo' : 'photos'}
                          </span>
                        </Link>
                        <div className="wa-album-tile-top">
                          <h3 className="media-card-filename" title={album.name}>
                            {album.name}
                          </h3>
                        </div>
                        <p className="media-card-caption">
                          {album.description ? album.description : 'No description.'}
                        </p>
                        <div className="wa-media-tile-footer">
                          <span className="wa-media-tile-uploader">
                            <Avatar label={album.createdBy} size="sm" kind="user" />
                            <span>{album.createdBy}</span>
                          </span>
                          <Link to={albumHref} className="btn btn-compact">
                            Open Album
                          </Link>
                        </div>
                      </article>
                    );
                  })}
                </div>

                {loadState.albums.totalPages > 1 ? (
                  <div className="pagination-bar">
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={albumPage <= 0}
                      onClick={() => setAlbumPage((prev) => Math.max(0, prev - 1))}
                    >
                      Previous Page
                    </button>
                    <span className="cell-mono">
                      Page {loadState.albums.page + 1} / {loadState.albums.totalPages}
                    </span>
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={!loadState.albums.hasNext}
                      onClick={() => setAlbumPage((prev) => prev + 1)}
                    >
                      Next Page
                    </button>
                  </div>
                ) : null}
              </>
            )}
          </Card>
        </>
      ) : null}

      {effectiveGroupId ? (
        <>
          <UploadMediaDialog
            open={isUploadDialogOpen}
            groupId={effectiveGroupId}
            groupAlbums={loadedAlbumsForGroup}
            onClose={() => setIsUploadDialogOpen(false)}
            onUploadCompleted={handleUploadCompleted}
            onAssetReady={handleAssetsReady}
            onAlbumAssociationComplete={handleAlbumAssociationComplete}
            onPendingHandoff={handlePendingHandoff}
          />
          <CreateAlbumDialog
            open={isCreateAlbumOpen}
            groupId={effectiveGroupId}
            onClose={() => setIsCreateAlbumOpen(false)}
            onCreated={handleAlbumCreated}
          />
        </>
      ) : null}

      <MediaPreviewDialog
        item={previewItem}
        items={galleryLightboxCandidates}
        onSelectItem={setPreviewItem}
        onClose={() => setPreviewItem(null)}
        onDeleted={() => {
          setPreviewItem(null);
          setActionSuccess('Deleted photo from gallery and released group storage quota.');
          void loadGroupMediaWorkspace(effectiveGroupId, mediaPage, albumPage);
        }}
      />
    </div>
  );
}
