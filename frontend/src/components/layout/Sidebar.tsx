import { NavLink, useLocation, useNavigate } from 'react-router-dom';
import circleUpMark from '@/assets/circleup-mark.svg';
import { getVisibleNavRoutes } from '@/app/router/routes';
import { Avatar } from '@/components/ui/Avatar';
import { ThemeToggle } from '@/components/ui/ThemeToggle';
import { useAuth } from '@/features/auth/AuthContext';
import {
  buildGroupRouteWithQuery,
  formatGroupDisplayName,
} from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import { cn } from '@/utils/cn';

interface SidebarProps {
  onNavigate?: () => void;
}

function RailRouteIcon({ path }: { path: string }) {
  switch (path) {
    case '/dashboard':
      return (
        <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
        </svg>
      );
    case '/expenses':
      return (
        <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M4 2v20l3-2 3 2 3-2 3 2 4-2V2l-4 2-3-2-3 2-3-2z" />
          <path d="M8 8h8M8 12h6M8 16h4" />
        </svg>
      );
    case '/settlements':
      return (
        <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5" />
        </svg>
      );
    case '/media':
      return (
        <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <rect x="3" y="3" width="18" height="18" rx="2" />
          <circle cx="8.5" cy="8.5" r="1.5" />
          <path d="m21 15-5-5L5 21" />
        </svg>
      );
    case '/admin':
      return (
        <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" />
        </svg>
      );
    case '/report':
      return (
        <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M4 15s1-1 4-1 5 2 8 2 4-1 4-1V3s-1 1-4 1-5-2-8-2-4 1-4 1z" />
          <line x1="4" y1="22" x2="4" y2="15" />
        </svg>
      );
    default:
      return (
        <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <circle cx="12" cy="12" r="9" />
          <path d="M8 12h8" />
        </svg>
      );
  }
}

