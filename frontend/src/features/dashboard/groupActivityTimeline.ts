import type { BadgeTone } from '../../components/ui/Badge';
import type { ExpenseResponse, SettlementResponse } from '../../types/expense';
import type { MediaGalleryItemResponse } from '../../types/media';
import { formatIsoDateTime } from '../expenses/expenseValidation';

export type GroupTimelineKind = 'expense' | 'settlement' | 'media';

export interface GroupTimelineMetadataItem {
  label: string;
  value: string;
}

export interface GroupTimelineItem {
  id: string;
  entityId: string;
  actorId?: string;
  kind: GroupTimelineKind;
  kindLabel: string;
  title: string;
  subtitle: string;
  statusLabel: string;
  statusTone: BadgeTone;
  isMuted: boolean;
  primaryMetric?: string;
  timestampIso: string | null;
  timestampMs: number | null;
  timestampLabel: string;
  timeOnlyLabel: string;
  dateKey: string;
  metadata: GroupTimelineMetadataItem[];
  thumbnailUrl?: string;
  thumbnailAlt?: string;
  mediaAsset?: MediaGalleryItemResponse;
  actionTo: string;
  actionLabel: string;
}

export interface TimelineDateGroup {
  dateKey: string;
  dateLabel: string;
  items: GroupTimelineItem[];
}

export interface BuildGroupActivityTimelineInput {
  expenses: readonly ExpenseResponse[];
  settlements: readonly SettlementResponse[];
  media: readonly MediaGalleryItemResponse[];
  thumbnailUrls?: Readonly<Record<string, string>>;
  now?: Date;
}

function parseTimestampMs(iso: string | null | undefined): number | null {
  if (typeof iso !== 'string') {
    return null;
  }
  const trimmed = iso.trim();
  if (!trimmed) {
    return null;
  }
  const parsed = Date.parse(trimmed);
  return Number.isFinite(parsed) ? parsed : null;
}

function toLocalDateKey(date: Date): string {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

export function formatTimelineCurrency(amountMinor: number, currency: string): string {
  const safeCurrency = currency.trim().toUpperCase() || 'CUR';
  const sign = amountMinor < 0 ? '-' : '';
  const abs = Math.abs(amountMinor);
  const whole = Math.floor(abs / 100);
  const cents = String(abs % 100).padStart(2, '0');
  return `${sign}${safeCurrency} ${whole.toLocaleString()}.${cents}`;
}

export function formatMediaSizeBytes(sizeBytes: number): string {
  if (!Number.isFinite(sizeBytes) || sizeBytes < 0) {
    return 'Unknown size';
  }
  if (sizeBytes < 1024) {
    return `${sizeBytes} B`;
  }
  const kb = sizeBytes / 1024;
  if (kb < 1024) {
    return `${kb.toFixed(1)} KB`;
  }
  return `${(kb / 1024).toFixed(2)} MB`;
}

function formatTimeOnly(timestampMs: number | null): string {
  if (timestampMs === null) {
    return 'Time unavailable';
  }
  return new Intl.DateTimeFormat(undefined, {
    timeStyle: 'short',
  }).format(new Date(timestampMs));
}

function formatDateSeparatorLabel(dateKey: string, now: Date): string {
  if (dateKey === 'unknown') {
    return 'Date unavailable';
  }
  const todayKey = toLocalDateKey(now);
  if (dateKey === todayKey) {
    return 'Today';
  }
  const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1);
  if (dateKey === toLocalDateKey(yesterday)) {
    return 'Yesterday';
  }
  const parts = dateKey.split('-');
  const year = Number(parts[0]);
  const month = Number(parts[1]);
  const day = Number(parts[2]);
  if (!Number.isFinite(year) || !Number.isFinite(month) || !Number.isFinite(day)) {
    return dateKey;
  }
  return new Intl.DateTimeFormat(undefined, {
    dateStyle: 'long',
  }).format(new Date(year, month - 1, day));
}

function mapExpenseItem(expense: ExpenseResponse): GroupTimelineItem {
  const timestampMs = parseTimestampMs(expense.createdAt);
  const rawIso = typeof expense.createdAt === 'string' && expense.createdAt.trim() ? expense.createdAt : null;
  const dateKey = timestampMs !== null ? toLocalDateKey(new Date(timestampMs)) : 'unknown';
  const effectiveMinor =
    typeof expense.effectiveAmountMinor === 'number' ? expense.effectiveAmountMinor : expense.amountMinor;
  const isAdjusted = effectiveMinor !== expense.amountMinor;
  const isCancelled = expense.status === 'CANCELLED';

  const metadata: GroupTimelineMetadataItem[] = [
    { label: 'Paid by', value: expense.payerUserId },
  ];
  if (isAdjusted) {
    metadata.push({
      label: 'Original',
      value: formatTimelineCurrency(expense.amountMinor, expense.currency),
    });
  }
  metadata.push({ label: 'Split details', value: 'View breakdown' });

  return {
    id: `expense:${expense.id}`,
    entityId: expense.id,
    actorId: expense.payerUserId,
    kind: 'expense',
    kindLabel: 'Expense',
    title: expense.description.trim() || 'Untitled expense',
    subtitle: `Paid by ${expense.payerUserId}`,
    statusLabel: expense.status,
    statusTone: isCancelled ? 'danger' : 'success',
    isMuted: isCancelled,
    primaryMetric: formatTimelineCurrency(effectiveMinor, expense.currency),
    timestampIso: rawIso,
    timestampMs,
    timestampLabel: timestampMs !== null && rawIso ? formatIsoDateTime(rawIso) : 'Time unavailable',
    timeOnlyLabel: formatTimeOnly(timestampMs),
    dateKey,
    metadata,
    actionTo: `/expenses/${encodeURIComponent(expense.id)}`,
    actionLabel: 'View expense',
  };
}

