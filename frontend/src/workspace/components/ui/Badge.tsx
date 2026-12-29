import type { ReactNode } from 'react';
import { cn } from '../../utils/cn';

export type BadgeTone = 'info' | 'warning' | 'success' | 'danger';

interface BadgeProps {
  tone?: BadgeTone;
  children: ReactNode;
  className?: string;
}

export function Badge({ tone = 'info', children, className }: BadgeProps) {
  return <span className={cn('badge', `badge-${tone}`, className)}>{children}</span>;
}