export function Sidebar({ onNavigate }: SidebarProps) {
  const { session, signOut } = useAuth();
  const {
    activeGroupId,
    openedGroups,
    filteredGroups,
    groupDetailsById,
    groupPreviewsById,
    directoryStatus,
    searchQuery,
    setSearchQuery,
    openGroup,
    setMobilePane,
    setDevToolsOpen,
  } = useGroupWorkspace();
  const location = useLocation();
  const navigate = useNavigate();

  const visibleRoutes = getVisibleNavRoutes(session).filter((route) => route.path !== '/groups');

  const handleSignOut = () => {
    signOut();
    navigate('/login', { replace: true, state: null });
  };

  const handleSelectGroup = (groupId: string) => {
    const result = openGroup(groupId);
    if (!result.ok) {
      return;
    }
    const targetPath =
      location.pathname === '/expenses' ||
      location.pathname === '/settlements' ||
      location.pathname === '/media' ||
      location.pathname === '/dashboard'
        ? location.pathname
        : '/dashboard';
    navigate(buildGroupRouteWithQuery(targetPath, groupId));
    setMobilePane('center');
    onNavigate?.();
  };

  return (
    <aside className="app-sidebar wa-left-rail" aria-label="CircleUp groups and navigation">
      {/* Far-Left Compact App Icon Rail (WhatsApp Web Left Navigation Bar) */}
      <nav className="wa-icon-rail" aria-label="Workspace navigation">
        <div className="wa-icon-rail-top">
          <NavLink
            to={buildGroupRouteWithQuery('/dashboard', activeGroupId)}
            className="wa-rail-brand-btn"
            aria-label="CircleUp Home"
            title="CircleUp"
            onClick={() => {
              setMobilePane('center');
              onNavigate?.();
            }}
          >
            <img src={circleUpMark} alt="" width={28} height={28} />
          </NavLink>

          <div className="wa-rail-divider" aria-hidden="true" />

          {visibleRoutes.map((route) => {
            const target = buildGroupRouteWithQuery(route.path, activeGroupId);
            return (
              <NavLink
                key={route.path}
                to={target}
                className={({ isActive }) => cn('wa-rail-icon-link', isActive && 'is-active')}
                aria-label={route.label}
                title={route.label}
                onClick={() => {
                  if (route.path !== '/dashboard') {
                    setMobilePane('center');
                  }
                  onNavigate?.();
                }}
              >
                <RailRouteIcon path={route.path} />
              </NavLink>
            );
          })}
        </div>

        <div className="wa-icon-rail-bottom">
          <ThemeToggle compact className="wa-rail-theme-btn" />

          <button
            type="button"
            className="wa-rail-icon-btn"
            aria-label="Developer diagnostics and open group by ID"
            title="Developer Diagnostics & Open Group ID"
            onClick={() => setDevToolsOpen(true)}
          >
            <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <circle cx="12" cy="12" r="3" />
              <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z" />
            </svg>
          </button>

          {session ? (
            <button
              type="button"
              className="wa-rail-icon-btn wa-rail-signout-btn"
              aria-label={`Sign out (${session.userId})`}
              title={`Signed in as ${session.userId} — Click to sign out`}
              onClick={handleSignOut}
            >
              <Avatar label={session.userId} size="sm" kind="user" />
            </button>
          ) : null}
        </div>
      </nav>

      {/* Conversation / Group List Panel */}
      <div className="wa-chat-list-pane">
        <div className="wa-chat-list-top">
          <div className="wa-chat-list-titlebar">
            <h1 className="wa-chat-list-heading">Groups</h1>
            <div className="wa-chat-list-actions">
              {session ? (
                <span className="wa-actor-pill" title={`Signed in as ${session.userId}`}>
                  {session.userId.replace(/^dev-user-/, '')}
                </span>
              ) : null}
              <button
                type="button"
                className="wa-icon-btn"
                title="Open group by ID / Diagnostics"
                aria-label="Open group by ID"
                onClick={() => setDevToolsOpen(true)}
              >
                <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                  <line x1="12" y1="5" x2="12" y2="19" />
                  <line x1="5" y1="12" x2="19" y2="12" />
                </svg>
              </button>
            </div>
          </div>

          <div className="wa-chat-search-wrap">
            <label htmlFor="wa-group-search" className="sr-only">
              Search groups
            </label>
            <input
              id="wa-group-search"
              type="search"
              className="wa-chat-search-input"
              value={searchQuery}
              onChange={(event) => setSearchQuery(event.target.value)}
              placeholder="Search groups"
              aria-label="Search groups"
            />
          </div>
        </div>

        <div className="wa-chat-list-scroll">
          {filteredGroups.length > 0 ? (
            <ul className="wa-chat-rows" aria-label="Group conversations">
              {filteredGroups.map((entry) => {
                const isSelected = entry.groupId === activeGroupId;
                const details = groupDetailsById[entry.groupId];
                const preview = groupPreviewsById[entry.groupId];
                const title = details?.name ?? formatGroupDisplayName(entry.groupId);
                const subline =
                  preview?.text ??
                  (details
                    ? `${details.members.length} member${details.members.length === 1 ? '' : 's'}${details.rules?.photos === false ? ' · Photos off' : ''}`
                    : 'Tap to load group activity');
                const metaTime =
                  preview?.timeLabel ??
                  (details ? `${details.members.length} members` : '');

                return (
                  <li key={entry.groupId}>
                    <button
                      type="button"
                      className={cn('wa-chat-row', isSelected && 'is-selected')}
                      aria-current={isSelected ? 'true' : undefined}
                      onClick={() => handleSelectGroup(entry.groupId)}
                    >
                      <Avatar label={title} size="md" kind="group" />
                      <div className="wa-chat-row-body">
                        <div className="wa-chat-row-top">
                          <span className="wa-chat-row-name">{title}</span>
                          {metaTime ? (
                            <span className="wa-chat-row-time">{metaTime}</span>
                          ) : null}
                        </div>
                        <span className="wa-chat-row-preview">{subline}</span>
                      </div>
                    </button>
                  </li>
                );
              })}
            </ul>
          ) : (
            <div className="wa-chat-list-empty">
              {directoryStatus === 'loading' ? (
                <p>Loading groups...</p>
              ) : openedGroups.length === 0 ? (
                <>
                  <p className="wa-chat-list-empty-title">No groups yet</p>
                  <p className="wa-chat-list-empty-sub">
                    {directoryStatus === 'ready'
                      ? 'Your account is not in any group yet.'
                      : 'Open an authorized group to inspect its activity.'}
                  </p>
                  <button
                    type="button"
                    className="btn btn-compact btn-primary"
                    onClick={() => setDevToolsOpen(true)}
                  >
                    Open Group by ID
                  </button>
                </>
              ) : (
                <p>No groups match &ldquo;{searchQuery.trim()}&rdquo;.</p>
              )}
            </div>
          )}
        </div>
      </div>
    </aside>
  );
}
