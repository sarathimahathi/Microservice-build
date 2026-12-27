import { apiRequest, buildQueryString } from './client';
import type { ApiCallContext, PaginationParams } from '../../types/api';
import type {
  AdminAuditLogResponse,
  CreateReportRequest,
  ListAuditLogsQuery,
  ListReportsQuery,
  ModerationActionResponse,
  ModerationDecisionRequest,
  ModerationDecisionResponse,
  PageResponse,
  ReportCreatedResponse,
  ReportDetailResponse,
  ReportSummaryResponse,
  UpdateReportStatusRequest,
} from '../../types/admin';

export type AdminApiRequester = typeof apiRequest;

export function createAdminApi(request: AdminApiRequester = apiRequest) {
  return {
    submitReport(
      payload: CreateReportRequest,
      context?: ApiCallContext,
    ): Promise<ReportCreatedResponse> {
      return request<ReportCreatedResponse>('/api/v1/reports', {
        method: 'POST',
        body: payload,
        ...context,
      });
    },

    listReports(
      query?: ListReportsQuery,
      context?: ApiCallContext,
    ): Promise<PageResponse<ReportSummaryResponse>> {
      const qs = buildQueryString(query);
      return request<PageResponse<ReportSummaryResponse>>(`/api/v1/admin/reports${qs}`, {
        method: 'GET',
        ...context,
      });
    },

    listPendingReports(
      query?: PaginationParams,
      context?: ApiCallContext,
    ): Promise<PageResponse<ReportSummaryResponse>> {
      const qs = buildQueryString(query);
      return request<PageResponse<ReportSummaryResponse>>(`/api/v1/admin/reports/pending${qs}`, {
        method: 'GET',
        ...context,
      });
    },

    getReportDetails(reportId: string, context?: ApiCallContext): Promise<ReportDetailResponse> {
      return request<ReportDetailResponse>(`/api/v1/admin/reports/${encodeURIComponent(reportId)}`, {
        method: 'GET',
        ...context,
      });
    },

    updateReportStatus(
      reportId: string,
      payload: UpdateReportStatusRequest,
      context?: ApiCallContext,
    ): Promise<ReportDetailResponse> {
      return request<ReportDetailResponse>(
        `/api/v1/admin/reports/${encodeURIComponent(reportId)}/status`,
        {
          method: 'PATCH',
          body: payload,
          ...context,
        },
      );
    },

    recordModerationDecision(
      reportId: string,
      payload: ModerationDecisionRequest,
      context?: ApiCallContext,
    ): Promise<ModerationDecisionResponse> {
      return request<ModerationDecisionResponse>(
        `/api/v1/admin/reports/${encodeURIComponent(reportId)}/decisions`,
        {
          method: 'POST',
          body: payload,
          ...context,
        },
      );
    },

    getReportHistory(
      reportId: string,
      query?: PaginationParams,
      context?: ApiCallContext,
    ): Promise<PageResponse<ModerationActionResponse>> {
      const qs = buildQueryString(query);
      return request<PageResponse<ModerationActionResponse>>(
        `/api/v1/admin/reports/${encodeURIComponent(reportId)}/history${qs}`,
        {
          method: 'GET',
          ...context,
        },
      );
    },

    listAuditLogs(
      query?: ListAuditLogsQuery,
      context?: ApiCallContext,
    ): Promise<PageResponse<AdminAuditLogResponse>> {
      const qs = buildQueryString(query);
      return request<PageResponse<AdminAuditLogResponse>>(`/api/v1/admin/audit-logs${qs}`, {
        method: 'GET',
        ...context,
      });
    },
  };
}

export const adminApi = createAdminApi();
