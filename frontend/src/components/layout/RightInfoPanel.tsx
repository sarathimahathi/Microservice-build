import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { SafeImage } from '@/components/ui/SafeImage';
import { useAuth } from '@/features/auth/AuthContext';
import {
  buildGroupRouteWithQuery,
  formatGroupDisplayName,
} from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import { fetchPreferredThumbnailMap } from '@/features/media/thumbnailLoader';
import { mediaApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { MediaGalleryItemResponse } from '@/types/media';

export function RightInfoPanel() {
  const { hasAnyRole } = useAuth();
  const {
    activeGroupId,
    activeGroupDetails,
    activeGroupError,
    isRightPanelOpen,
    clearActiveGroup,
    setRightPanelOpen,
    setMobilePane,
    mobilePane,
  } = useGroupWorkspace();

  const canModerate = hasAnyRole(['MODERATOR', 'ADMIN']);

  const [recentMedia, setRecentMedia] = useState<MediaGalleryItemResponse[]>([]);
  const [recentThumbs, setRecentThumbs] = useState<Record<string, string>>({});
  const [mediaCount, setMediaCount] = useState<number | null>(null);
  const [albumCount, setAlbumCount] = useState<number | null>(null);

  const isDrawerVisible = isRightPanelOpen || mobilePane === 'info';

  useEffect(() => {
    if (!isDrawerVisible || !activeGroupId) {
      return;
    }
    const controller = new AbortController();
    let active = true;

    void Promise.allSettled([
      mediaApi.listGroupMedia(activeGroupId, { page: 0, size: 6 }, { signal: controller.signal }),
      mediaApi.listGroupAlbums(activeGroupId, { page: 0, size: 1 }, { signal: controller.signal }),
    ]).then(([galleryRes, albumsRes]) => {
      if (!active || controller.signal.aborted) {
        return;
      }
      if (albumsRes.status === 'fulfilled') {
        setAlbumCount(albumsRes.value.totalElements);
      } else {
        setAlbumCount(null);
      }

      if (galleryRes.status === 'fulfilled') {
        const items = galleryRes.value.items.slice(0, 6);
        setRecentMedia(items);
        setMediaCount(galleryRes.value.totalElements);
        if (items.length > 0) {
          void fetchPreferredThumbnailMap(items, controller.signal)
            .then((map) => {
              if (active && !controller.signal.aborted) {
                setRecentThumbs(map);
              }
            })
            .catch(() => {
              if (active) {
                setRecentThumbs({});
              }
            });
        } else {
          setRecentThumbs({});
        }
      } else if (
        galleryRes.status === 'rejected' &&
        !(galleryRes.reason instanceof ApiClientError && galleryRes.reason.kind === 'aborted')
      ) {
        setRecentMedia([]);
        setMediaCount(null);
      }
    });

    return () => {
      active = false;
      controller.abort();
    };
  }, [activeGroupId, isDrawerVisible]);

  const handleClose = () => {
    setRightPanelOpen(false);
    setMobilePane('center');
  };

  const groupTitle = activeGroupId
    ? (activeGroupDetails?.name ?? formatGroupDisplayName(activeGroupId))
    : 'Group Info';

  return (
    <aside
      id="wa-right-info-panel"
      className="wa-right-panel"
      aria-label="Group information"
    >
      <div className="wa-right-header">
        <button
          type="button"
          className="wa-mobile-back-btn"
          onClick={() => setMobilePane('center')}
          aria-label="Back to group"
        >
          &larr; Back
        </button>
        <h2 className="wa-right-title">Group info</h2>
        <button
          type="button"
          className="wa-icon-btn wa-right-close-desktop"
          onClick={handleClose}
          aria-label="Close group info"
          title="Close"
        >
          &times;
        </button>
      </div>

      <div className="wa-right-scroll">
        {/* Hero Profile Band */}
        <section className="wa-info-section wa-info-hero">
          <Avatar label={groupTitle} size="lg" kind={activeGroupId ? 'group' : 'brand'} />
          <h3 className="wa-info-hero-title">{groupTitle}</h3>
          {activeGroupDetails ? (
            <p className="wa-info-muted">
              Group · {activeGroupDetails.members.length} member
              {activeGroupDetails.members.length === 1 ? '' : 's'}
            </p>
          ) : null}
          {activeGroupDetails?.description ? (
            <p className="wa-info-description">{activeGroupDetails.description}</p>
          ) : null}
          {activeGroupError ? (
            <p className="field-error" role="alert">
              {activeGroupError}
            </p>
          ) : null}
        </section>

        {/* Media & Albums Strip (WhatsApp Web "Media, links and docs" pattern) */}
        {activeGroupId ? (
          <section className="wa-info-section" aria-label="Shared media and albums">
            <div className="wa-info-section-head">
              <h3>Shared media &amp; albums</h3>
              <Link
                to={buildGroupRouteWithQuery('/media', activeGroupId)}
                className="wa-info-more-link"
                onClick={() => setMobilePane('center')}
              >
                {mediaCount !== null ? `${mediaCount} ›` : 'View all ›'}
              </Link>
            </div>

            {recentMedia.length > 0 ? (
              <div className="wa-info-media-strip">
                {recentMedia.map((item) => (
                  <Link
                    key={item.mediaAssetId}
                    to={`/media/${encodeURIComponent(item.mediaAssetId)}?groupId=${encodeURIComponent(activeGroupId)}`}
                    className="wa-info-media-cell"
                    title={item.caption ?? item.originalFilename}
                    onClick={() => setMobilePane('center')}
                  >
                    {recentThumbs[item.mediaAssetId] ? (
                      <SafeImage
                        src={recentThumbs[item.mediaAssetId]}
                        alt={item.caption ?? item.originalFilename}
                        className="media-thumb-img"
                      />
                    ) : (
                      <span className="wa-info-media-fallback">Photo</span>
                    )}
                  </Link>
                ))}
              </div>
            ) : (
              <p className="wa-info-muted">No shared photos in this group yet.</p>
            )}

            <div className="wa-info-action-list">
              <Link
                to={buildGroupRouteWithQuery('/media', activeGroupId)}
                className="wa-info-row-link"
                onClick={() => setMobilePane('center')}
              >
                <span>Open Gallery &amp; Albums</span>
                <span aria-hidden="true">
                  {albumCount !== null ? `${albumCount} albums` : '›'}
                </span>
              </Link>
            </div>
          </section>
        ) : null}

        {/* Group Features */}
        {activeGroupDetails?.rules ? (
          <section className="wa-info-section" aria-label="Group permissions">
            <div className="wa-info-section-head">
              <h3>Group settings</h3>
            </div>
            <div className="page-actions-row">
              <Badge tone={activeGroupDetails.rules.expenses === false ? 'warning' : 'success'}>
                {activeGroupDetails.rules.expenses === false
                  ? 'Expenses disabled'
                  : 'Expenses enabled'}
              </Badge>
              <Badge tone={activeGroupDetails.rules.photos === false ? 'warning' : 'info'}>
                {activeGroupDetails.rules.photos === false
                  ? 'Photos restricted'
                  : 'Photos allowed'}
              </Badge>
            </div>
          </section>
        ) : null}

        {/* Group Members */}
        <section className="wa-info-section" aria-label="Members">
          <div className="wa-info-section-head">
            <h3>
              {activeGroupDetails
                ? `${activeGroupDetails.members.length} members`
                : 'Members'}
            </h3>
          </div>
          {activeGroupDetails ? (
            <ul className="wa-chat-rows" aria-label="Group members list">
              {activeGroupDetails.members.map((member) => {
                const isOwner =
                  member.role === 'OWNER' || member.uid === activeGroupDetails.owner;
                return (
                  <li key={member.uid} className="wa-info-member-row">
                    <div className="wa-rail-user-chip">
                      <Avatar label={member.name || member.uid} size="sm" kind="user" />
                      <div className="wa-group-row-body">
                        <span className="wa-group-row-title">{member.name || member.uid}</span>
                        <span className="wa-group-row-sub">
                          {isOwner ? 'Group organizer' : 'Member'}
                        </span>
                      </div>
                    </div>
                    {isOwner ? <Badge tone="success">Admin</Badge> : null}
                  </li>
                );
              })}
            </ul>
          ) : (
            <p className="wa-info-muted">
              Member directory is scoped to authorized group endpoints.
            </p>
          )}
        </section>

        {/* Actions */}
        <section className="wa-info-section" aria-label="Group actions">
          <div className="wa-info-action-list">
            <Link
              to={buildGroupRouteWithQuery('/expenses', activeGroupId)}
              className="wa-info-row-link"
              onClick={() => setMobilePane('center')}
            >
              <span>Group Expenses</span>
              <span aria-hidden="true">&rarr;</span>
            </Link>
            <Link
              to={buildGroupRouteWithQuery('/settlements', activeGroupId)}
              className="wa-info-row-link"
              onClick={() => setMobilePane('center')}
            >
              <span>Balances &amp; Settlements</span>
              <span aria-hidden="true">&rarr;</span>
            </Link>
            <Link
              to="/report"
              className="wa-info-row-link"
              onClick={() => setMobilePane('center')}
            >
              <span>Report group content</span>
              <span aria-hidden="true">&rarr;</span>
            </Link>
            {canModerate ? (
              <Link
                to="/admin"
                className="wa-info-row-link"
                onClick={() => setMobilePane('center')}
              >
                <span>Moderation Queue</span>
                <span aria-hidden="true">&rarr;</span>
              </Link>
            ) : null}
            {activeGroupId ? (
              <button
                type="button"
                className="btn btn-compact btn-danger wa-info-action-btn"
                onClick={() => {
                  clearActiveGroup();
                  setRightPanelOpen(false);
                  setMobilePane('list');
                }}
              >
                Close Active Group
              </button>
            ) : null}
          </div>
        </section>
      </div>
    </aside>
  );
}
