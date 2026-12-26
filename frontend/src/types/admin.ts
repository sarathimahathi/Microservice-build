import type { PaginationParams } from './api';

export type TargetType = 'USER' | 'GROUP' | 'EXPENSE' | 'MEDIA' | 'COMMENT';

export type ReportCategory =
  | 'SPAM'
  | 'HARASSMENT'
  | 'FRAUD'
  | 'INAPPROPRIATE_CONTENT'
  | 'MISUSE_OF_EXPENSE'
  | 'IMPERSONATION'
  | 'OTHER';

export type ReportStatus = 'PENDING' | 'UNDER_REVIEW' | 'APPROVED' | 'DISMISSED';

export type ReportPriority = 'LOW' | 'NORMAL' | 'HIGH' | 'URGENT';

export type ModerationDecisionType = 'APPROVE' | 'DISMISS';

export type ModerationActionType =
  | 'START_REVIEW'
  | 'RELEASE_TO_QUEUE'
  | 'APPROVE_REPORT'
  | 'DISMISS_REPORT'
  | 'CHANGE_PRIORITY';

export type EnforcementInstruction =
  | 'NONE'
  | 'CONTENT_REMOVAL_REQUESTED'
  | 'USER_WARNED'
  | 'USER_SUSPENSION_REQUESTED'
  | 'GROUP_RESTRICTED';

export type SortDirection = 'ASC' | 'DESC';

export type ReportSortField = 'createdAt' | 'updatedAt' | 'priority' | 'status';

export type EvidenceSnapshotValue = string | number | boolean | null;

export interface CreateReportRequest {
  targetType: TargetType;
  targetId: string;
  targetOwnerId?: string | null;
  category: ReportCategory;
  reason: string;
  evidenceSnapshot?: Record<string, EvidenceSnapshotValue> | null;
}

export interface ReportCreatedResponse {
  id: string;
  targetType: TargetType;
  targetId: string;
  category: ReportCategory;
  status: ReportStatus;
  priority: ReportPriority;
  createdAt: string;
}

export interface ReportSummaryResponse {
  id: string;
  reporterUserId: string;
  targetType: TargetType;
  targetId: string;
  targetOwnerId: string | null;
  category: ReportCategory;
  status: ReportStatus;
  priority: ReportPriority;
  assignedAdminId: string | null;
  resolvedByAdminId: string | null;
  resolvedAt: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface ReportDetailResponse {
  id: string;
  reporterUserId: string;
  targetType: TargetType;
  targetId: string;
  targetOwnerId: string | null;
  category: ReportCategory;
  reason: string;
  evidenceSnapshot: Record<string, unknown> | null;
  status: ReportStatus;
  priority: ReportPriority;
  assignedAdminId: string | null;
  resolvedByAdminId: string | null;
  resolvedAt: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface UpdateReportStatusRequest {
  targetStatus: ReportStatus;
  reason?: string | null;
  expectedVersion?: number | null;
}

export interface ModerationDecisionRequest {
  decision: ModerationDecisionType;
  reason: string;
  rationale?: string | null;
  enforcementInstruction?: EnforcementInstruction | null;
  expectedVersion?: number | null;
}

export interface ModerationDecisionResponse {
  actionId: string;
  reportId: string;
  actionType: ModerationActionType;
  previousStatus: ReportStatus;
  newStatus: ReportStatus;
  reason: string;
  rationale: string | null;
  enforcementInstruction: EnforcementInstruction;
  adminId: string;
  reportVersion: number;
  decidedAt: string;
}

export interface ModerationActionResponse {
  id: string;
  reportId: string;
  adminId: string;
  actionType: ModerationActionType;
  previousStatus: ReportStatus;
  newStatus: ReportStatus;
  reason: string;
  rationale: string | null;
  enforcementInstruction: EnforcementInstruction;
  createdAt: string;
}

export interface AdminAuditLogResponse {
  id: string;
  actorId: string;
  actorRoles: string;
  eventType: string;
  entityType: string;
  entityId: string | null;
  correlationId: string | null;
  beforeState: Record<string, unknown> | null;
  afterState: Record<string, unknown> | null;
  createdAt: string;
}

export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  first: boolean;
  last: boolean;
}

export interface ListReportsQuery extends PaginationParams {
  status?: ReportStatus;
  category?: ReportCategory;
  priority?: ReportPriority;
  targetType?: TargetType;
  targetId?: string;
  assignedAdminId?: string;
  createdFrom?: string;
  createdTo?: string;
  sortBy?: ReportSortField;
  direction?: SortDirection;
}

export interface ListAuditLogsQuery extends PaginationParams {
  actorId?: string;
  eventType?: string;
  entityType?: string;
  entityId?: string;
  createdFrom?: string;
  createdTo?: string;
}
