import { cn } from '../../utils/cn';

type AvatarSize = 'sm' | 'md' | 'lg';
type AvatarKind = 'group' | 'user' | 'brand';

interface AvatarProps {
  label: string;
  size?: AvatarSize;
  kind?: AvatarKind;
  className?: string;
}

const AVATAR_TONES = ['teal', 'emerald', 'slate', 'moss'] as const;

function computeInitials(label: string): string {
  const clean = label
    .trim()
    .replace(/^dev-user-/i, '')
    .replace(/[^a-zA-Z0-9\s_-]/g, ' ');
  if (!clean.trim()) {
    return 'CU';
  }
  const parts = clean.split(/[\s_-]+/).filter(Boolean);
  const first = parts[0]?.[0];
  const second = parts[1]?.[0];
  if (first && second) {
    return `${first}${second}`.toUpperCase();
  }
  return clean.trim().slice(0, 2).toUpperCase();
}

function computeTone(label: string, kind: AvatarKind): (typeof AVATAR_TONES)[number] {
  if (kind === 'brand') {
    return 'emerald';
  }
  let hash = 0;
  for (let i = 0; i < label.length; i += 1) {
    hash = (hash * 31 + label.charCodeAt(i)) >>> 0;
  }
  return AVATAR_TONES[hash % AVATAR_TONES.length] ?? 'emerald';
}

export function Avatar({ label, size = 'md', kind = 'group', className }: AvatarProps) {
  const initials = computeInitials(label);
  const tone = computeTone(label, kind);

  return (
    <span
      className={cn('wa-avatar', `wa-avatar-${size}`, `wa-avatar-${tone}`, className)}
      aria-hidden="true"
    >
      {initials}
    </span>
  );
}
