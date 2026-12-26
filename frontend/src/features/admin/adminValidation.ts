import type { BadgeTone } from '../../components/ui/Badge';
import { ApiClientError } from '../../types/api';
import type {
  CreateReportRequest,
  EnforcementInstruction,
  EvidenceSnapshotValue,
  ListAuditLogsQuery,
  ListReportsQuery,
  ModerationDecisionRequest,
  ModerationDecisionType,
  ReportCategory,
  ReportPriority,
  ReportSortField,
  ReportStatus,
  SortDirection,
  TargetType,
  UpdateReportStatusRequest,
} from '../../types/admin';

export const MAX_TARGET_ID_LENGTH = 64;
export const MAX_TARGET_OWNER_ID_LENGTH = 64;
export const MIN_REPORT_REASON_LENGTH = 5;
export const MAX_REPORT_REASON_LENGTH = 2000;
export const MAX_EVIDENCE_ENTRIES = 20;
export const MAX_EVIDENCE_KEY_LENGTH = 64;
export const MAX_STATUS_REASON_LENGTH = 255;
export const MIN_DECISION_REASON_LENGTH = 3;
export const MAX_DECISION_REASON_LENGTH = 255;
export const MAX_DECISION_RATIONALE_LENGTH = 2000;
export const ADMIN_UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export const TARGET_TYPES: readonly TargetType[] = ['USER', 'GROUP', 'EXPENSE', 'MEDIA', 'COMMENT'];

export const REPORT_CATEGORIES: readonly ReportCategory[] = [
  'SPAM',
  'HARASSMENT',
  'FRAUD',
  'INAPPROPRIATE_CONTENT',
  'MISUSE_OF_EXPENSE',
  'IMPERSONATION',
  'OTHER',
];

export const REPORT_STATUSES: readonly ReportStatus[] = [
  'PENDING',
  'UNDER_REVIEW',
  'APPROVED',
  'DISMISSED',
];

export const REPORT_PRIORITIES: readonly ReportPriority[] = ['LOW', 'NORMAL', 'HIGH', 'URGENT'];

export const MODERATION_DECISION_TYPES: readonly ModerationDecisionType[] = ['APPROVE', 'DISMISS'];

export const ENFORCEMENT_INSTRUCTIONS: readonly EnforcementInstruction[] = [
  'NONE',
  'CONTENT_REMOVAL_REQUESTED',
  'USER_WARNED',
  'USER_SUSPENSION_REQUESTED',
  'GROUP_RESTRICTED',
];

export const REPORT_SORT_FIELDS: readonly ReportSortField[] = [
  'createdAt',
  'updatedAt',
  'priority',
  'status',
];

export const SORT_DIRECTIONS: readonly SortDirection[] = ['DESC', 'ASC'];

const ALLOWED_STATUS_TRANSITIONS: Record<ReportStatus, readonly ReportStatus[]> = {
  PENDING: ['UNDER_REVIEW', 'APPROVED', 'DISMISSED'],
  UNDER_REVIEW: ['PENDING', 'APPROVED', 'DISMISSED'],
  APPROVED: [],
  DISMISSED: [],
};

export interface EvidenceEntryDraft {
  id: string;
  key: string;
  value: string;
}

export interface CreateReportDraft {
  targetType: TargetType | '';
  targetId: string;
  targetOwnerId: string;
  category: ReportCategory | '';
  reason: string;
  evidenceEntries: EvidenceEntryDraft[];
}

export interface UpdateStatusDraft {
  targetStatus: ReportStatus | '';
  reason: string;
}

export interface ModerationDecisionDraft {
  decision: ModerationDecisionType | '';
  reason: string;
  rationale: string;
  enforcementInstruction: EnforcementInstruction;
}

export interface ReportsFilterDraft {
  status: ReportStatus | '';
  category: ReportCategory | '';
  priority: ReportPriority | '';
  targetType: TargetType | '';
  targetId: string;
  assignedAdminId: string;
  createdFrom: string;
  createdTo: string;
  sortBy: ReportSortField;
  direction: SortDirection;
}

