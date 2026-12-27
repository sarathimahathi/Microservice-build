import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { useAuth } from '@/features/auth/AuthContext';
import {
  applyDirectoryGroupsToWorkspace,
  clearSelectedGroup,
  createInitialGroupWorkspaceState,
  filterOpenedGroups,
  selectOrOpenGroup,
  validateOpenedGroupId,
  type GroupWorkspaceState,
  type MobileWorkspacePane,
  type OpenedGroupEntry,
} from '@/features/groups/groupWorkspaceState';
import { groupApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { GroupDetailsResponse } from '@/types/group';

export type GroupDirectoryStatus = 'idle' | 'loading' | 'ready' | 'unavailable';

export interface GroupActivityPreview {
  text: string;
  timeLabel: string;
}

export interface GroupWorkspaceContextValue {
  activeGroupId: string;
  activeGroupDetails: GroupDetailsResponse | null;
  activeGroupError: string | null;
  openedGroups: readonly OpenedGroupEntry[];
  filteredGroups: readonly OpenedGroupEntry[];
  directoryGroups: readonly GroupDetailsResponse[];
  groupDetailsById: Readonly<Record<string, GroupDetailsResponse>>;
  groupPreviewsById: Readonly<Record<string, GroupActivityPreview>>;
  updateGroupPreview: (groupId: string, preview: GroupActivityPreview) => void;
  directoryStatus: GroupDirectoryStatus;
  searchQuery: string;
  setSearchQuery: (query: string) => void;
  openGroup: (groupId: string) => { ok: boolean; error?: string };
  syncGroupFromUrl: (groupId: string) => void;
  clearActiveGroup: () => void;
  refreshDirectory: () => void;
  isRightPanelOpen: boolean;
  setRightPanelOpen: (open: boolean) => void;
  toggleRightPanel: () => void;
  mobilePane: MobileWorkspacePane;
  setMobilePane: (pane: MobileWorkspacePane) => void;
  isDevToolsOpen: boolean;
  setDevToolsOpen: (open: boolean) => void;
}

const GroupWorkspaceContext = createContext<GroupWorkspaceContextValue | null>(null);

interface GroupWorkspaceProviderProps {
  children: ReactNode;
}

/**
 * Coordinates opened groups, auto-discovers authorized demo groups when the Group directory
 * endpoint is available, and clears user-scoped state cleanly across sessions.
 */
export function GroupWorkspaceProvider({ children }: GroupWorkspaceProviderProps) {
  const { isAuthenticated, session } = useAuth();
  const currentUserId = session?.userId ?? '';

  const [workspaceState, setWorkspaceState] = useState<GroupWorkspaceState>(
    createInitialGroupWorkspaceState,
  );
  const [groupDetailsById, setGroupDetailsById] = useState<Record<string, GroupDetailsResponse>>({});
  const [groupPreviewsById, setGroupPreviewsById] = useState<Record<string, GroupActivityPreview>>({});
  const [directoryGroups, setDirectoryGroups] = useState<GroupDetailsResponse[]>([]);
  const [directoryStatus, setDirectoryStatus] = useState<GroupDirectoryStatus>('idle');
  const [activeGroupError, setActiveGroupError] = useState<string | null>(null);
  const [directoryTick, setDirectoryTick] = useState(0);

  // WhatsApp Web keeps Group Info closed on desktop by default until opened from the header.
  const [isRightPanelOpen, setRightPanelOpen] = useState<boolean>(false);
  const [mobilePane, setMobilePane] = useState<MobileWorkspacePane>('center');
  const [isDevToolsOpen, setDevToolsOpen] = useState<boolean>(false);

  // Reset user-scoped workspace groups whenever auth signs out or changes actors.
  useEffect(() => {
    setWorkspaceState(createInitialGroupWorkspaceState());
    setGroupDetailsById({});
    setGroupPreviewsById({});
    setDirectoryGroups([]);
    setDirectoryStatus(isAuthenticated && currentUserId ? 'loading' : 'idle');
    setActiveGroupError(null);
    setRightPanelOpen(false);
  }, [isAuthenticated, currentUserId]);

  useEffect(() => {
    if (!isAuthenticated || !currentUserId) {
      return;
    }

    const controller = new AbortController();
    setDirectoryStatus('loading');

    void groupApi
      .listGroups({ signal: controller.signal })
      .then((res) => {
        if (controller.signal.aborted) {
          return;
        }
        const groups = Array.isArray(res.groups) ? res.groups : [];
        const byId: Record<string, GroupDetailsResponse> = {};
        for (const group of groups) {
          if (group.id) {
            byId[group.id] = group;
          }
        }
        setGroupDetailsById((prev) => ({ ...prev, ...byId }));
        setDirectoryGroups(groups);
        setDirectoryStatus('ready');
        setWorkspaceState((prev) => applyDirectoryGroupsToWorkspace(prev, groups));
      })
      .catch((error) => {
        if (controller.signal.aborted) {
          return;
        }
        if (error instanceof ApiClientError && error.kind === 'aborted') {
          return;
        }
        // Fail honestly without inventing groups if directory API is absent (standalone mode).
        setDirectoryGroups([]);
        setDirectoryStatus('unavailable');
      });

    return () => controller.abort();
  }, [isAuthenticated, currentUserId, directoryTick]);

  // Fetch active group metadata if manually entered/deep-linked and not yet cached.
  useEffect(() => {
    const targetId = workspaceState.activeGroupId.trim();
    if (!isAuthenticated || !currentUserId || !targetId) {
      setActiveGroupError(null);
      return;
    }
    if (groupDetailsById[targetId]) {
      setActiveGroupError(null);
      return;
    }

    const controller = new AbortController();
    setActiveGroupError(null);

    void groupApi
      .getGroup(targetId, { signal: controller.signal })
      .then((group) => {
        if (controller.signal.aborted) {
          return;
        }
        setGroupDetailsById((prev) => ({ ...prev, [group.id]: group }));
        setActiveGroupError(null);
      })
      .catch((error) => {
        if (controller.signal.aborted) {
          return;
        }
        if (error instanceof ApiClientError && error.kind === 'aborted') {
          return;
        }
        if (error instanceof ApiClientError) {
          if (error.status === 403) {
            setActiveGroupError('You are not a member of this group (HTTP 403).');
          } else if (error.status === 404) {
            setActiveGroupError('Group was not found in Group Service (HTTP 404).');
          } else if (error.status === 400) {
            setActiveGroupError('Group ID must be a canonical UUID to query Group Service metadata.');
          } else {
            setActiveGroupError(null);
          }
        }
      });

    return () => controller.abort();
  }, [isAuthenticated, currentUserId, workspaceState.activeGroupId, groupDetailsById]);

  const setSearchQuery = useCallback((query: string) => {
    setWorkspaceState((prev) => ({
      ...prev,
      searchQuery: query,
    }));
  }, []);

  const openGroup = useCallback((groupId: string) => {
    const error = validateOpenedGroupId(groupId);
    if (error) {
      return { ok: false, error };
    }
    setWorkspaceState((prev) => selectOrOpenGroup(prev, groupId));
    setMobilePane('center');
    return { ok: true };
  }, []);

  const syncGroupFromUrl = useCallback((groupId: string) => {
    const trimmed = groupId.trim();
    if (!trimmed || validateOpenedGroupId(trimmed) !== null) {
      return;
    }
    setWorkspaceState((prev) => {
      if (
        prev.activeGroupId === trimmed &&
        prev.openedGroups.some((entry) => entry.groupId === trimmed)
      ) {
        return prev;
      }
      return selectOrOpenGroup(prev, trimmed);
    });
  }, []);

  const clearActiveGroup = useCallback(() => {
    setWorkspaceState((prev) => clearSelectedGroup(prev));
  }, []);

  const refreshDirectory = useCallback(() => {
    setDirectoryTick((tick) => tick + 1);
  }, []);

  const toggleRightPanel = useCallback(() => {
    setRightPanelOpen((prev) => !prev);
  }, []);

  const updateGroupPreview = useCallback((groupId: string, preview: GroupActivityPreview) => {
    setGroupPreviewsById((prev) => {
      const existing = prev[groupId];
      if (existing && existing.text === preview.text && existing.timeLabel === preview.timeLabel) {
        return prev;
      }
      return { ...prev, [groupId]: preview };
    });
  }, []);

  const filteredGroups = useMemo(
    () =>
      filterOpenedGroups(
        workspaceState.openedGroups,
        workspaceState.searchQuery,
        groupDetailsById,
      ),
    [workspaceState.openedGroups, workspaceState.searchQuery, groupDetailsById],
  );

  const activeGroupDetails = workspaceState.activeGroupId
    ? (groupDetailsById[workspaceState.activeGroupId] ?? null)
    : null;

  const value = useMemo<GroupWorkspaceContextValue>(
    () => ({
      activeGroupId: workspaceState.activeGroupId,
      activeGroupDetails,
      activeGroupError,
      openedGroups: workspaceState.openedGroups,
      filteredGroups,
      directoryGroups,
      groupDetailsById,
      groupPreviewsById,
      updateGroupPreview,
      directoryStatus,
      searchQuery: workspaceState.searchQuery,
      setSearchQuery,
      openGroup,
      syncGroupFromUrl,
      clearActiveGroup,
      refreshDirectory,
      isRightPanelOpen,
      setRightPanelOpen,
      toggleRightPanel,
      mobilePane,
      setMobilePane,
      isDevToolsOpen,
      setDevToolsOpen,
    }),
    [
      workspaceState.activeGroupId,
      activeGroupDetails,
      activeGroupError,
      workspaceState.openedGroups,
      filteredGroups,
      directoryGroups,
      groupDetailsById,
      groupPreviewsById,
      updateGroupPreview,
      directoryStatus,
      workspaceState.searchQuery,
      setSearchQuery,
      openGroup,
      syncGroupFromUrl,
      clearActiveGroup,
      refreshDirectory,
      isRightPanelOpen,
      toggleRightPanel,
      mobilePane,
      isDevToolsOpen,
    ],
  );

  return (
    <GroupWorkspaceContext.Provider value={value}>{children}</GroupWorkspaceContext.Provider>
  );
}

export function useGroupWorkspace(): GroupWorkspaceContextValue {
  const ctx = useContext(GroupWorkspaceContext);
  if (!ctx) {
    throw new Error('useGroupWorkspace must be used inside GroupWorkspaceProvider.');
  }
  return ctx;
}
