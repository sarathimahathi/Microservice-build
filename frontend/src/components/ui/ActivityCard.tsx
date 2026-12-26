import { Link } from 'react-router-dom';
import { SafeImage } from '@/components/ui/SafeImage';
import { cn } from '@/utils/cn';
import type { BadgeTone } from './Badge';

export type ActivityCardKind = 'expense' | 'settlement' | 'media' | 'system';

interface ActivityCardProps {
  kind: ActivityCardKind;
  kindLabel?: string;
  direction?: 'incoming' | 'outgoing';
  senderName?: string;
  title: string;
  subtitle?: string;
  statusLabel?: string;
  statusTone?: BadgeTone;
  muted?: boolean;
  timestampLabel?: string;
  primaryMetric?: string;
  thumbnailUrl?: string;
  thumbnailAlt?: string;
  thumbnailFallbackText?: string;
  onMediaClick?: () => void;
  actionTo?: string;
  actionLabel?: string;
  className?: string;
}

const DEFAULT_KIND_LABELS: Record<ActivityCardKind, string> = {
  expense: 'Expense',
  settlement: 'Settlement',
  media: 'Photo',
  system: 'Notice',
};

export function ActivityCard({
  kind,
  kindLabel,
  direction = 'incoming',
  senderName,
  title,
  subtitle,
  statusLabel,
  muted = false,
  timestampLabel,
  primaryMetric,
  thumbnailUrl,
  thumbnailAlt,
  thumbnailFallbackText,
  onMediaClick,
  actionTo,
  actionLabel,
  className,
}: ActivityCardProps) {
  const resolvedKindLabel = kindLabel ?? DEFAULT_KIND_LABELS[kind];

  if (kind === 'system') {
    return (
      <div className={cn('wa-activity-system-row', className)}>
        <div className="wa-activity-system-pill">
          <span className="wa-activity-system-title">{title}</span>
          {subtitle ? <span>{subtitle}</span> : null}
        </div>
      </div>
    );
  }

  const isOutgoing = direction === 'outgoing';
  const showCancelledNote = muted && statusLabel === 'CANCELLED';

  return (
    <div className={cn('wa-bubble-row', isOutgoing ? 'is-outgoing' : 'is-incoming', className)}>
      <article
        className={cn(
          'wa-msg-bubble',
          isOutgoing ? 'wa-msg-outgoing' : 'wa-msg-incoming',
          kind === 'media' && 'wa-msg-media-bubble',
          muted && 'wa-msg-muted',
        )}
      >
        {!isOutgoing && senderName ? (
          <div className="wa-msg-sender">{senderName}</div>
        ) : null}

        {kind === 'media' ? (
          <>
            {thumbnailUrl ? (
              onMediaClick ? (
                <button
                  type="button"
                  className="wa-msg-photo-trigger"
                  onClick={onMediaClick}
                  aria-label={`View full size photo: ${title}`}
                >
                  <SafeImage
                    src={thumbnailUrl}
                    alt={thumbnailAlt ?? title}
                    className="wa-msg-photo-img"
                    loading="lazy"
                  />
                </button>
              ) : actionTo ? (
                <Link to={actionTo} className="wa-msg-photo-trigger" aria-label={title}>
                  <SafeImage
                    src={thumbnailUrl}
                    alt={thumbnailAlt ?? title}
                    className="wa-msg-photo-img"
                    loading="lazy"
                  />
                </Link>
              ) : (
                <div className="wa-msg-photo-trigger">
                  <SafeImage
                    src={thumbnailUrl}
                    alt={thumbnailAlt ?? title}
                    className="wa-msg-photo-img"
                    loading="lazy"
                  />
                </div>
              )
            ) : thumbnailFallbackText ? (
              <div className="wa-activity-media-placeholder">{thumbnailFallbackText}</div>
            ) : null}

            <div className="wa-msg-caption-row">
              <p className="wa-msg-caption">{title}</p>
              <span className="wa-msg-time-row">
                {actionTo ? (
                  <Link to={actionTo} className="wa-msg-inline-link">
                    Details
                  </Link>
                ) : null}
                {timestampLabel ? <span className="wa-msg-time">{timestampLabel}</span> : null}
              </span>
            </div>
          </>
        ) : (
          <div className="wa-msg-card-body">
            <div className="wa-msg-attach-card">
              <div className="wa-msg-attach-top">
                <span className="wa-msg-attach-type">
                  {resolvedKindLabel}
                  {showCancelledNote ? ' · Cancelled' : ''}
                </span>
                {primaryMetric ? (
                  <strong className="wa-msg-attach-amount">{primaryMetric}</strong>
                ) : null}
              </div>
              <h3 className="wa-msg-attach-title">{title}</h3>
              {subtitle ? <p className="wa-msg-attach-sub">{subtitle}</p> : null}
            </div>

            <div className="wa-msg-footer">
              {actionTo && actionLabel ? (
                <Link to={actionTo} className="wa-msg-inline-link">
                  {actionLabel} &rsaquo;
                </Link>
              ) : (
                <span />
              )}
              {timestampLabel ? <span className="wa-msg-time">{timestampLabel}</span> : null}
            </div>
          </div>
        )}
      </article>
    </div>
  );
}