export interface AuditLogsFilterDraft {
  actorId: string;
  eventType: string;
  entityType: string;
  entityId: string;
  createdFrom: string;
  createdTo: string;
}

export interface AdminValidationResult<T> {
  value?: T;
  errors: Record<string, string>;
}

export function validateAdminUuid(rawId: string, label = 'Report ID'): string | null {
  const trimmed = rawId.trim();
  if (!trimmed) {
    return `${label} is required.`;
  }
  if (!ADMIN_UUID_PATTERN.test(trimmed)) {
    return `${label} must be a valid UUID.`;
  }
  return null;
}

export function getAllowedNextStatuses(currentStatus: ReportStatus): readonly ReportStatus[] {
  return ALLOWED_STATUS_TRANSITIONS[currentStatus] ?? [];
}

export function isReportTerminal(status: ReportStatus): boolean {
  return status === 'APPROVED' || status === 'DISMISSED';
}

export function statusRequiresReason(targetStatus: ReportStatus): boolean {
  return targetStatus === 'PENDING' || targetStatus === 'APPROVED' || targetStatus === 'DISMISSED';
}

function parseEvidenceScalar(rawValue: string): EvidenceSnapshotValue {
  const trimmed = rawValue.trim();
  if (trimmed === 'null') {
    return null;
  }
  if (trimmed === 'true') {
    return true;
  }
  if (trimmed === 'false') {
    return false;
  }
  if (/^-?\d+(\.\d+)?$/.test(trimmed)) {
    const parsed = Number(trimmed);
    if (Number.isFinite(parsed)) {
      return parsed;
    }
  }
  return trimmed;
}

export function validateCreateReportDraft(
  draft: CreateReportDraft,
): AdminValidationResult<CreateReportRequest> {
  const errors: Record<string, string> = {};

  if (!draft.targetType || !TARGET_TYPES.includes(draft.targetType)) {
    errors.targetType = 'Target type is required.';
  }

  const targetId = draft.targetId.trim();
  if (!targetId) {
    errors.targetId = 'Target ID is required.';
  } else if (targetId.length > MAX_TARGET_ID_LENGTH) {
    errors.targetId = `Target ID must not exceed ${MAX_TARGET_ID_LENGTH} characters.`;
  }

  const targetOwnerId = draft.targetOwnerId.trim();
  if (targetOwnerId.length > MAX_TARGET_OWNER_ID_LENGTH) {
    errors.targetOwnerId = `Target owner ID must not exceed ${MAX_TARGET_OWNER_ID_LENGTH} characters.`;
  }

  if (!draft.category || !REPORT_CATEGORIES.includes(draft.category)) {
    errors.category = 'Report category is required.';
  }

  const reason = draft.reason.trim();
  if (!reason) {
    errors.reason = 'Reason is required.';
  } else if (
    reason.length < MIN_REPORT_REASON_LENGTH ||
    reason.length > MAX_REPORT_REASON_LENGTH
  ) {
    errors.reason = `Reason must be between ${MIN_REPORT_REASON_LENGTH} and ${MAX_REPORT_REASON_LENGTH} characters.`;
  }

  if (draft.evidenceEntries.length > MAX_EVIDENCE_ENTRIES) {
    errors.evidenceSnapshot = `Evidence snapshot must not contain more than ${MAX_EVIDENCE_ENTRIES} entries.`;
  }

  const seenKeys = new Set<string>();
  const evidenceSnapshot: Record<string, EvidenceSnapshotValue> = {};

  draft.evidenceEntries.forEach((entry, index) => {
    const key = entry.key.trim();
    const rawVal = entry.value.trim();
    if (!key && !rawVal) {
      return;
    }
    if (!key) {
      errors[`evidence.${index}.key`] = 'Evidence key is required when value is provided.';
      return;
    }
    if (key.length > MAX_EVIDENCE_KEY_LENGTH) {
      errors[`evidence.${index}.key`] =
        `Evidence key must not exceed ${MAX_EVIDENCE_KEY_LENGTH} characters.`;
      return;
    }
    if (seenKeys.has(key)) {
      errors[`evidence.${index}.key`] = `Duplicate evidence key "${key}".`;
      return;
    }
    seenKeys.add(key);
    evidenceSnapshot[key] = parseEvidenceScalar(entry.value);
  });

  if (Object.keys(errors).length > 0 || !draft.targetType || !draft.category) {
    return { errors };
  }

  const payload: CreateReportRequest = {
    targetType: draft.targetType,
    targetId,
    targetOwnerId: targetOwnerId || null,
    category: draft.category,
    reason,
    evidenceSnapshot: Object.keys(evidenceSnapshot).length > 0 ? evidenceSnapshot : null,
  };

  return { value: payload, errors: {} };
}

