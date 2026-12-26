import { validateGroupId } from '@/features/expenses/expenseValidation';
import type { GroupDetailsResponse } from '@/types/group';

export type MobileWorkspacePane = 'list' | 'center' | 'info';

export interface OpenedGroupEntry {
  readonly groupId: string;
  readonly openedAtIso: string;
}

export interface GroupWorkspaceState {
  readonly activeGroupId: string;
  readonly openedGroups: readonly OpenedGroupEntry[];
  readonly searchQuery: string;
}

export function createInitialGroupWorkspaceState(): GroupWorkspaceState {
  return {
    activeGroupId: '',
    openedGroups: [],
    searchQuery: '',
  };
}

export function validateOpenedGroupId(rawGroupId: string): string | null {
  return validateGroupId(rawGroupId);
}

export function selectOrOpenGroup(
  state: GroupWorkspaceState,
  rawGroupId: string,
  nowIso: string = new Date().toISOString(),
): GroupWorkspaceState {
  const validationError = validateOpenedGroupId(rawGroupId);
  if (validationError) {
    return state;
  }
  const normalized = rawGroupId.trim();
  const remaining = state.openedGroups.filter((entry) => entry.groupId !== normalized);
  return {
    ...state,
    activeGroupId: normalized,
    openedGroups: [{ groupId: normalized, openedAtIso: nowIso }, ...remaining],
  };
}

export function applyDirectoryGroupsToWorkspace(
  state: GroupWorkspaceState,
  groups: readonly GroupDetailsResponse[],
  nowIso: string = new Date().toISOString(),
): GroupWorkspaceState {
  const mergedEntries: OpenedGroupEntry[] = [];
  const seen = new Set<string>();

  for (const existing of state.openedGroups) {
    if (!seen.has(existing.groupId)) {
      seen.add(existing.groupId);
      mergedEntries.push(existing);
    }
  }

  for (const group of groups) {
    const normalizedId = group.id.trim();
    if (!normalizedId || seen.has(normalizedId)) {
      continue;
    }
    seen.add(normalizedId);
    mergedEntries.push({ groupId: normalizedId, openedAtIso: nowIso });
  }

  const nextActiveGroupId =
    state.activeGroupId || groups[0]?.id.trim() || '';

  return {
    ...state,
    activeGroupId: nextActiveGroupId,
    openedGroups: mergedEntries,
  };
}

export function clearSelectedGroup(state: GroupWorkspaceState): GroupWorkspaceState {
  return {
    ...state,
    activeGroupId: '',
  };
}

export function filterOpenedGroups(
  openedGroups: readonly OpenedGroupEntry[],
  searchQuery: string,
  groupDetailsById: Readonly<Record<string, GroupDetailsResponse>> = {},
): readonly OpenedGroupEntry[] {
  const query = searchQuery.trim().toLowerCase();
  if (!query) {
    return openedGroups;
  }
  return openedGroups.filter((entry) => {
    const details = groupDetailsById[entry.groupId];
    return (
      entry.groupId.toLowerCase().includes(query) ||
      (details?.name.toLowerCase().includes(query) ?? false) ||
      (details?.description?.toLowerCase().includes(query) ?? false)
    );
  });
}

export function formatGroupDisplayName(groupId: string): string {
  const trimmed = groupId.trim();
  if (!trimmed) {
    return 'CircleUp Workspace';
  }
  if (trimmed.length <= 24) {
    return `Group ${trimmed}`;
  }
  return `Group ${trimmed.slice(0, 8)}...${trimmed.slice(-4)}`;
}

export function buildGroupRouteWithQuery(basePath: string, groupId: string): string {
  const normalized = groupId.trim();
  if (!normalized) {
    return basePath;
  }
  if (
    basePath === '/dashboard' ||
    basePath === '/expenses' ||
    basePath === '/settlements' ||
    basePath === '/media' ||
    basePath === '/groups'
  ) {
    return `${basePath}?groupId=${encodeURIComponent(normalized)}`;
  }
  return basePath;
}
