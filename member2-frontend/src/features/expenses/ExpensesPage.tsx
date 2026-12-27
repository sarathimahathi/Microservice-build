import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { useToast } from '@/components/ui/ToastContext';
import { useAuth } from '@/features/auth/AuthContext';
import { CreateExpenseDialog } from '@/features/expenses/CreateExpenseDialog';
import {
  filterAndSortExpenses,
  formatCurrencyAmount,
  summarizeExpenseList,
  type ExpenseStatusFilter,
} from '@/features/expenses/expenseUiModel';
import {
  describeApiError,
  formatIsoDateTime,
} from '@/features/expenses/expenseValidation';
import {
  buildGroupRouteWithQuery,
  formatGroupDisplayName,
} from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import { expenseApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { ExpenseResponse } from '@/types/expense';

type LoadState =
  | { status: 'no-group' }
  | { status: 'loading' }
  | { status: 'ready'; items: ExpenseResponse[] }
  | { status: 'error'; title: string; message: string; isBoundaryUnavailable: boolean };

const STATUS_FILTER_OPTIONS: ReadonlyArray<{ value: ExpenseStatusFilter; label: string }> = [
  { value: 'ALL', label: 'All' },
  { value: 'ACTIVE', label: 'Active' },
  { value: 'CANCELLED', label: 'Cancelled' },
];

export function ExpensesPage() {
  const { session } = useAuth();
  const { activeGroupId, activeGroupDetails, syncGroupFromUrl, setMobilePane, setDevToolsOpen } =
    useGroupWorkspace();
  const { pushToast } = useToast();
  const [searchParams] = useSearchParams();
  const urlGroupId = (searchParams.get('groupId') ?? '').trim();
  const effectiveGroupId = urlGroupId || activeGroupId;

  const [loadState, setLoadState] = useState<LoadState>(
    effectiveGroupId ? { status: 'loading' } : { status: 'no-group' },
  );
  const [isCreateDialogOpen, setIsCreateDialogOpen] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<ExpenseStatusFilter>('ALL');
  const [createdBanner, setCreatedBanner] = useState<ExpenseResponse | null>(null);

  useEffect(() => {
    if (urlGroupId) {
      syncGroupFromUrl(urlGroupId);
    }
  }, [urlGroupId, syncGroupFromUrl]);

  const loadExpenses = useCallback(async (groupId: string, signal?: AbortSignal) => {
    if (!groupId) {
      setLoadState({ status: 'no-group' });
      return;
    }

    setLoadState({ status: 'loading' });
    try {
      const items = await expenseApi.listGroupExpenses(groupId, { signal });
      if (signal?.aborted) {
        return;
      }
      setLoadState({ status: 'ready', items });
    } catch (error) {
      if (error instanceof ApiClientError && error.kind === 'aborted') {
        return;
      }
      const described = describeApiError(error);
      setLoadState({
        status: 'error',
        title: described.title,
        message: described.message,
        isBoundaryUnavailable: described.isBoundaryUnavailable,
      });
    }
  }, []);

  useEffect(() => {
    if (!effectiveGroupId) {
      setLoadState({ status: 'no-group' });
      return;
    }
    const controller = new AbortController();
    void loadExpenses(effectiveGroupId, controller.signal);
    return () => controller.abort();
  }, [effectiveGroupId, loadExpenses]);

  const summary = useMemo(
    () => (loadState.status === 'ready' ? summarizeExpenseList(loadState.items) : null),
    [loadState],
  );

  const filteredItems = useMemo(
    () =>
      loadState.status === 'ready'
        ? filterAndSortExpenses(loadState.items, { query: searchQuery, status: statusFilter })
        : [],
    [loadState, searchQuery, statusFilter],
  );

  const hasActiveFilters = searchQuery.trim() !== '' || statusFilter !== 'ALL';
  const groupTitle = effectiveGroupId
    ? (activeGroupDetails?.name ?? formatGroupDisplayName(effectiveGroupId))
    : 'Expenses';

  return (
    <div className="dashboard-stack">
      <section className="wa-section-banner">
        <div className="wa-section-banner-copy">
          <h1 className="wa-section-title">Group Expenses</h1>
          <p className="wa-section-subtitle">
            {effectiveGroupId
              ? `${groupTitle} · Track shared bills and split shares`
              : 'Select a group to inspect and record shared expenses.'}
          </p>
        </div>

        <div className="page-actions-row">
          <Link
            to={buildGroupRouteWithQuery('/dashboard', effectiveGroupId)}
            className="btn btn-compact"
          >
            &larr; Timeline
          </Link>
          <Link
            to={buildGroupRouteWithQuery('/settlements', effectiveGroupId)}
            className="btn btn-compact"
          >
            Balances
          </Link>
          <button
            type="button"
            className="btn btn-compact btn-primary"
            disabled={!effectiveGroupId}
            onClick={() => setIsCreateDialogOpen(true)}
          >
            + Add Expense
          </button>
        </div>
      </section>

      {createdBanner ? (
        <div className="alert alert-success wa-banner-with-action" role="status">
          <span>
            Expense <strong>{createdBanner.description}</strong> (
            {formatCurrencyAmount(createdBanner.amountMinor, createdBanner.currency)}) recorded.
          </span>
          <div className="page-actions-row">
            <Link
              to={`/expenses/${encodeURIComponent(createdBanner.id)}?groupId=${encodeURIComponent(createdBanner.groupId)}`}
              className="btn btn-compact"
            >
              Inspect Details
            </Link>
            <button
              type="button"
              className="btn btn-compact"
              onClick={() => setCreatedBanner(null)}
            >
              Dismiss
            </button>
          </div>
        </div>
      ) : null}

      {loadState.status === 'ready' && summary ? (
        <section className="wa-summary-strip" aria-label="Group expense totals">
          <div className="wa-summary-chips">
            <span className="wa-summary-chip">
              <strong>{summary.activeCount}</strong> Active
            </span>
            <span className="wa-summary-chip">
              <strong>{summary.cancelledCount}</strong> Cancelled
            </span>
            {summary.activeTotalsByCurrency.map((item) => (
              <span key={item.currency} className="wa-summary-chip wa-summary-chip-accent">
                Active total ({item.currency}):{' '}
                <strong>{formatCurrencyAmount(item.totalMinor, item.currency)}</strong>
              </span>
            ))}
          </div>
        </section>
      ) : null}

      <Card>
        <div className="wa-card-header-bar">
          <div>
            <h2 className="card-title">Expense Activity History</h2>
            <p className="detail-note">
              Compact group expense stream ordered newest first. Open any entry to view adjustments
              or lifecycle actions.
            </p>
          </div>
        </div>

        {loadState.status === 'ready' && loadState.items.length > 0 ? (
          <search className="wa-filter-toolbar">
            <form
              className="wa-filter-form"
              onSubmit={(event) => event.preventDefault()}
            >
              <label htmlFor="expense-search-input" className="sr-only">
                Search expenses by description, payer, currency, or ID
              </label>
              <input
                id="expense-search-input"
                type="search"
                className="wa-search-input"
                value={searchQuery}
                placeholder="Search description, payer, currency, or ID..."
                onChange={(event) => setSearchQuery(event.target.value)}
              />
            </form>

            <div className="wa-filter-chips" role="group" aria-label="Filter expenses by status">
              {STATUS_FILTER_OPTIONS.map((option) => (
                <button
                  key={option.value}
                  type="button"
                  aria-pressed={statusFilter === option.value}
                  className={`wa-filter-chip ${statusFilter === option.value ? 'wa-filter-chip-active' : ''}`}
                  onClick={() => setStatusFilter(option.value)}
                >
                  {option.label}
                </button>
              ))}
              {hasActiveFilters ? (
                <button
                  type="button"
                  className="btn btn-compact"
                  onClick={() => {
                    setSearchQuery('');
                    setStatusFilter('ALL');
                  }}
                >
                  Clear
                </button>
              ) : null}
            </div>
          </search>
        ) : null}

        {loadState.status === 'no-group' ? (
          <div className="empty-state" role="status">
            <h3 className="empty-state-title">No group selected</h3>
            <p className="empty-state-text">
              Choose a group from your conversation list to inspect or add shared expenses.
            </p>
            <div className="action-row">
              <button
                type="button"
                className="btn btn-primary wa-mobile-only-inline"
                onClick={() => setMobilePane('list')}
              >
                Browse Groups
              </button>
              <button
                type="button"
                className="btn"
                onClick={() => setDevToolsOpen(true)}
              >
                Open Group by ID
              </button>
            </div>
          </div>
        ) : null}

        {loadState.status === 'loading' ? (
          <div className="wa-skeleton-stack" aria-busy="true" aria-label="Loading group expenses">
            {[1, 2, 3].map((slot) => (
              <div key={slot} className="wa-skeleton-card">
                <div className="wa-skeleton-line wa-skeleton-line-short" />
                <div className="wa-skeleton-line wa-skeleton-line-long" />
              </div>
            ))}
          </div>
        ) : null}

        {loadState.status === 'error' ? (
          <div
            className={loadState.isBoundaryUnavailable ? 'notice' : 'alert alert-danger'}
            role="alert"
          >
            <h3 className="notice-title">{loadState.title}</h3>
            <p className="notice-text">{loadState.message}</p>
            <div className="action-row">
              <button
                type="button"
                className="btn btn-compact"
                onClick={() => void loadExpenses(effectiveGroupId)}
              >
                Retry
              </button>
            </div>
          </div>
        ) : null}

        {loadState.status === 'ready' && loadState.items.length === 0 ? (
          <div className="empty-state" role="status">
            <Badge tone="info">Empty</Badge>
            <h3 className="empty-state-title">No expenses recorded in this group</h3>
            <p className="empty-state-text">
              No active or cancelled expenses were returned for <code>{effectiveGroupId}</code>.
            </p>
            <div className="action-row">
              <button
                type="button"
                className="btn btn-primary"
                onClick={() => setIsCreateDialogOpen(true)}
              >
                + Add First Expense
              </button>
            </div>
          </div>
        ) : null}

        {loadState.status === 'ready' && loadState.items.length > 0 && filteredItems.length === 0 ? (
          <div className="empty-state" role="status">
            <Badge tone="info">No Matches</Badge>
            <h3 className="empty-state-title">No expenses match current filters</h3>
            <p className="empty-state-text">
              Try clearing your search or status filter to see all {loadState.items.length} group
              expenses.
            </p>
          </div>
        ) : null}

        {loadState.status === 'ready' && filteredItems.length > 0 ? (
          <ul className="wa-ledger-list" aria-label="Group expenses">
            {filteredItems.map((expense) => {
              const isAdjusted = expense.effectiveAmountMinor !== expense.amountMinor;
              const isCancelled = expense.status === 'CANCELLED';

              return (
                <li
                  key={expense.id}
                  className={`wa-ledger-row wa-ledger-row-expense ${isCancelled ? 'wa-ledger-row-muted' : ''}`}
                >
                  <div className="wa-ledger-main">
                    <Avatar label={expense.payerUserId} size="sm" kind="user" />
                    <div className="wa-ledger-copy">
                      <div className="wa-ledger-title-line">
                        <Link
                          to={`/expenses/${encodeURIComponent(expense.id)}?groupId=${encodeURIComponent(expense.groupId)}`}
                          className="wa-ledger-title-link"
                        >
                          {expense.description}
                        </Link>
                        <Badge tone={isCancelled ? 'warning' : 'success'}>{expense.status}</Badge>
                        {isAdjusted ? <Badge tone="info">Adjusted</Badge> : null}
                      </div>
                      <p className="wa-ledger-subline">
                        Paid by <strong>{expense.payerUserId}</strong> ·{' '}
                        {formatIsoDateTime(expense.createdAt)}
                        {isAdjusted
                          ? ` · Original ${formatCurrencyAmount(expense.amountMinor, expense.currency)}`
                          : ''}
                      </p>
                    </div>
                  </div>

                  <div className="wa-ledger-aside">
                    <span className="wa-ledger-amount">
                      {formatCurrencyAmount(expense.effectiveAmountMinor, expense.currency)}
                    </span>
                    <Link
                      to={`/expenses/${encodeURIComponent(expense.id)}?groupId=${encodeURIComponent(expense.groupId)}`}
                      className="btn btn-compact"
                    >
                      Details
                    </Link>
                  </div>
                </li>
              );
            })}
          </ul>
        ) : null}
      </Card>

      {effectiveGroupId ? (
        <CreateExpenseDialog
          open={isCreateDialogOpen}
          groupId={effectiveGroupId}
          defaultPayerUserId={session?.userId ?? ''}
          onClose={() => setIsCreateDialogOpen(false)}
          onCreated={(expense) => {
            setIsCreateDialogOpen(false);
            setCreatedBanner(expense);
            pushToast({
              tone: 'success',
              title: 'Expense Added',
              message: `${expense.description} (${formatCurrencyAmount(expense.amountMinor, expense.currency)}) saved.`,
            });
            void loadExpenses(effectiveGroupId);
          }}
        />
      ) : null}
    </div>
  );
}
