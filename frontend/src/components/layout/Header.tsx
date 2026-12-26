import { NavLink } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { ThemeToggle } from '@/components/ui/ThemeToggle';
import {
  buildGroupRouteWithQuery,
  formatGroupDisplayName,
} from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import { cn } from '@/utils/cn';

interface HeaderProps {
  pageTitle: string;
  isSidebarOpen: boolean;
  onToggleSidebar: () => void;
}

export function Header({ pageTitle, isSidebarOpen, onToggleSidebar }: HeaderProps) {
  const {
    activeGroupId,
    activeGroupDetails,
    isRightPanelOpen,
    setRightPanelOpen,
    toggleRightPanel,
    mobilePane,
    setMobilePane,
  } = useGroupWorkspace();

  const handleOpenInfo = () => {
    if (
      typeof window !== 'undefined' &&
      typeof window.matchMedia === 'function' &&
      window.matchMedia('(max-width: 767px)').matches
    ) {
      setRightPanelOpen(true);
      setMobilePane('info');
      return;
    }
    toggleRightPanel();
  };

  const groupName = activeGroupId
    ? (activeGroupDetails?.name ?? formatGroupDisplayName(activeGroupId))
    : pageTitle;

  const memberSummary = activeGroupId
    ? activeGroupDetails && activeGroupDetails.members.length > 0
      ? `${activeGroupDetails.members.map((m) => m.name).join(', ')} · tap here for group info`
      : `${pageTitle} · tap here for group info`
    : 'Choose a group from your list to get started';

  return (
    <header className="app-header wa-center-header">
      <div className="header-left">
        <button
          type="button"
          className="wa-mobile-back-btn"
          aria-label="Back to group list"
          onClick={() => setMobilePane('list')}
        >
          &larr;
        </button>

        <button
          type="button"
          className="menu-toggle-btn"
          aria-expanded={isSidebarOpen}
          aria-label="Toggle group list"
          onClick={onToggleSidebar}
        >
          Groups
        </button>

        {activeGroupId ? (
          <button
            type="button"
            className="wa-header-profile-btn"
            aria-expanded={isRightPanelOpen || mobilePane === 'info'}
            aria-controls="wa-right-info-panel"
            onClick={handleOpenInfo}
          >
            <Avatar label={groupName} size="md" kind="group" />
            <div className="header-context">
              <span className="header-title">{groupName}</span>
              <span className="wa-header-subtitle">{memberSummary}</span>
            </div>
          </button>
        ) : (
          <div className="wa-header-static-id">
            <Avatar label="CircleUp" size="md" kind="brand" />
            <div className="header-context">
              <h2 className="header-title">{groupName}</h2>
              <span className="wa-header-subtitle">{memberSummary}</span>
            </div>
          </div>
        )}
      </div>

      <div className="header-right">
        {activeGroupId ? (
          <nav className="wa-header-tabs" aria-label="Group views">
            <NavLink
              to={buildGroupRouteWithQuery('/dashboard', activeGroupId)}
              className={({ isActive }) => cn('wa-header-tab', isActive && 'is-active')}
            >
              Timeline
            </NavLink>
            <NavLink
              to={buildGroupRouteWithQuery('/expenses', activeGroupId)}
              className={({ isActive }) => cn('wa-header-tab', isActive && 'is-active')}
            >
              Expenses
            </NavLink>
            <NavLink
              to={buildGroupRouteWithQuery('/settlements', activeGroupId)}
              className={({ isActive }) => cn('wa-header-tab', isActive && 'is-active')}
            >
              Balances
            </NavLink>
            <NavLink
              to={buildGroupRouteWithQuery('/media', activeGroupId)}
              className={({ isActive }) => cn('wa-header-tab', isActive && 'is-active')}
            >
              Photos
            </NavLink>
          </nav>
        ) : null}

        <ThemeToggle compact />

        {activeGroupId ? (
          <button
            type="button"
            className={cn(
              'wa-icon-btn wa-info-icon-btn',
              (isRightPanelOpen || mobilePane === 'info') && 'is-active',
            )}
            aria-expanded={isRightPanelOpen || mobilePane === 'info'}
            aria-controls="wa-right-info-panel"
            aria-label="Group info"
            title="Group info"
            onClick={handleOpenInfo}
          >
            <svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <circle cx="12" cy="12" r="9" />
              <line x1="12" y1="16" x2="12" y2="12" />
              <line x1="12" y1="8" x2="12.01" y2="8" />
            </svg>
          </button>
        ) : null}
      </div>
    </header>
  );
}