export function validateUpdateStatusDraft(
  currentStatus: ReportStatus,
  draft: UpdateStatusDraft,
  expectedVersion: number,
): AdminValidationResult<UpdateReportStatusRequest> {
  const errors: Record<string, string> = {};
  const allowed = getAllowedNextStatuses(currentStatus);

  if (allowed.length === 0) {
    errors.targetStatus = `Report is in terminal status ${currentStatus} and cannot transition further.`;
  } else if (!draft.targetStatus || !allowed.includes(draft.targetStatus)) {
    errors.targetStatus = `Select a valid transition from ${currentStatus}.`;
  }

  const trimmedReason = draft.reason.trim();
  if (draft.targetStatus && statusRequiresReason(draft.targetStatus) && !trimmedReason) {
    errors.reason = `Reason is required when transitioning to ${draft.targetStatus}.`;
  } else if (trimmedReason.length > MAX_STATUS_REASON_LENGTH) {
    errors.reason = `Reason must not exceed ${MAX_STATUS_REASON_LENGTH} characters.`;
  }

  if (Object.keys(errors).length > 0 || !draft.targetStatus) {
    return { errors };
  }

  return {
    errors: {},
    value: {
      targetStatus: draft.targetStatus,
      reason: trimmedReason || null,
      expectedVersion,
    },
  };
}

export function validateModerationDecisionDraft(
  currentStatus: ReportStatus,
  draft: ModerationDecisionDraft,
  expectedVersion: number,
): AdminValidationResult<ModerationDecisionRequest> {
  const errors: Record<string, string> = {};

  if (isReportTerminal(currentStatus)) {
    errors.decision = `Report is already resolved (${currentStatus}).`;
  } else if (!draft.decision || !MODERATION_DECISION_TYPES.includes(draft.decision)) {
    errors.decision = 'Moderation decision (APPROVE or DISMISS) is required.';
  }

  const reason = draft.reason.trim();
  if (!reason) {
    errors.reason = 'Decision reason is required.';
  } else if (
    reason.length < MIN_DECISION_REASON_LENGTH ||
    reason.length > MAX_DECISION_REASON_LENGTH
  ) {
    errors.reason = `Decision reason must be between ${MIN_DECISION_REASON_LENGTH} and ${MAX_DECISION_REASON_LENGTH} characters.`;
  }

  const rationale = draft.rationale.trim();
  if (rationale.length > MAX_DECISION_RATIONALE_LENGTH) {
    errors.rationale = `Rationale must not exceed ${MAX_DECISION_RATIONALE_LENGTH} characters.`;
  }

  if (!ENFORCEMENT_INSTRUCTIONS.includes(draft.enforcementInstruction)) {
    errors.enforcementInstruction = 'Select a valid enforcement instruction.';
  } else if (draft.decision === 'DISMISS' && draft.enforcementInstruction !== 'NONE') {
    errors.enforcementInstruction =
      'Enforcement instruction must be NONE when dismissing a report.';
  }

  if (Object.keys(errors).length > 0 || !draft.decision) {
    return { errors };
  }

  return {
    errors: {},
    value: {
      decision: draft.decision,
      reason,
      rationale: rationale || null,
      enforcementInstruction: draft.enforcementInstruction,
      expectedVersion,
    },
  };
}

