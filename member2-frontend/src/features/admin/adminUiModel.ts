import type {
  AdminAuditLogResponse,
  ModerationActionType,
  PageResponse,
  ReportSummaryResponse,
} from '../../types/admin';

export interface ModerationPageOverview {
  totalMatching: number;
  pageItemCount: number;
  pendingOnPage: number;
  underReviewOnPage: number;
  resolvedOnPage: number;
}

export interface AuditPageOverview {
  totalMatching: number;
  pageItemCount: number;
  uniqueActorsOnPage: number;
  uniqueEventsOnPage: number;
}

export function summarizeModerationPage(
  pageData: PageResponse<ReportSummaryResponse>,
): ModerationPageOverview {
  let pendingOnPage = 0;
  let underReviewOnPage = 0;
  let resolvedOnPage = 0;

  for (const report of pageData.content) {
    if (report.status === 'PENDING') {
      pendingOnPage += 1;
    } else if (report.status === 'UNDER_REVIEW') {
      underReviewOnPage += 1;
    } else if (report.status === 'APPROVED' || report.status === 'DISMISSED') {
      resolvedOnPage += 1;
    }
  }

  return {
    totalMatching: pageData.totalElements,
    pageItemCount: pageData.content.length,
    pendingOnPage,
    underReviewOnPage,
    resolvedOnPage,
  };
}

export function summarizeAuditPage(
  pageData: PageResponse<AdminAuditLogResponse>,
): AuditPageOverview {
  const actors = new Set<string>();
  const events = new Set<string>();
  for (const entry of pageData.content) {
    if (entry.actorId) {
      actors.add(entry.actorId);
    }
    if (entry.eventType) {
      events.add(entry.eventType);
    }
  }
  return {
    totalMatching: pageData.totalElements,
    pageItemCount: pageData.content.length,
    uniqueActorsOnPage: actors.size,
    uniqueEventsOnPage: events.size,
  };
}

export function formatModerationActionLabel(actionType: ModerationActionType): string {
  switch (actionType) {
    case 'START_REVIEW':
      return 'Claimed for Review';
    case 'RELEASE_TO_QUEUE':
      return 'Released to Queue';
    case 'APPROVE_REPORT':
      return 'Approved Report';
    case 'DISMISS_REPORT':
      return 'Dismissed Report';
    case 'CHANGE_PRIORITY':
      return 'Changed Priority';
    default:
      return actionType;
  }
}

export function isSelfModerationCandidate(
  report: Pick<ReportSummaryResponse, 'reporterUserId' | 'targetOwnerId'>,
  currentUserId: string | undefined,
): boolean {
  const actor = (currentUserId ?? '').trim();
  if (!actor) {
    return false;
  }
  return report.reporterUserId === actor || report.targetOwnerId === actor;
}

export function formatEvidenceEntries(
  snapshot: Record<string, unknown> | null,
): Array<{ key: string; value: string }> {
  if (!snapshot) {
    return [];
  }
  return Object.entries(snapshot).map(([key, value]) => {
    if (value === null) {
      return { key, value: 'null' };
    }
    if (typeof value === 'object') {
      try {
        return { key, value: JSON.stringify(value) };
      } catch {
        return { key, value: '[object]' };
      }
    }
    return { key, value: String(value) };
  });
}
