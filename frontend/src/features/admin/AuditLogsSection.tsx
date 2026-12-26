import { useCallback, useEffect, useMemo, useState, type FormEvent } from 'react';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { summarizeAuditPage } from '@/features/admin/adminUiModel';
import {
  describeAdminApiError,
  formatAdminJsonBlock,
  validateAuditLogsFilterDraft,
  type AuditLogsFilterDraft,
} from '@/features/admin/adminValidation';
import { formatIsoDateTime } from '@/features/expenses/expenseValidation';
import { adminApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { AdminAuditLogResponse, PageResponse } from '@/types/admin';

type AuditLoadState =
  | { status: 'loading' }
  | { status: 'ready'; pageData: PageResponse<AdminAuditLogResponse> }
  | {
      status: 'error';
      title: string;
      message: string;
      isBoundaryUnavailable: boolean;
      isAccessDenied: boolean;
    };

function createInitialAuditFilters(): AuditLogsFilterDraft {
  return {
    actorId: '',
    eventType: '',
    entityType: '',
    entityId: '',
    createdFrom: '',
    createdTo: '',
  };
}

export function AuditLogsSection() {
  const [page, setPage] = useState(0);
  const [showFilters, setShowFilters] = useState(false);
  const [draftFilters, setDraftFilters] = useState<AuditLogsFilterDraft>(createInitialAuditFilters);
  const [appliedFilters, setAppliedFilters] = useState<AuditLogsFilterDraft>(
    createInitialAuditFilters,
  );
  const [filterErrors, setFilterErrors] = useState<Record<string, string>>({});
  const [loadState, setLoadState] = useState<AuditLoadState>({ status: 'loading' });

  const fetchAuditLogs = useCallback(
    async (filters: AuditLogsFilterDraft, targetPage: number, signal?: AbortSignal) => {
      const validation = validateAuditLogsFilterDraft(filters, targetPage, 20);
      if (!validation.value) {
        setFilterErrors(validation.errors);
        return;
      }

      setLoadState({ status: 'loading' });
      try {
        const pageData = await adminApi.listAuditLogs(validation.value, { signal });
        if (signal?.aborted) {
          return;
        }
        setLoadState({ status: 'ready', pageData });
      } catch (error) {
        if (error instanceof ApiClientError && error.kind === 'aborted') {
          return;
        }
        const described = describeAdminApiError(error, 'audit');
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
    const controller = new AbortController();
    void fetchAuditLogs(appliedFilters, page, controller.signal);
    return () => controller.abort();
  }, [appliedFilters, page, fetchAuditLogs]);

  const handleApplyFilters = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const validation = validateAuditLogsFilterDraft(draftFilters, 0, 20);
    if (!validation.value) {
      setFilterErrors(validation.errors);
      return;
    }
    setFilterErrors({});
    setPage(0);
    setAppliedFilters({ ...draftFilters });
  };

  const handleResetFilters = () => {
    const initial = createInitialAuditFilters();
    setDraftFilters(initial);
    setFilterErrors({});
    setPage(0);
    setAppliedFilters(initial);
  };

  const overview = useMemo(
    () => (loadState.status === 'ready' ? summarizeAuditPage(loadState.pageData) : null),
    [loadState],
  );

  return (
    <div className="dashboard-stack">
      <div className="wa-audit-toolbar">
        <span className="detail-note">
          Immutable administrative audit trail enforced strictly for <strong>ADMIN</strong> role.
        </span>
        <div className="page-actions-row">
          <button
            type="button"
            className="btn btn-compact"
            aria-expanded={showFilters}
            onClick={() => setShowFilters((prev) => !prev)}
          >
            {showFilters ? 'Hide Audit Filters' : 'Audit Filters'}
          </button>
          <button
            type="button"
            className="btn btn-compact"
            onClick={() => void fetchAuditLogs(appliedFilters, page)}
          >
            Refresh
          </button>
        </div>
      </div>

      {showFilters ? (
        <Card title="Audit Log Filters (ADMIN Only)">
          <form className="stacked-form" onSubmit={handleApplyFilters} noValidate>
            <div className="admin-filter-grid">
              <div className="field-group">
                <label htmlFor="audit-actor-id">Actor ID</label>
                <input
                  id="audit-actor-id"
                  type="text"
                  value={draftFilters.actorId}
                  placeholder="Filter by actor user ID"
                  onChange={(event) =>
                    setDraftFilters((prev) => ({ ...prev, actorId: event.target.value }))
                  }
                />
              </div>

              <div className="field-group">
                <label htmlFor="audit-event-type">Event Type</label>
                <input
                  id="audit-event-type"
                  type="text"
                  value={draftFilters.eventType}
                  placeholder="e.g. MODERATION_DECISION_RECORDED"
                  onChange={(event) =>
                    setDraftFilters((prev) => ({ ...prev, eventType: event.target.value }))
                  }
                />
              </div>

              <div className="field-group">
                <label htmlFor="audit-entity-type">Entity Type</label>
                <input
                  id="audit-entity-type"
                  type="text"
                  value={draftFilters.entityType}
                  placeholder="e.g. REPORT"
                  onChange={(event) =>
                    setDraftFilters((prev) => ({ ...prev, entityType: event.target.value }))
                  }
                />
              </div>

              <div className="field-group">
                <label htmlFor="audit-entity-id">Entity UUID</label>
                <input
                  id="audit-entity-id"
                  type="text"
                  value={draftFilters.entityId}
                  placeholder="Optional entity UUID"
                  aria-invalid={filterErrors.entityId ? 'true' : undefined}
                  aria-describedby={filterErrors.entityId ? 'audit-entity-id-error' : undefined}
                  onChange={(event) => {
                    setDraftFilters((prev) => ({ ...prev, entityId: event.target.value }));
                    if (filterErrors.entityId) {
                      setFilterErrors((prev) => {
                        const next = { ...prev };
                        delete next.entityId;
                        return next;
                      });
                    }
                  }}
                />
                {filterErrors.entityId ? (
                  <span id="audit-entity-id-error" className="field-error" role="alert">
                    {filterErrors.entityId}
                  </span>
                ) : null}
              </div>

              <div className="field-group">
                <label htmlFor="audit-created-from">Created From</label>
                <input
                  id="audit-created-from"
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
                <label htmlFor="audit-created-to">Created To</label>
                <input
                  id="audit-created-to"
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
                Apply Audit Filters
              </button>
              <button type="button" className="btn btn-compact" onClick={handleResetFilters}>
                Reset
              </button>
            </div>
          </form>
        </Card>
      ) : null}

      {loadState.status === 'ready' && overview ? (
        <section className="wa-summary-strip" aria-label="Audit trail overview">
          <div className="wa-summary-chips">
            <span className="wa-summary-chip wa-summary-chip-accent">
              Total Entries: <strong>{overview.totalMatching}</strong>
            </span>
            <span className="wa-summary-chip">
              Actors (page): <strong>{overview.uniqueActorsOnPage}</strong>
            </span>
            <span className="wa-summary-chip">
              Event Types (page): <strong>{overview.uniqueEventsOnPage}</strong>
            </span>
          </div>
        </section>
      ) : null}

      {loadState.status === 'loading' ? (
        <div className="wa-skeleton-stack" aria-busy="true" aria-label="Loading audit logs">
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
              <strong>
                {loadState.isAccessDenied
                  ? 'Audit logs restricted strictly to ADMIN role'
                  : 'Unable to load audit logs'}
              </strong>
              <Badge tone={loadState.isAccessDenied ? 'danger' : 'warning'}>
                {loadState.isAccessDenied ? 'HTTP 403 ADMIN Only' : 'Unavailable'}
              </Badge>
            </div>
            <p className="notice-text">{loadState.message}</p>
            <div className="action-row">
              <button
                type="button"
                className="btn btn-compact btn-primary"
                onClick={() => void fetchAuditLogs(appliedFilters, page)}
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
                Audit Trail ({loadState.pageData.totalElements})
              </h2>
              <p className="detail-note">
                Reverse-chronological read-only event records with before/after snapshots.
              </p>
            </div>
            <Badge tone="info">
              Page {loadState.pageData.page + 1} of {Math.max(1, loadState.pageData.totalPages)}
            </Badge>
          </div>

          {loadState.pageData.content.length === 0 ? (
            <div className="empty-state" role="status">
              <Badge tone="info">Empty</Badge>
              <h3 className="empty-state-title">No audit log entries matched</h3>
              <p className="empty-state-text">Try widening or clearing the audit filters.</p>
            </div>
          ) : (
            <>
              <ol className="wa-ledger-list" aria-label="Administrative audit trail">
                {loadState.pageData.content.map((entry) => {
                  const beforeText = formatAdminJsonBlock(entry.beforeState);
                  const afterText = formatAdminJsonBlock(entry.afterState);

                  return (
                    <li key={entry.id} className="wa-audit-card">
                      <div className="wa-ledger-title-line">
                        <Avatar label={entry.actorId} size="sm" kind="user" />
                        <strong className="cell-primary">{entry.eventType}</strong>
                        <Badge tone="info">{entry.entityType}</Badge>
                        <Badge tone="danger">{entry.actorRoles || 'ADMIN'}</Badge>
                      </div>

                      <p className="wa-ledger-subline">
                        Actor: <strong>{entry.actorId}</strong> ·{' '}
                        {formatIsoDateTime(entry.createdAt)}
                        {entry.entityId ? ` · Target ${entry.entityId}` : ''}
                      </p>

                      {beforeText || afterText ? (
                        <div className="wa-audit-diff-grid">
                          <div className="wa-audit-diff-box">
                            <span className="wa-audit-diff-label">Before</span>
                            {beforeText ? (
                              <pre className="admin-json-pre">{beforeText}</pre>
                            ) : (
                              <span className="field-help">None</span>
                            )}
                          </div>
                          <div className="wa-audit-diff-box">
                            <span className="wa-audit-diff-label">After</span>
                            {afterText ? (
                              <pre className="admin-json-pre">{afterText}</pre>
                            ) : (
                              <span className="field-help">None</span>
                            )}
                          </div>
                        </div>
                      ) : null}
                    </li>
                  );
                })}
              </ol>

              {loadState.pageData.totalPages > 1 ? (
                <div className="pagination-bar">
                  <button
                    type="button"
                    className="btn btn-compact"
                    disabled={loadState.pageData.first}
                    onClick={() => setPage((prev) => Math.max(0, prev - 1))}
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
                    onClick={() => setPage((prev) => prev + 1)}
                  >
                    Next Page
                  </button>
                </div>
              ) : null}
            </>
          )}
        </Card>
      ) : null}
    </div>
  );
}
