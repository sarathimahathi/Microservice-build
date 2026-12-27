import { sessionHasAnyRole, type AuthSession } from '@/features/auth/authSession';
import type { NavRouteItem } from '@/types/navigation';

export const APP_ROUTES: readonly NavRouteItem[] = [
  {
    path: '/dashboard',
    label: 'Dashboard',
    shortLabel: 'Dashboard',
    section: 'workspace',
    description: 'Gateway configuration and workspace overview.',
  },
  {
    path: '/groups',
    label: 'Groups',
    shortLabel: 'Groups',
    section: 'operations',
    description: 'Group workspace and membership status.',
  },
  {
    path: '/expenses',
    label: 'Expenses',
    shortLabel: 'Expenses',
    section: 'operations',
    description: 'Shared expenses and split tracking.',
  },
  {
    path: '/settlements',
    label: 'Settlements',
    shortLabel: 'Settlements',
    section: 'operations',
    description: 'Net balances and settlement actions.',
  },
  {
    path: '/media',
    label: 'Media & Albums',
    shortLabel: 'Media',
    section: 'operations',
    description: 'Group media gallery, albums, and quotas.',
  },
  {
    path: '/report',
    label: 'Report Content',
    shortLabel: 'Report',
    section: 'administration',
    description: 'Submit policy violation reports for moderator review.',
  },
  {
    path: '/admin',
    label: 'Admin & Moderation',
    shortLabel: 'Admin',
    section: 'administration',
    description: 'Moderation queue, decisions, and audit trail.',
    allowedRoles: ['MODERATOR', 'ADMIN'],
  },
];

export function getVisibleNavRoutes(session: AuthSession | null): readonly NavRouteItem[] {
  return APP_ROUTES.filter((route) => {
    if (!route.allowedRoles || route.allowedRoles.length === 0) {
      return true;
    }
    return sessionHasAnyRole(session, route.allowedRoles);
  });
}
