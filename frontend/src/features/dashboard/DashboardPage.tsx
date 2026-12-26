import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import circleUpMark from '@/assets/circleup-mark.svg';
import { ActivityCard } from '@/components/ui/ActivityCard';
import { Card } from '@/components/ui/Card';
import { useAuth } from '@/features/auth/AuthContext';
import {
  buildGroupActivityTimeline,
  formatTimelineCurrency,
} from '@/features/dashboard/groupActivityTimeline';
import { CreateExpenseDialog } from '@/features/expenses/CreateExpenseDialog';
import { describeApiError } from '@/features/expenses/expenseValidation';
import { buildGroupRouteWithQuery } from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import {
  associateReadyAssetsWithAlbum,
  type PendingUploadTarget,
} from '@/features/media/albumUploadCoordinator';
import {
  MediaPreviewDialog,
  type MediaPreviewCandidate,
} from '@/features/media/MediaPreviewDialog';
import { fetchPreferredThumbnailMap } from '@/features/media/thumbnailLoader';
import { watchMediaProcessingBatch } from '@/features/media/mediaProcessingTracker';
import { UploadMediaDialog } from '@/features/media/UploadMediaDialog';
import { expenseApi, mediaApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { BalanceResponse, ExpenseResponse, SettlementResponse } from '@/types/expense';
import type { MediaGalleryItemResponse } from '@/types/media';

interface ActivityFeedState {
  status: 'idle' | 'loading' | 'ready' | 'error';
  expenses: ExpenseResponse[];
  settlements: SettlementResponse[];
  balances: BalanceResponse[];
  media: MediaGalleryItemResponse[];
  thumbnailUrls: Record<string, string>;
  partialErrors: string[];
}

const INITIAL_FEED_STATE: ActivityFeedState = {
  status: 'idle',
  expenses: [],
  settlements: [],
  balances: [],
  media: [],
  thumbnailUrls: {},
  partialErrors: [],
};

export function DashboardPage() {
  const { session } = useAuth();
  const currentUserId = (session?.userId ?? '').trim();
  const {
    activeGroupId,
    activeGroupDetails,
    updateGroupPreview,
    setDevToolsOpen,
    setMobilePane,
  } = useGroupWorkspace();
  const [searchParams] = useSearchParams();

  const [refreshTick, setRefreshTick] = useState(0);
  const [feed, setFeed] = useState<ActivityFeedState>(INITIAL_FEED_STATE);
  const [isUploadOpen, setIsUploadOpen] = useState(false);
  const [isCreateExpenseOpen, setIsCreateExpenseOpen] = useState(false);
  const [previewItem, setPreviewItem] = useState<MediaPreviewCandidate | null>(null);
  const [pendingTargets, setPendingTargets] = useState<PendingUploadTarget[]>([]);
  const notifiedReadyIdsRef = useRef<Set<string>>(new Set());
  const associatedAlbumIdsRef = useRef<Set<string>>(new Set());
  const streamEndRef = useRef<HTMLDivElement>(null);

  const urlGroupId = (searchParams.get('groupId') ?? '').trim();
  const effectiveGroupId = urlGroupId || activeGroupId;

  useEffect(() => {
    setPendingTargets([]);
  }, [effectiveGroupId]);

  const handleTimelineAssetsReady = useCallback((readyIds: string[]) => {
    const unseen = readyIds.filter((id) => !notifiedReadyIdsRef.current.has(id));
    if (unseen.length === 0) {
      return;
    }
    unseen.forEach((id) => notifiedReadyIdsRef.current.add(id));
    setPendingTargets((prev) => prev.filter((item) => !unseen.includes(item.mediaAssetId)));
    setRefreshTick((tick) => tick + 1);
  }, []);

  const handlePendingHandoff = useCallback((handedOffTargets: PendingUploadTarget[]) => {
    if (handedOffTargets.length === 0) {
      return;
    }
    setPendingTargets((prev) => {
      const byId = new Map(prev.map((item) => [item.mediaAssetId, item]));
      for (const item of handedOffTargets) {
        if (!notifiedReadyIdsRef.current.has(item.mediaAssetId)) {
          byId.set(item.mediaAssetId, item);
        }
      }
      return Array.from(byId.values());
    });
  }, []);

  const pendingKey = pendingTargets
    .map((t) => `${t.mediaAssetId}:${t.targetAlbumId ?? ''}`)
    .join(',');

  useEffect(() => {
    if (!effectiveGroupId || !pendingKey) {
      return;
    }
    const controller = new AbortController();
    const targetAlbumByAsset = new Map(
      pendingTargets.map((t) => [t.mediaAssetId, t.targetAlbumId]),
    );
    void watchMediaProcessingBatch({
      mediaAssetIds: pendingTargets.map((t) => t.mediaAssetId),
      signal: controller.signal,
      initialDelayMs: 1000,
      intervalMs: 1400,
      maxAttempts: 20,
      onItemUpdate: (update) => {
        if (update.outcome === 'rejected' || update.outcome === 'error' || update.outcome === 'timeout') {
          setPendingTargets((prev) =>
            prev.filter((item) => item.mediaAssetId !== update.mediaAssetId),
          );
        }
      },
      onReadyAssets: async (readyIds) => {
        for (const id of readyIds) {
          const targetAlbumId = targetAlbumByAsset.get(id);
          if (targetAlbumId) {
            await associateReadyAssetsWithAlbum({
              albumId: targetAlbumId,
              groupId: effectiveGroupId,
              readyAssetIds: [id],
              associatedSet: associatedAlbumIdsRef.current,
              signal: controller.signal,
            });
          }
        }
        if (!controller.signal.aborted) {
          handleTimelineAssetsReady(readyIds);
        }
      },
    });
    return () => controller.abort();
  }, [effectiveGroupId, handleTimelineAssetsReady, pendingKey, pendingTargets]);

  const memberNameByUid = useMemo(() => {
    const map = new Map<string, string>();
    if (activeGroupDetails) {
      for (const m of activeGroupDetails.members) {
        if (m.uid) {
          map.set(m.uid, m.name || m.uid);
        }
      }
    }
    return map;
  }, [activeGroupDetails]);

  const formatActorName = useCallback(
    (uid: string | undefined): string => {
      if (!uid) {
        return '';
      }
      return memberNameByUid.get(uid) ?? uid.replace(/^dev-user-/, '');
    },
    [memberNameByUid],
  );

  const loadGroupStream = useCallback(async (groupId: string, signal?: AbortSignal) => {
    if (!groupId) {
      setFeed(INITIAL_FEED_STATE);
      return;
    }

    setFeed((prev) => ({
      ...prev,
      status: 'loading',
      partialErrors: [],
    }));

    const partialErrors: string[] = [];
    const [expResult, settlementResult, balResult, medResult] = await Promise.allSettled([
      expenseApi.listGroupExpenses(groupId, { signal }),
      expenseApi.listGroupSettlements(groupId, { signal }),
      expenseApi.getGroupBalances(groupId, { signal }),
      mediaApi.listGroupMedia(groupId, { page: 0, size: 18 }, { signal }),
    ]);

    if (signal?.aborted) {
      return;
    }

    const expenses = expResult.status === 'fulfilled' ? expResult.value : [];
    if (expResult.status === 'rejected') {
      if (expResult.reason instanceof ApiClientError && expResult.reason.kind === 'aborted') {
        return;
      }
      partialErrors.push(`Expenses: ${describeApiError(expResult.reason).message}`);
    }

    const settlements = settlementResult.status === 'fulfilled' ? settlementResult.value : [];
    if (settlementResult.status === 'rejected') {
      if (
        settlementResult.reason instanceof ApiClientError &&
        settlementResult.reason.kind === 'aborted'
      ) {
        return;
      }
      partialErrors.push(`Settlements: ${describeApiError(settlementResult.reason).message}`);
    }

    const balances = balResult.status === 'fulfilled' ? balResult.value : [];
    if (balResult.status === 'rejected') {
      if (balResult.reason instanceof ApiClientError && balResult.reason.kind === 'aborted') {
        return;
      }
      partialErrors.push(`Balances: ${describeApiError(balResult.reason).message}`);
    }

    const media = medResult.status === 'fulfilled' ? medResult.value.items : [];
    if (medResult.status === 'rejected') {
      if (medResult.reason instanceof ApiClientError && medResult.reason.kind === 'aborted') {
        return;
      }
      partialErrors.push(`Media: ${describeApiError(medResult.reason).message}`);
    }

    let thumbnailUrls: Record<string, string> = {};
    if (media.length > 0) {
      try {
        thumbnailUrls = await fetchPreferredThumbnailMap(media, signal);
      } catch {
        // Ignore thumbnail errors cleanly.
      }
    }

    if (signal?.aborted) {
      return;
    }

    setFeed({
      status: partialErrors.length === 4 ? 'error' : 'ready',
      expenses,
      settlements,
      balances,
      media,
      thumbnailUrls,
      partialErrors,
    });
  }, []);

  useEffect(() => {
    if (!effectiveGroupId) {
      setFeed(INITIAL_FEED_STATE);
      return;
    }
    const controller = new AbortController();
    void loadGroupStream(effectiveGroupId, controller.signal);
    return () => controller.abort();
  }, [effectiveGroupId, loadGroupStream, refreshTick]);

  const timelineGroups = useMemo(
    () =>
      buildGroupActivityTimeline({
        expenses: feed.expenses,
        settlements: feed.settlements,
        media: feed.media,
        thumbnailUrls: feed.thumbnailUrls,
      }),
    [feed.expenses, feed.settlements, feed.media, feed.thumbnailUrls],
  );

  // Sync latest real activity snippet to the left group list row without inventing content.
  useEffect(() => {
    if (!effectiveGroupId || feed.status !== 'ready') {
      return;
    }
    const lastDay = timelineGroups[timelineGroups.length - 1];
    const lastItem = lastDay?.items[lastDay.items.length - 1];
    if (!lastItem) {
      updateGroupPreview(effectiveGroupId, {
        text: 'No activity yet',
        timeLabel: '',
      });
      return;
    }
    const snippetPrefix =
      lastItem.kind === 'media'
        ? 'Photo: '
        : lastItem.kind === 'settlement'
          ? 'Payment: '
          : '';
    const metricSuffix = lastItem.primaryMetric ? ` · ${lastItem.primaryMetric}` : '';
    updateGroupPreview(effectiveGroupId, {
      text: `${snippetPrefix}${lastItem.title}${metricSuffix}`,
      timeLabel:
        lastDay.dateLabel === 'Today' || lastDay.dateLabel === 'Yesterday'
          ? lastItem.timeOnlyLabel
          : lastDay.dateLabel,
    });
  }, [effectiveGroupId, feed.status, timelineGroups, updateGroupPreview]);

  const lightboxCandidates = useMemo<MediaPreviewCandidate[]>(
    () =>
      feed.media.map((item) => ({
        mediaAssetId: item.mediaAssetId,
        groupId: item.groupId,
        uploadedBy: formatActorName(item.uploadedBy) || item.uploadedBy,
        originalFilename: item.originalFilename,
        contentType: item.contentType,
        sizeBytes: item.sizeBytes,
        width: item.width,
        height: item.height,
        caption: item.caption,
        createdAt: item.createdAt,
        initialPreviewUrl: feed.thumbnailUrls[item.mediaAssetId] ?? null,
      })),
    [feed.media, feed.thumbnailUrls, formatActorName],
  );

  if (!effectiveGroupId) {
    return (
      <div className="wa-empty-welcome-wrap">
        <div className="wa-welcome-card">
          <img src={circleUpMark} alt="" width={60} height={60} />
          <h1 className="wa-welcome-title">CircleUp Workspace</h1>
          <p className="wa-welcome-text">
            Select a group from your conversation list to browse shared photos, expenses, and
            group balances in one place.
          </p>
          <div className="wa-welcome-shortcuts">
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
      </div>
    );
  }

  const totalActivityCount =
    feed.expenses.length + feed.settlements.length + feed.media.length;
  const groupDisplayName = activeGroupDetails?.name ?? effectiveGroupId;

  return (
    <div className="wa-timeline-shell">
      {/* Pinned Slim Balance Summary Strip (inside workspace top edge when balances exist) */}
      {feed.status !== 'loading' && feed.balances.length > 0 ? (
        <div className="wa-pinned-balance-bar" aria-label="Group balances">
          <div className="wa-balance-chips">
            {feed.balances.map((balance) => (
              <span key={`${balance.userId}-${balance.currency}`} className="wa-balance-chip">
                <span>{formatActorName(balance.userId)}</span>
                <span>{balance.netBalanceMinor >= 0 ? 'gets' : 'owes'}</span>
                <strong className="wa-balance-chip-amount">
                  {formatTimelineCurrency(Math.abs(balance.netBalanceMinor), balance.currency)}
                </strong>
              </span>
            ))}
          </div>
          <Link
            to={buildGroupRouteWithQuery('/settlements', effectiveGroupId)}
            className="wa-activity-link"
          >
            Settle balances &rsaquo;
          </Link>
        </div>
      ) : null}

      {/* Scrollable Conversation / Activity Canvas */}
      <div className="wa-timeline-scroll">
        <div className="wa-conversation-stream">
          <ActivityCard
            kind="system"
            title={groupDisplayName}
            subtitle={
              activeGroupDetails
                ? `${activeGroupDetails.members.length} members sharing expenses & photos`
                : 'Group activity timeline'
            }
          />

          {feed.partialErrors.length > 0 ? (
            <Card title="Unable to load some group activity">
              <ul className="wa-error-list">
                {feed.partialErrors.map((err) => (
                  <li key={err}>{err}</li>
                ))}
              </ul>
              <div className="action-row">
                <button
                  type="button"
                  className="btn btn-compact"
                  onClick={() => setRefreshTick((tick) => tick + 1)}
                  disabled={feed.status === 'loading'}
                >
                  Retry
                </button>
              </div>
            </Card>
          ) : null}

          {feed.status === 'loading' ? (
            <div
              className="wa-skeleton-stack"
              aria-busy="true"
              aria-label="Loading group activity"
            >
              {[1, 2, 3].map((slot) => (
                <div key={slot} className="wa-skeleton-card">
                  <div className="wa-skeleton-line wa-skeleton-line-short" />
                  <div className="wa-skeleton-line wa-skeleton-line-long" />
                </div>
              ))}
            </div>
          ) : null}

          {feed.status !== 'loading' &&
          totalActivityCount === 0 &&
          feed.balances.length === 0 &&
          feed.partialErrors.length === 0 ? (
            <div className="wa-stream-empty">
              <ActivityCard
                kind="system"
                title="No activity yet in this group"
                subtitle="Share photos, add an expense, or record a settlement below."
              />
            </div>
          ) : null}

          {feed.status !== 'loading' &&
            timelineGroups.map((group) => (
              <section key={group.dateKey} className="wa-date-group" aria-label={group.dateLabel}>
                <div className="wa-date-separator">
                  <span className="wa-date-pill">{group.dateLabel}</span>
                </div>

                {group.items.map((item) => {
                  const isOutgoing = Boolean(currentUserId && item.actorId === currentUserId);
                  const senderLabel = !isOutgoing ? formatActorName(item.actorId) : undefined;
                  const humanSubtitle =
                    item.kind === 'expense'
                      ? `Paid by ${formatActorName(item.actorId)}`
                      : item.subtitle;

                  const matchedMedia = item.mediaAsset
                    ? lightboxCandidates.find(
                        (candidate) => candidate.mediaAssetId === item.mediaAsset!.mediaAssetId,
                      )
                    : undefined;

                  return (
                    <ActivityCard
                      key={item.id}
                      kind={item.kind}
                      kindLabel={item.kindLabel}
                      direction={isOutgoing ? 'outgoing' : 'incoming'}
                      senderName={senderLabel}
                      title={item.title}
                      subtitle={humanSubtitle}
                      statusLabel={item.statusLabel}
                      statusTone={item.statusTone}
                      muted={item.isMuted}
                      primaryMetric={item.primaryMetric}
                      timestampLabel={item.timeOnlyLabel}
                      thumbnailUrl={item.thumbnailUrl}
                      thumbnailAlt={item.thumbnailAlt}
                      thumbnailFallbackText={
                        item.kind === 'media' && !item.thumbnailUrl
                          ? 'Photo preview loading...'
                          : undefined
                      }
                      onMediaClick={matchedMedia ? () => setPreviewItem(matchedMedia) : undefined}
                      actionTo={item.actionTo}
                      actionLabel={item.actionLabel}
                    />
                  );
                })}
              </section>
            ))}
          <div ref={streamEndRef} />
        </div>
      </div>

      {/* Bottom WhatsApp-Inspired Action Bar (Real Actions Only — No Fake Chat Input) */}
      <div className="wa-bottom-composer" role="toolbar" aria-label="Group quick actions">
        <button
          type="button"
          className="wa-composer-plus-btn"
          title="Share photos"
          aria-label="Share photos"
          onClick={() => setIsUploadOpen(true)}
        >
          <svg viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" strokeWidth="2.1" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
            <rect x="3" y="3" width="18" height="18" rx="2" />
            <circle cx="8.5" cy="8.5" r="1.5" />
            <path d="m21 15-5-5L5 21" />
          </svg>
          <span>Photos</span>
        </button>

        <div className="wa-composer-pill-bar">
          <button
            type="button"
            className="wa-composer-pill-action is-primary"
            onClick={() => setIsCreateExpenseOpen(true)}
          >
            + Add Expense
          </button>
          <Link
            to={buildGroupRouteWithQuery('/settlements', effectiveGroupId)}
            className="wa-composer-pill-action"
          >
            Settle Up
          </Link>
          <Link
            to={buildGroupRouteWithQuery('/media', effectiveGroupId)}
            className="wa-composer-pill-action wa-desktop-action-pill"
          >
            Gallery &amp; Albums
          </Link>
        </div>

        <button
          type="button"
          className="wa-icon-btn"
          title="Refresh group activity"
          aria-label="Refresh group activity"
          onClick={() => setRefreshTick((tick) => tick + 1)}
        >
          <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
            <polyline points="23 4 23 10 17 10" />
            <path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10" />
          </svg>
        </button>
      </div>

      <UploadMediaDialog
        open={isUploadOpen}
        groupId={effectiveGroupId}
        onClose={() => setIsUploadOpen(false)}
        onUploadCompleted={(completion) => {
          if (completion.mediaStatus === 'READY' && completion.scanStatus === 'CLEAN') {
            handleTimelineAssetsReady([completion.mediaAssetId]);
          }
        }}
        onAssetReady={handleTimelineAssetsReady}
        onPendingHandoff={handlePendingHandoff}
      />

      <CreateExpenseDialog
        open={isCreateExpenseOpen}
        groupId={effectiveGroupId}
        defaultPayerUserId={currentUserId}
        onClose={() => setIsCreateExpenseOpen(false)}
        onCreated={() => {
          setIsCreateExpenseOpen(false);
          setRefreshTick((tick) => tick + 1);
        }}
      />

      <MediaPreviewDialog
        item={previewItem}
        items={lightboxCandidates}
        onSelectItem={setPreviewItem}
        onClose={() => setPreviewItem(null)}
        onDeleted={() => {
          setPreviewItem(null);
          setRefreshTick((tick) => tick + 1);
        }}
      />
    </div>
  );
}