function mapSettlementItem(settlement: SettlementResponse): GroupTimelineItem {
  const timestampMs = parseTimestampMs(settlement.createdAt);
  const rawIso =
    typeof settlement.createdAt === 'string' && settlement.createdAt.trim() ? settlement.createdAt : null;
  const dateKey = timestampMs !== null ? toLocalDateKey(new Date(timestampMs)) : 'unknown';
  const isCancelled = settlement.status === 'CANCELLED';

  return {
    id: `settlement:${settlement.id}`,
    entityId: settlement.id,
    actorId: settlement.fromUserId,
    kind: 'settlement',
    kindLabel: 'Settlement',
    title: `${settlement.fromUserId} paid ${settlement.toUserId}`,
    subtitle: `Recorded transfer between group members`,
    statusLabel: settlement.status,
    statusTone: isCancelled ? 'danger' : 'success',
    isMuted: isCancelled,
    primaryMetric: formatTimelineCurrency(settlement.amountMinor, settlement.currency),
    timestampIso: rawIso,
    timestampMs,
    timestampLabel: timestampMs !== null && rawIso ? formatIsoDateTime(rawIso) : 'Time unavailable',
    timeOnlyLabel: formatTimeOnly(timestampMs),
    dateKey,
    metadata: [
      { label: 'From', value: settlement.fromUserId },
      { label: 'To', value: settlement.toUserId },
    ],
    actionTo: `/settlements?groupId=${encodeURIComponent(settlement.groupId)}`,
    actionLabel: 'View settlements',
  };
}

function mapMediaItem(
  media: MediaGalleryItemResponse,
  thumbnailUrls?: Readonly<Record<string, string>>,
): GroupTimelineItem {
  const timestampMs = parseTimestampMs(media.createdAt);
  const rawIso = typeof media.createdAt === 'string' && media.createdAt.trim() ? media.createdAt : null;
  const dateKey = timestampMs !== null ? toLocalDateKey(new Date(timestampMs)) : 'unknown';
  const captionText = typeof media.caption === 'string' ? media.caption.trim() : '';
  const thumbnailUrl = thumbnailUrls?.[media.mediaAssetId];

  const metadata: GroupTimelineMetadataItem[] = [
    { label: 'File', value: media.originalFilename },
    { label: 'Size', value: formatMediaSizeBytes(media.sizeBytes) },
  ];
  if (typeof media.width === 'number' && typeof media.height === 'number' && media.width > 0 && media.height > 0) {
    metadata.push({ label: 'Dimensions', value: `${media.width} × ${media.height}` });
  }

  return {
    id: `media:${media.mediaAssetId}`,
    entityId: media.mediaAssetId,
    actorId: media.uploadedBy,
    kind: 'media',
    kindLabel: 'Shared Photo',
    title: captionText || media.originalFilename || 'Shared photo',
    subtitle: `Shared by ${media.uploadedBy}`,
    statusLabel: 'READY',
    statusTone: 'info',
    isMuted: false,
    timestampIso: rawIso,
    timestampMs,
    timestampLabel: timestampMs !== null && rawIso ? formatIsoDateTime(rawIso) : 'Time unavailable',
    timeOnlyLabel: formatTimeOnly(timestampMs),
    dateKey,
    metadata,
    thumbnailUrl,
    thumbnailAlt: captionText || media.originalFilename || 'Shared group photo',
    mediaAsset: media,
    actionTo: `/media/${encodeURIComponent(media.mediaAssetId)}`,
    actionLabel: 'View photo',
  };
}

/**
 * Merges expenses, settlements, and ready media items into a deduplicated,
 * chronologically ordered list grouped by local calendar day.
 */
export function buildGroupActivityTimeline(input: BuildGroupActivityTimelineInput): TimelineDateGroup[] {
  const now = input.now ?? new Date();
  const seenIds = new Set<string>();
  const items: GroupTimelineItem[] = [];

  for (const expense of input.expenses) {
    const mapped = mapExpenseItem(expense);
    if (!seenIds.has(mapped.id)) {
      seenIds.add(mapped.id);
      items.push(mapped);
    }
  }

  for (const settlement of input.settlements) {
    const mapped = mapSettlementItem(settlement);
    if (!seenIds.has(mapped.id)) {
      seenIds.add(mapped.id);
      items.push(mapped);
    }
  }

  for (const mediaItem of input.media) {
    const mapped = mapMediaItem(mediaItem, input.thumbnailUrls);
    if (!seenIds.has(mapped.id)) {
      seenIds.add(mapped.id);
      items.push(mapped);
    }
  }

  items.sort((a, b) => {
    if (a.timestampMs === null && b.timestampMs === null) {
      return a.id.localeCompare(b.id);
    }
    if (a.timestampMs === null) {
      return -1;
    }
    if (b.timestampMs === null) {
      return 1;
    }
    if (a.timestampMs !== b.timestampMs) {
      return a.timestampMs - b.timestampMs;
    }
    return a.id.localeCompare(b.id);
  });

  const groups: TimelineDateGroup[] = [];
  const groupIndexByDateKey = new Map<string, number>();

  for (const item of items) {
    const existingIndex = groupIndexByDateKey.get(item.dateKey);
    if (existingIndex !== undefined) {
      const targetGroup = groups[existingIndex];
      if (targetGroup) {
        targetGroup.items.push(item);
      }
    } else {
      groupIndexByDateKey.set(item.dateKey, groups.length);
      groups.push({
        dateKey: item.dateKey,
        dateLabel: formatDateSeparatorLabel(item.dateKey, now),
        items: [item],
      });
    }
  }

  return groups;
}
