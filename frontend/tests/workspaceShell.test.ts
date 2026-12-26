import assert from 'node:assert/strict';
import test from 'node:test';
import {
  applyDirectoryGroupsToWorkspace,
  buildGroupRouteWithQuery,
  clearSelectedGroup,
  createInitialGroupWorkspaceState,
  filterOpenedGroups,
  formatGroupDisplayName,
  selectOrOpenGroup,
  validateOpenedGroupId,
} from '../src/features/groups/groupWorkspaceState';
import type { GroupDetailsResponse } from '../src/types/group';

test('initial workspace state starts honest with zero fabricated groups', () => {
  const initial = createInitialGroupWorkspaceState();
  assert.equal(initial.activeGroupId, '');
  assert.equal(initial.openedGroups.length, 0);
  assert.equal(initial.searchQuery, '');
});

test('selectOrOpenGroup validates, trims, deduplicates, and promotes active group', () => {
  const initial = createInitialGroupWorkspaceState();

  assert.equal(validateOpenedGroupId('   ') !== null, true);
  assert.equal(validateOpenedGroupId('a'.repeat(101)) !== null, true);
  assert.equal(selectOrOpenGroup(initial, '   ').openedGroups.length, 0);

  const step1 = selectOrOpenGroup(
    initial,
    ' 11111111-1111-4111-8111-111111111111 ',
    '2026-12-26T00:00:00Z',
  );
  assert.equal(step1.activeGroupId, '11111111-1111-4111-8111-111111111111');
  assert.equal(step1.openedGroups.length, 1);

  const step2 = selectOrOpenGroup(step1, '22222222-2222-4222-8222-222222222222', '2026-12-26T00:01:00Z');
  assert.equal(step2.openedGroups.length, 2);
  assert.equal(step2.openedGroups[0]?.groupId, '22222222-2222-4222-8222-222222222222');

  const step3 = selectOrOpenGroup(step2, '11111111-1111-4111-8111-111111111111', '2026-12-26T00:02:00Z');
  assert.equal(step3.openedGroups.length, 2);
  assert.equal(step3.activeGroupId, '11111111-1111-4111-8111-111111111111');
  assert.equal(step3.openedGroups[0]?.groupId, '11111111-1111-4111-8111-111111111111');

  const cleared = clearSelectedGroup(step3);
  assert.equal(cleared.activeGroupId, '');
  assert.equal(cleared.openedGroups.length, 2);
});

test('filterOpenedGroups, formatGroupDisplayName, and buildGroupRouteWithQuery work deterministically', () => {
  const state = selectOrOpenGroup(
    selectOrOpenGroup(createInitialGroupWorkspaceState(), '11111111-1111-4111-8111-111111111111'),
    'team-trip-01',
  );

  assert.equal(filterOpenedGroups(state.openedGroups, '').length, 2);
  assert.equal(filterOpenedGroups(state.openedGroups, 'trip').length, 1);
  assert.equal(filterOpenedGroups(state.openedGroups, 'missing').length, 0);

  assert.equal(formatGroupDisplayName('team-trip-01'), 'Group team-trip-01');
  assert.equal(
    formatGroupDisplayName('11111111-1111-4111-8111-111111111111'),
    'Group 11111111...1111',
  );

  assert.equal(
    buildGroupRouteWithQuery('/expenses', '11111111-1111-4111-8111-111111111111'),
    '/expenses?groupId=11111111-1111-4111-8111-111111111111',
  );
  assert.equal(
    buildGroupRouteWithQuery('/admin', '11111111-1111-4111-8111-111111111111'),
    '/admin',
  );
  assert.equal(buildGroupRouteWithQuery('/expenses', ''), '/expenses');
});

test('applyDirectoryGroupsToWorkspace auto-selects first group when none selected and supports filtering by name', () => {
  const groups: GroupDetailsResponse[] = [
    {
      id: '11111111-1111-4111-8111-111111111111',
      name: 'CircleUp Dev Shared Group',
      description: 'Primary demo group',
      owner: 'dev-user-alice',
      members: [
        { uid: 'dev-user-alice', name: 'Alice (Dev)', role: 'OWNER' },
        { uid: 'dev-user-bob', name: 'Bob (Dev)', role: 'MEMBER' },
      ],
      rules: { expenses: true, photos: true },
    },
    {
      id: '22222222-2222-4222-8222-222222222222',
      name: 'CircleUp Dev Photos Disabled Group',
      owner: 'dev-user-alice',
      members: [{ uid: 'dev-user-alice', name: 'Alice (Dev)', role: 'OWNER' }],
      rules: { expenses: true, photos: false },
    },
  ];

  const synced = applyDirectoryGroupsToWorkspace(createInitialGroupWorkspaceState(), groups);
  assert.equal(synced.activeGroupId, '11111111-1111-4111-8111-111111111111');
  assert.equal(synced.openedGroups.length, 2);

  // Preserves explicit user selection when directory refreshes
  const withExplicit = selectOrOpenGroup(synced, '22222222-2222-4222-8222-222222222222');
  const resynced = applyDirectoryGroupsToWorkspace(withExplicit, groups);
  assert.equal(resynced.activeGroupId, '22222222-2222-4222-8222-222222222222');

  const detailsMap = Object.fromEntries(groups.map((g) => [g.id, g]));
  assert.equal(filterOpenedGroups(resynced.openedGroups, 'Photos Disabled', detailsMap).length, 1);
});