function parseOptionalUtcTimestamp(rawValue: string, fieldLabel: string): {
  iso?: string;
  error?: string;
} {
  const trimmed = rawValue.trim();
  if (!trimmed) {
    return {};
  }
  const parsed = Date.parse(trimmed);
  if (Number.isNaN(parsed)) {
    return { error: `${fieldLabel} must be a valid date and time.` };
  }
  return { iso: new Date(parsed).toISOString() };
}

export function validateReportsFilterDraft(
  draft: ReportsFilterDraft,
  page: number,
  size = 20,
): AdminValidationResult<ListReportsQuery> {
  const errors: Record<string, string> = {};
  const from = parseOptionalUtcTimestamp(draft.createdFrom, 'Created From');
  const to = parseOptionalUtcTimestamp(draft.createdTo, 'Created To');

  if (from.error) {
    errors.createdFrom = from.error;
  }
  if (to.error) {
    errors.createdTo = to.error;
  }
  if (from.iso && to.iso && Date.parse(from.iso) > Date.parse(to.iso)) {
    errors.createdTo = 'Created To must not be earlier than Created From.';
  }

  if (Object.keys(errors).length > 0) {
    return { errors };
  }

  return {
    errors: {},
    value: {
      page,
      size,
      status: draft.status || undefined,
      category: draft.category || undefined,
      priority: draft.priority || undefined,
      targetType: draft.targetType || undefined,
      targetId: draft.targetId.trim() || undefined,
      assignedAdminId: draft.assignedAdminId.trim() || undefined,
      createdFrom: from.iso,
      createdTo: to.iso,
      sortBy: draft.sortBy,
      direction: draft.direction,
    },
  };
}

export function validateAuditLogsFilterDraft(
  draft: AuditLogsFilterDraft,
  page: number,
  size = 20,
): AdminValidationResult<ListAuditLogsQuery> {
  const errors: Record<string, string> = {};

  const entityIdTrimmed = draft.entityId.trim();
  if (entityIdTrimmed) {
    const uuidErr = validateAdminUuid(entityIdTrimmed, 'Entity ID');
    if (uuidErr) {
      errors.entityId = uuidErr;
    }
  }

  const from = parseOptionalUtcTimestamp(draft.createdFrom, 'Created From');
  const to = parseOptionalUtcTimestamp(draft.createdTo, 'Created To');
  if (from.error) {
    errors.createdFrom = from.error;
  }
  if (to.error) {
    errors.createdTo = to.error;
  }
  if (from.iso && to.iso && Date.parse(from.iso) > Date.parse(to.iso)) {
    errors.createdTo = 'Created To must not be earlier than Created From.';
  }

  if (Object.keys(errors).length > 0) {
    return { errors };
  }

  return {
    errors: {},
    value: {
      page,
      size,
      actorId: draft.actorId.trim() || undefined,
      eventType: draft.eventType.trim() || undefined,
      entityType: draft.entityType.trim() || undefined,
      entityId: entityIdTrimmed || undefined,
      createdFrom: from.iso,
      createdTo: to.iso,
    },
  };
}

export function getReportStatusBadgeTone(status: ReportStatus): BadgeTone {
  switch (status) {
    case 'APPROVED':
      return 'success';
    case 'UNDER_REVIEW':
      return 'info';
    case 'PENDING':
      return 'warning';
    case 'DISMISSED':
      return 'danger';
    default:
      return 'info';
  }
}

export function getPriorityBadgeTone(priority: ReportPriority): BadgeTone {
  switch (priority) {
    case 'URGENT':
    case 'HIGH':
      return 'danger';
    case 'NORMAL':
      return 'info';
    case 'LOW':
      return 'success';
    default:
      return 'info';
  }
}

export function getEnforcementBadgeTone(instruction: EnforcementInstruction): BadgeTone {
  switch (instruction) {
    case 'NONE':
      return 'info';
    case 'USER_WARNED':
      return 'warning';
    case 'CONTENT_REMOVAL_REQUESTED':
    case 'USER_SUSPENSION_REQUESTED':
    case 'GROUP_RESTRICTED':
      return 'danger';
    default:
      return 'info';
  }
}

