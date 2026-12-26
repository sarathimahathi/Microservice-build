import type { DevPersona } from '@/features/auth/authSession';

export type NavSection = 'workspace' | 'operations' | 'administration';

export interface NavRouteItem {
  path: string;
  label: string;
  shortLabel: string;
  section: NavSection;
  description: string;
  allowedRoles?: readonly DevPersona[];
}
