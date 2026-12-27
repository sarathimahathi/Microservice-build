import { useEffect, useState } from 'react';
import { Outlet, useLocation, useSearchParams } from 'react-router-dom';
import { APP_ROUTES } from '@/app/router/routes';
import { Header } from '@/components/layout/Header';
import { RightInfoPanel } from '@/components/layout/RightInfoPanel';
import { Sidebar } from '@/components/layout/Sidebar';
import { DeveloperToolsDialog } from '@/features/groups/DeveloperToolsDialog';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import { cn } from '@/utils/cn';

function isNarrowDesktopViewport(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return false;
  }
  return window.matchMedia('(max-width: 1180px)').matches;
}

export function AppLayout() {
  const [isSidebarOpen, setIsSidebarOpen] = useState(false);
  const location = useLocation();
  const [searchParams] = useSearchParams();
  const {
    syncGroupFromUrl,
    isRightPanelOpen,
    setRightPanelOpen,
    mobilePane,
    setMobilePane,
  } = useGroupWorkspace();

  const urlGroupId = (searchParams.get('groupId') ?? '').trim();

  // Keep shared shell group state synchronized whenever ?groupId= is navigated directly.
  useEffect(() => {
    if (urlGroupId) {
      syncGroupFromUrl(urlGroupId);
    }
  }, [urlGroupId, syncGroupFromUrl]);

  useEffect(() => {
    if (!isSidebarOpen && !(isRightPanelOpen && isNarrowDesktopViewport())) {
      return;
    }
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setIsSidebarOpen(false);
        if (isNarrowDesktopViewport()) {
          setRightPanelOpen(false);
          setMobilePane('center');
        }
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isSidebarOpen, isRightPanelOpen, setRightPanelOpen, setMobilePane]);

  const currentRoute = APP_ROUTES.find(
    (route) =>
      location.pathname === route.path ||
      (route.path !== '/dashboard' && location.pathname.startsWith(`${route.path}/`)),
  );
  const pageTitle = location.pathname.startsWith('/expenses/')
    ? 'Expense Details'
    : location.pathname.startsWith('/media/')
      ? 'Photo Details'
      : location.pathname.startsWith('/albums/')
        ? 'Album'
        : location.pathname.startsWith('/admin/reports/')
          ? 'Report Review'
          : (currentRoute?.label ?? 'CircleUp');

  const isTimelineRoute =
    location.pathname === '/dashboard' || location.pathname === '/';

  return (
    <div className="wa-viewport-frame">
      <a href="#main-content" className="wa-skip-link">
        Skip to main content
      </a>
      <div
        className={cn(
          'app-shell wa-shell',
          isSidebarOpen && 'sidebar-open',
          isRightPanelOpen && 'right-panel-open',
          `wa-mobile-pane-${mobilePane}`,
        )}
      >
        <Sidebar onNavigate={() => setIsSidebarOpen(false)} />

        <button
          type="button"
          className="sidebar-backdrop"
          aria-label="Close group list"
          onClick={() => setIsSidebarOpen(false)}
        />

        <div className="wa-center-column">
          <Header
            pageTitle={pageTitle}
            isSidebarOpen={isSidebarOpen}
            onToggleSidebar={() => setIsSidebarOpen((prev) => !prev)}
          />

          <main
            id="main-content"
            tabIndex={-1}
            className={cn(
              'app-main wa-center-scroll',
              isTimelineRoute && 'wa-center-scroll-timeline',
            )}
          >
            <div className={cn('app-main-inner', isTimelineRoute && 'wa-timeline-inner')}>
              <Outlet />
            </div>
          </main>
        </div>

        {isRightPanelOpen || mobilePane === 'info' ? (
          <>
            <button
              type="button"
              className="wa-right-backdrop"
              aria-label="Close group info"
              onClick={() => {
                setRightPanelOpen(false);
                setMobilePane('center');
              }}
            />
            <RightInfoPanel />
          </>
        ) : null}
      </div>

      <DeveloperToolsDialog />
    </div>
  );
}
