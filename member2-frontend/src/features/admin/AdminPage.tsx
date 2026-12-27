import { useCallback, useEffect, useMemo, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { summarizeModerationPage } from '@/features/admin/adminUiModel';
import {
  describeAdminApiError,
  getPriorityBadgeTone,
  getReportStatusBadgeTone,
  REPORT_CATEGORIES,
  REPORT_PRIORITIES,
  REPORT_SORT_FIELDS,
  REPORT_STATUSES,
  SORT_DIRECTIONS,
  TARGET_TYPES,
  validateReportsFilterDraft,
  type ReportsFilterDraft,
} from '@/features/admin/adminValidation';
import { AuditLogsSection } from '@/features/admin/AuditLogsSection';
import { SubmitReportPanel } from '@/features/admin/SubmitReportPanel';
import { useAuth } from '@/features/auth/AuthContext';
import { formatIsoDateTime } from '@/features/expenses/expenseValidation';
import { adminApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { PageResponse, ReportSummaryResponse } from '@/types/admin';

type AdminTab = 'all-reports' | 'pending-queue' | 'audit-logs';

type ReportsLoadState =
  | { status: 'loading' }
  | { status: 'ready'; pageData: PageResponse<ReportSummaryResponse> }
  | {
      status: 'error';
      title: string;
      message: string;
      isBoundaryUnavailable: boolean;
      isAccessDenied: boolean;
    };

function createInitialReportFilters(): ReportsFilterDraft {
  return {
    status: '',
    category: '',
    priority: '',
    targetType: '',
    targetId: '',
    assignedAdminId: '',
    createdFrom: '',
    createdTo: '',
    sortBy: 'createdAt',
    direction: 'DESC',
  };
}

export function AdminPage() {
  const { hasAnyRole, hasRole } = useAuth();
  const canModerate = hasAnyRole(['ADMIN', 'MODERATOR']);
  const canViewAuditLogs = hasRole('ADMIN');

  const [activeTab, setActiveTab] = useState<AdminTab>('all-reports');
  const [showSubmitForm, setShowSubmitForm] = useState(false);
  const [showFilters, setShowFilters] = useState(false);

  const [reportsPage, setReportsPage] = useState(0);
  const [draftFilters, setDraftFilters] = useState<ReportsFilterDraft>(createInitialReportFilters);
  const [appliedFilters, setAppliedFilters] = useState<ReportsFilterDraft>(
    createInitialReportFilters,
  );
  const [filterErrors, setFilterErrors] = useState<Record<string, string>>({});
  const [loadState, setLoadState] = useState<ReportsLoadState>({ status: 'loading' });

  const resolvedTab: AdminTab =
    activeTab === 'audit-logs' && !canViewAuditLogs ? 'all-reports' : activeTab;

  const loadReportsView = useCallback(
    async (
      tab: Exclude<AdminTab, 'audit-logs'>,
      filters: ReportsFilterDraft,
      targetPage: number,
      signal?: AbortSignal,
    ) => {
      let queryForAll: ReturnType<typeof validateReportsFilterDraft>['value'];
      if (tab === 'all-reports') {
        const validation = validateReportsFilterDraft(filters, targetPage, 20);
        if (!validation.value) {
          setFilterErrors(validation.errors);
          return;
        }
        queryForAll = validation.value;
      }

      setLoadState({ status: 'loading' });
      try {
        const pageData: PageResponse<ReportSummaryResponse> =
          tab === 'pending-queue'
            ? await adminApi.listPendingReports({ page: targetPage, size: 20 }, { signal })
            : await adminApi.listReports(queryForAll, { signal });

        if (signal?.aborted) {
          return;
        }
        setLoadState({ status: 'ready', pageData });
      } catch (error) {
        if (error instanceof ApiClientError && error.kind === 'aborted') {
          return;
        }
        const described = describeAdminApiError(error, 'moderation');
        setLoadState({
          status: 'error',
          title: described.title,
          message: described.message,
          isBoundaryUnavailable: described.isBoundaryUnavailable,
          isAccessDenied: described.isAccessDenied,
        });
      }
    },
    [],
  );

  useEffect(() => {
    if (!canModerate || resolvedTab === 'audit-logs') {
      return;
    }
    const controller = new AbortController();
    void loadReportsView(resolvedTab, appliedFilters, reportsPage, controller.signal);
    return () => controller.abort();
  }, [canModerate, resolvedTab, appliedFilters, reportsPage, loadReportsView]);

  const handleSelectTab = (nextTab: AdminTab) => {
    setActiveTab(nextTab);
    setReportsPage(0);
  };

  const handleApplyFilters = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const validation = validateReportsFilterDraft(draftFilters, 0, 20);
    if (!validation.value) {
      setFilterErrors(validation.errors);
      return;
    }
    setFilterErrors({});
    setReportsPage(0);
    setAppliedFilters({ ...draftFilters });
  };

  const handleResetFilters = () => {
    const initial = createInitialReportFilters();
    setDraftFilters(initial);
    setFilterErrors({});
    setReportsPage(0);
    setAppliedFilters(initial);
  };

  const overview = useMemo(
    () => (loadState.status === 'ready' ? summarizeModerationPage(loadState.pageData) : null),
    [loadState],
  );

  return (
    <div className="dashboard-stack">
      <section className="wa-section-banner">
        <div className="wa-section-banner-copy">
          <div className="wa-section-kicker-row">
            <h1 className="wa-section-title">Moderation &amp; Trust</h1>
            <Badge tone={canViewAuditLogs ? 'danger' : canModerate ? 'info' : 'warning'}>
              {canViewAuditLogs ? 'ADMIN' : canModerate ? 'MODERATOR' : 'USER'}
            </Badge>
          </div>
          <p className="wa-section-subtitle">
            {canModerate
              ? 'Review reported content, triage priority cases, record decisions, and audit system actions.'
              : 'Moderation queues and audit logs are restricted to moderators and administrators.'}
          </p>
        </div>

        <div className="page-actions-row">
          {canModerate && resolvedTab !== 'audit-logs' ? (
            <button
              type="button"
              className="btn btn-compact"
              onClick={() =>
                void loadReportsView(
                  resolvedTab === 'pending-queue' ? 'pending-queue' : 'all-reports',
                  appliedFilters,
                  reportsPage,
                )
              }
            >
              Refresh
            </button>
          ) : null}
          {canModerate ? (
            <button
              type="button"
              className="btn btn-compact btn-primary"
              aria-expanded={showSubmitForm}
              onClick={() => setShowSubmitForm((prev) => !prev)}
            >
              {showSubmitForm ? 'Hide Report Form' : '+ Submit Report'}
            </button>
          ) : null}
        </div>
      </section>

      {!canModerate ? (
        <>
          <Card title="Moderation Access Restricted">
            <div className="detail-header-bar">
              <span>Role-based moderation controls hidden for standard USER sessions</span>
              <Badge tone="warning">MODERATOR / ADMIN Required</Badge>
            </div>
            <p className="detail-note">
              Your current session does not hold <code>MODERATOR</code> or <code>ADMIN</code>{' '}
              roles. Moderation queues, decisions, and audit logs remain enforced server-side by
              Admin Service (HTTP 403). Use the dedicated form below to submit a policy report.
            </p>
          </Card>
          <SubmitReportPanel />
        </>
      ) : (
        <>
          {showSubmitForm ? (
            <SubmitReportPanel
              onSubmitted={() => {
                if (resolvedTab !== 'audit-logs') {
                  void loadReportsView(resolvedTab, appliedFilters, 0);
                }
              }}
              onCancel={() => setShowSubmitForm(false)}
            />
          ) : null}

          <div className="wa-mod-tabbar" role="tablist" aria-label="Moderation and admin views">
            <button
              type="button"
              role="tab"
              aria-selected={resolvedTab === 'all-reports'}
              className={`wa-filter-chip ${resolvedTab === 'all-reports' ? 'wa-filter-chip-active' : ''}`}
              onClick={() => handleSelectTab('all-reports')}
            >
              All Reports
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={resolvedTab === 'pending-queue'}
              className={`wa-filter-chip ${resolvedTab === 'pending-queue' ? 'wa-filter-chip-active' : ''}`}
              onClick={() => handleSelectTab('pending-queue')}
            >
              Pending Queue
            </button>
            {canViewAuditLogs ? (
              <button
                type="button"
                role="tab"
                aria-selected={resolvedTab === 'audit-logs'}
                className={`wa-filter-chip ${resolvedTab === 'audit-logs' ? 'wa-filter-chip-active' : ''}`}
                onClick={() => handleSelectTab('audit-logs')}
              >
                Audit Logs (ADMIN)
              </button>
            ) : null}

            {resolvedTab === 'all-reports' ? (
              <button
                type="button"
                className="btn btn-compact wa-mod-filter-toggle"
                aria-expanded={showFilters}
                onClick={() => setShowFilters((prev) => !prev)}
              >
                {showFilters ? 'Hide Filters' : 'Filters'}
              </button>
            ) : null}
          </div>

          {resolvedTab === 'audit-logs' && canViewAuditLogs ? (
            <AuditLogsSection />
          ) : (
            <>
              {resolvedTab === 'all-reports' && showFilters ? (
                <Card title="Report Queue Filters">
                  <form className="stacked-form" onSubmit={handleApplyFilters} noValidate>
                    <div className="admin-filter-grid">
                      <div className="field-group">
                        <label htmlFor="filter-status">Status</label>
                        <select
                          id="filter-status"
                          value={draftFilters.status}
                          onChange={(event) =>
                            setDraftFilters((prev) => ({
                              ...prev,
                              status: event.target.value as ReportsFilterDraft['status'],
                            }))
                          }
                        >
                          <option value="">All statuses</option>
                          {REPORT_STATUSES.map((status) => (
                            <option key={status} value={status}>
                              {status}
                            </option>
                          ))}
                        </select>
                      </div>

                      <div className="field-group">
                        <label htmlFor="filter-category">Category</label>
                        <select
                          id="filter-category"
                          value={draftFilters.category}
                          onChange={(event) =>
                            setDraftFilters((prev) => ({
                              ...prev,
                              category: event.target.value as ReportsFilterDraft['category'],
                            }))
                          }
                        >
                          <option value="">All categories</option>
                          {REPORT_CATEGORIES.map((category) => (
                            <option key={category} value={category}>
                              {category}
                            </option>
                          ))}
                        </select>
                      </div>

                      <div className="field-group">
                        <label htmlFor="filter-priority">Priority</label>
                        <select
                          id="filter-priority"
                          value={draftFilters.priority}
                          onChange={(event) =>
                            setDraftFilters((prev) => ({
                              ...prev,
                              priority: event.target.value as ReportsFilterDraft['priority'],
                            }))
                          }
                        >
                          <option value="">All priorities</option>
                          {REPORT_PRIORITIES.map((priority) => (
                            <option key={priority} value={priority}>
                              {priority}
                            </option>
                          ))}
                        </select>
                      </div>

                      <div className="field-group">
                        <label htmlFor="filter-target-type">Target Type</label>
                        <select
                          id="filter-target-type"
                          value={draftFilters.targetType}
                          onChange={(event) =>
                            setDraftFilters((prev) => ({
                              ...prev,
                              targetType: event.target.value as ReportsFilterDraft['targetType'],
                            }))
                          }
                        >
                          <option value="">All targets</option>
                          {TARGET_TYPES.map((targetType) => (
                            <option key={targetType} value={targetType}>
                              {targetType}
                            </option>
                          ))}
                        </select>
                      </div>

                      <div className="field-group">
                        <label htmlFor="filter-target-id">Target ID</label>
                        <input
                          id="filter-target-id"
                          type="text"
                          value={draftFilters.targetId}
                          placeholder="Exact target ID"
                          onChange={(event) =>
                            setDraftFilters((prev) => ({ ...prev, targetId: event.target.value }))
                          }
                        />
                      </div>

                      <div className="field-group">
                        <label htmlFor="filter-assigned-admin">Assigned Moderator</label>
                        <input
                          id="filter-assigned-admin"
                          type="text"
                          value={draftFilters.assignedAdminId}
                          placeholder="Assignee user ID"
                          onChange={(event) =>
                            setDraftFilters((prev) => ({
                              ...prev,
                              assignedAdminId: event.target.value,
                            }))
                          }
                        />
                      </div>

                      <div className="field-group">
                        <label htmlFor="filter-sort-by">Sort Field</label>
                        <select
                          id="filter-sort-by"
                          value={draftFilters.sortBy}
                          onChange={(event) =>
                            setDraftFilters((prev) => ({
                              ...prev,
                              sortBy: event.target.value as ReportsFilterDraft['sortBy'],
                            }))
                          }
                        >
                          {REPORT_SORT_FIELDS.map((field) => (
                            <option key={field} value={field}>
                              {field}
                            </option>
                          ))}
                        </select>
                      </div>

                      <div className="field-group">
                        <label htmlFor="filter-sort-dir">Direction</label>
                        <select
                          id="filter-sort-dir"
                          value={draftFilters.direction}
                          onChange={(event) =>
                            setDraftFilters((prev) => ({
                              ...prev,
                              direction: event.target.value as ReportsFilterDraft['direction'],
                            }))
                          }
                        >
                          {SORT_DIRECTIONS.map((dir) => (
                            <option key={dir} value={dir}>
                              {dir}
                            </option>
                          ))}
                        </select>
                      </div>

                      <div className="field-group">
                        <label htmlFor="filter-created-from">Created From</label>
                        <input
                          id="filter-created-from"
                          type="datetime-local"
                          value={draftFilters.createdFrom}
                          aria-invalid={filterErrors.createdFrom ? 'true' : undefined}
                          onChange={(event) =>
                            setDraftFilters((prev) => ({ ...prev, createdFrom: event.target.value }))
                          }
                        />
                        {filterErrors.createdFrom ? (
                          <span className="field-error" role="alert">
                            {filterErrors.createdFrom}
                          </span>
                        ) : null}
                      </div>

                      <div className="field-group">
                        <label htmlFor="filter-created-to">Created To</label>
                        <input
                          id="filter-created-to"
                          type="datetime-local"
                          value={draftFilters.createdTo}
                          aria-invalid={filterErrors.createdTo ? 'true' : undefined}
                          onChange={(event) =>
                            setDraftFilters((prev) => ({ ...prev, createdTo: event.target.value }))
                          }
                        />
                        {filterErrors.createdTo ? (
                          <span className="field-error" role="alert">
                            {filterErrors.createdTo}
                          </span>
                        ) : null}
                      </div>
                    </div>

                    <div className="form-actions">
                      <button type="submit" className="btn btn-compact btn-primary">
                        Apply Filters
                      </button>
                      <button type="button" className="btn btn-compact" onClick={handleResetFilters}>
                        Reset Filters
                      </button>
                    </div>
                  </form>
                </Card>
              ) : null}

              {loadState.status === 'ready' && overview ? (
                <section className="wa-summary-strip" aria-label="Loaded queue summary">
                  <div className="wa-summary-chips">
                    <span className="wa-summary-chip wa-summary-chip-accent">
                      Total Matching: <strong>{overview.totalMatching}</strong>
                    </span>
                    <span className="wa-summary-chip">
                      Pending (page): <strong>{overview.pendingOnPage}</strong>
                    </span>
                    <span className="wa-summary-chip">
                      Under Review (page): <strong>{overview.underReviewOnPage}</strong>
                    </span>
                    <span className="wa-summary-chip">
                      Reviewed (page): <strong>{overview.resolvedOnPage}</strong>
                    </span>
                  </div>
                </section>
              ) : null}

              {loadState.status === 'loading' ? (
                <div className="wa-skeleton-stack" aria-busy="true" aria-label="Loading reports queue">
                  {[1, 2, 3].map((slot) => (
                    <div key={slot} className="wa-skeleton-card">
                      <div className="wa-skeleton-line wa-skeleton-line-short" />
                      <div className="wa-skeleton-line wa-skeleton-line-long" />
                    </div>
                  ))}
                </div>
              ) : null}

              {loadState.status === 'error' ? (
                <Card title={loadState.title}>
                  <div
                    className={loadState.isAccessDenied ? 'alert alert-danger' : 'notice'}
                    role="alert"
                  >
                    <div className="detail-header-bar">
                      <strong>{loadState.title}</strong>
                      <Badge tone={loadState.isAccessDenied ? 'danger' : 'warning'}>
                        {loadState.isAccessDenied ? 'HTTP 403 Denied' : 'Boundary / Error'}
                      </Badge>
                    </div>
                    <p className="notice-text">{loadState.message}</p>
                    <div className="action-row">
                      <button
                        type="button"
                        className="btn btn-compact btn-primary"
                        onClick={() =>
                          void loadReportsView(
                            resolvedTab === 'pending-queue' ? 'pending-queue' : 'all-reports',
                            appliedFilters,
                            reportsPage,
                          )
                        }
                      >
                        Retry
                      </button>
                    </div>
                  </div>
                </Card>
              ) : null}

              {loadState.status === 'ready' ? (
                <Card>
                  <div className="wa-card-header-bar">
                    <div>
                      <h2 className="card-title">
                        {resolvedTab === 'pending-queue'
                          ? `Pending Triage Queue (${loadState.pageData.totalElements})`
                          : `Moderation Queue (${loadState.pageData.totalElements})`}
                      </h2>
                      <p className="detail-note">
                        {resolvedTab === 'pending-queue'
                          ? 'Ordered deterministically by semantic priority (URGENT → LOW) and oldest submission first.'
                          : 'Click any report case to claim review, inspect evidence, and record decisions.'}
                      </p>
                    </div>
                    <Badge tone="info">
                      Page {loadState.pageData.page + 1} of{' '}
                      {Math.max(1, loadState.pageData.totalPages)}
                    </Badge>
                  </div>

                  {loadState.pageData.content.length === 0 ? (
                    <div className="empty-state" role="status">
                      <Badge tone="info">Empty</Badge>
                      <h3 className="empty-state-title">No moderation reports found</h3>
                      <p className="empty-state-text">
                        {resolvedTab === 'pending-queue'
                          ? 'The pending moderation queue is currently clear.'
                          : 'No reports matched the selected filters.'}
                      </p>
                    </div>
                  ) : (
                    <>
                      <ul className="wa-ledger-list" aria-label="Moderation queue reports">
                        {loadState.pageData.content.map((report) => {
                          const isTerminal =
                            report.status === 'APPROVED' || report.status === 'DISMISSED';

                          return (
                            <li
                              key={report.id}
                              className={`wa-ledger-row wa-mod-row wa-mod-priority-${report.priority.toLowerCase()} ${isTerminal ? 'wa-ledger-row-muted' : ''}`}
                            >
                              <div className="wa-ledger-main">
                                <Avatar label={report.reporterUserId} size="sm" kind="user" />
                                <div className="wa-ledger-copy">
                                  <div className="wa-ledger-title-line">
                                    <Link
                                      to={`/admin/reports/${encodeURIComponent(report.id)}`}
                                      className="wa-ledger-title-link"
                                    >
                                      {report.category} · {report.targetType}
                                    </Link>
                                    <Badge tone={getPriorityBadgeTone(report.priority)}>
                                      {report.priority}
                                    </Badge>
                                    <Badge tone={getReportStatusBadgeTone(report.status)}>
                                      {report.status}
                                    </Badge>
                                  </div>
                                  <p className="wa-ledger-subline">
                                    Target <code>{report.targetId}</code> · Reported by{' '}
                                    <strong>{report.reporterUserId}</strong> ·{' '}
                                    {report.assignedAdminId
                                      ? `Assigned: ${report.assignedAdminId}`
                                      : 'Unassigned'}{' '}
                                    · {formatIsoDateTime(report.createdAt)} · v{report.version}
                                  </p>
                                </div>
                              </div>

                              <div className="wa-ledger-aside">
                                <Link
                                  to={`/admin/reports/${encodeURIComponent(report.id)}`}
                                  className="btn btn-compact btn-primary"
                                >
                                  Review Case
                                </Link>
                              </div>
                            </li>
                          );
                        })}
                      </ul>

                      {loadState.pageData.totalPages > 1 ? (
                        <div className="pagination-bar">
                          <button
                            type="button"
                            className="btn btn-compact"
                            disabled={loadState.pageData.first}
                            onClick={() => setReportsPage((prev) => Math.max(0, prev - 1))}
                          >
                            Previous Page
                          </button>
                          <span className="cell-mono">
                            Page {loadState.pageData.page + 1} / {loadState.pageData.totalPages}
                          </span>
                          <button
                            type="button"
                            className="btn btn-compact"
                            disabled={loadState.pageData.last}
                            onClick={() => setReportsPage((prev) => prev + 1)}
                          >
                            Next Page
                          </button>
                        </div>
                      ) : null}
                    </>
                  )}
                </Card>
              ) : null}
            </>
          )}
        </>
      )}
    </div>
  );
}