export function formatAdminJsonBlock(value: Record<string, unknown> | null): string | null {
  if (!value || Object.keys(value).length === 0) {
    return null;
  }
  try {
    return JSON.stringify(value, null, 2);
  } catch {
    return null;
  }
}

export function describeAdminApiError(
  error: unknown,
  context: 'moderation' | 'audit' | 'submission' = 'moderation',
): {
  title: string;
  message: string;
  status: number;
  isBoundaryUnavailable: boolean;
  isAccessDenied: boolean;
  fieldErrors?: Record<string, string>;
} {
  if (error instanceof ApiClientError) {
    if (error.status === 401) {
      return {
        title: 'Authentication Required (HTTP 401)',
        message:
          'This request reached Admin Service via APISIX without a verified Bearer JWT session. Sign in once Identity Service authentication is wired.',
        status: 401,
        isBoundaryUnavailable: true,
        isAccessDenied: false,
      };
    }
    if (error.status === 403) {
      const defaultMessage =
        context === 'audit'
          ? 'Immutable audit logs are restricted strictly to authenticated users holding the ADMIN role. MODERATOR-only and standard user accounts receive HTTP 403.'
          : 'You do not have sufficient permission (ADMIN or MODERATOR required, or self-moderation is prohibited) for this operation.';
      return {
        title:
          context === 'audit'
            ? 'ADMIN Role Required for Audit Logs (HTTP 403)'
            : 'Access Denied (HTTP 403)',
        message: error.message || defaultMessage,
        status: 403,
        isBoundaryUnavailable: false,
        isAccessDenied: true,
      };
    }
    if (error.status === 404) {
      return {
        title: 'Report Not Found (HTTP 404)',
        message: error.message || 'The requested moderation report does not exist.',
        status: 404,
        isBoundaryUnavailable: false,
        isAccessDenied: false,
      };
    }
    if (error.status === 409) {
      return {
        title: 'Conflict or Invalid State Transition (HTTP 409)',
        message:
          error.message ||
          'The report state, active duplicate report rule, or version changed before this request completed. Refresh and review the latest state.',
        status: 409,
        isBoundaryUnavailable: false,
        isAccessDenied: false,
      };
    }
    if (error.status === 503) {
      return {
        title: 'Admin Service Unavailable (HTTP 503)',
        message: error.message || 'Admin Service or upstream dependencies are currently unavailable.',
        status: 503,
        isBoundaryUnavailable: true,
        isAccessDenied: false,
      };
    }
    if (error.kind === 'timeout' || error.kind === 'network') {
      return {
        title: error.kind === 'timeout' ? 'Gateway Request Timed Out' : 'Gateway Network Error',
        message: error.message,
        status: error.status,
        isBoundaryUnavailable: false,
        isAccessDenied: false,
      };
    }
    return {
      title: error.status > 0 ? `Request Failed (HTTP ${error.status})` : 'Request Failed',
      message: error.message,
      status: error.status,
      isBoundaryUnavailable: false,
      isAccessDenied: false,
      fieldErrors: error.fieldErrors,
    };
  }

  return {
    title: 'Unexpected Error',
    message: error instanceof Error ? error.message : 'An unexpected error occurred.',
    status: 0,
    isBoundaryUnavailable: false,
    isAccessDenied: false,
  };
}

/**
 * Prevents concurrent duplicate form or moderation mutation dispatches while preserving clean reset on completion.
 */
export function createSingleFlightGuard() {
  let active = false;

  return {
    isRunning(): boolean {
      return active;
    },
    async run<T>(task: () => Promise<T>): Promise<{ executed: boolean; result?: T }> {
      if (active) {
        return { executed: false };
      }
      active = true;
      try {
        const result = await task();
        return { executed: true, result };
      } finally {
        active = false;
      }
    },
  };
}
