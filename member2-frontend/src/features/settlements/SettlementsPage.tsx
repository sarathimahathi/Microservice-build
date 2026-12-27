import { useCallback, useEffect, useId, useMemo, useRef, useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { useToast } from '@/components/ui/ToastContext';
import { useAuth } from '@/features/auth/AuthContext';
import {
  filterAndSortSettlements,
  formatCurrencyAmount,
  formatHumanBalance,
  type SettlementStatusFilter,
} from '@/features/expenses/expenseUiModel';
import { createIdempotentSubmissionController } from '@/features/expenses/idempotentSubmission';
import {
  describeApiError,
  formatIsoDateTime,
  minorUnitsToDecimalInput,
  parseDecimalCurrencyToMinorUnits,
  validateCreateSettlementDraft,
  type CreateSettlementDraft,
} from '@/features/expenses/expenseValidation';
import {
  buildGroupRouteWithQuery,
  formatGroupDisplayName,
} from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import { expenseApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type {
  BalanceResponse,
  SettlementResponse,
  SettlementSuggestionResponse,
} from '@/types/expense';

type SettlementsLoadState =
  | { status: 'no-group' }
  | { status: 'loading' }
  | {
      status: 'ready';
      balances: BalanceResponse[];
      suggestions: SettlementSuggestionResponse[];
      settlements: SettlementResponse[];
    }
  | { status: 'error'; title: string; message: string; isBoundaryUnavailable: boolean };

function createInitialSettlementDraft(defaultFromUserId = ''): CreateSettlementDraft {
  return {
    fromUserId: defaultFromUserId.trim(),
    toUserId: '',
    amountMinor: '',
    currency: 'USD',
  };
}

const SETTLEMENT_FILTERS: ReadonlyArray<{ value: SettlementStatusFilter; label: string }> = [
  { value: 'ALL', label: 'All' },
  { value: 'RECORDED', label: 'Recorded' },
  { value: 'CANCELLED', label: 'Cancelled' },
];

export function SettlementsPage() {
  const { session } = useAuth();
  const { activeGroupId, activeGroupDetails, syncGroupFromUrl, setMobilePane, setDevToolsOpen } =
    useGroupWorkspace();
  const { pushToast } = useToast();
  const [searchParams] = useSearchParams();
  const urlGroupId = (searchParams.get('groupId') ?? '').trim();
  const effectiveGroupId = urlGroupId || activeGroupId;

  const formHeadingId = useId();
  const memberDatalistId = useId();
  const formSectionRef = useRef<HTMLDivElement>(null);
  const fromInputRef = useRef<HTMLInputElement>(null);
  const defaultUserId = (session?.userId ?? '').trim();

  const [loadState, setLoadState] = useState<SettlementsLoadState>(
    effectiveGroupId ? { status: 'loading' } : { status: 'no-group' },
  );
  const [draft, setDraft] = useState<CreateSettlementDraft>(() =>
    createInitialSettlementDraft(defaultUserId),
  );
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [mutationError, setMutationError] = useState<{ title: string; message: string } | null>(
    null,
  );
  const [mutationSuccess, setMutationSuccess] = useState<string | null>(null);
  const [isSubmitting, setIsSubmitting] = useState(false);

  const [statusFilter, setStatusFilter] = useState<SettlementStatusFilter>('ALL');
  const [pendingCancelTarget, setPendingCancelTarget] = useState<SettlementResponse | null>(null);
  const [isCancelling, setIsCancelling] = useState(false);

  const submitControllerRef = useRef(createIdempotentSubmissionController('set'));

  useEffect(() => {
    if (urlGroupId) {
      syncGroupFromUrl(urlGroupId);
    }
  }, [urlGroupId, syncGroupFromUrl]);

  const loadGroupSettlementData = useCallback(async (groupId: string, signal?: AbortSignal) => {
    if (!groupId) {
      setLoadState({ status: 'no-group' });
      return;
    }

    setLoadState({ status: 'loading' });
    try {
      const [balances, suggestions, settlements] = await Promise.all([
        expenseApi.getGroupBalances(groupId, { signal }),
        expenseApi.getSettlementSuggestions(groupId, { signal }),
        expenseApi.listGroupSettlements(groupId, { signal }),
      ]);
      if (signal?.aborted) {
        return;
      }
      setLoadState({ status: 'ready', balances, suggestions, settlements });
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
    void loadGroupSettlementData(effectiveGroupId, controller.signal);
    return () => controller.abort();
  }, [effectiveGroupId, loadGroupSettlementData]);

  const updateSettlementField = <K extends keyof CreateSettlementDraft>(
    field: K,
    value: CreateSettlementDraft[K],
  ) => {
    submitControllerRef.current.invalidate();
    setMutationSuccess(null);
    setDraft((prev) => ({ ...prev, [field]: value }));
    if (fieldErrors[field]) {
      setFieldErrors((prev) => {
        const next = { ...prev };
        delete next[field];
        return next;
      });
    }
  };

  const applySuggestion = (sug: SettlementSuggestionResponse) => {
    submitControllerRef.current.invalidate();
    setMutationError(null);
    setMutationSuccess(null);
    setFieldErrors({});
    setDraft({
      fromUserId: sug.fromUserId,
      toUserId: sug.toUserId,
      amountMinor: minorUnitsToDecimalInput(sug.amountMinor),
      currency: sug.currency,
    });
    formSectionRef.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    fromInputRef.current?.focus();
  };

  const handleSettlementSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (submitControllerRef.current.isInFlight()) {
      return;
    }
    setMutationError(null);
    setMutationSuccess(null);

    const parsedMinor = parseDecimalCurrencyToMinorUnits(draft.amountMinor);
    const minorDraft: CreateSettlementDraft = {
      ...draft,
      amountMinor: parsedMinor !== null ? String(parsedMinor) : draft.amountMinor.trim(),
    };
    const validation = validateCreateSettlementDraft(effectiveGroupId, minorDraft);
    const mergedErrors: Record<string, string> = { ...validation.errors };
    if (parsedMinor === null || parsedMinor <= 0) {
      mergedErrors.amountMinor =
        'Amount must be a positive number with up to 2 decimals (e.g., 15.00).';
    }
    if (!validation.value || Object.keys(mergedErrors).length > 0) {
      setFieldErrors(mergedErrors);
      return;
    }

    const payload = validation.value;
    setFieldErrors({});
    setIsSubmitting(true);
    try {
      const outcome = await submitControllerRef.current.run((idempotencyKey) =>
        expenseApi.createSettlement(effectiveGroupId, payload, { idempotencyKey }),
      );
      if (outcome.skipped || !outcome.result) {
        return;
      }
      setDraft(createInitialSettlementDraft(defaultUserId));
      const msg = `Settlement recorded: ${outcome.result.fromUserId} paid ${outcome.result.toUserId} (${formatCurrencyAmount(outcome.result.amountMinor, outcome.result.currency)}).`;
      setMutationSuccess(msg);
      pushToast({ tone: 'success', title: 'Settlement Recorded', message: msg });
      await loadGroupSettlementData(effectiveGroupId);
    } catch (error) {
      const described = describeApiError(error);
      setMutationError({ title: described.title, message: described.message });
      if (described.fieldErrors) {
        setFieldErrors((prev) => ({ ...prev, ...described.fieldErrors }));
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleConfirmCancelSettlement = async () => {
    if (!pendingCancelTarget || isCancelling) {
      return;
    }
    setMutationError(null);
    setMutationSuccess(null);
    setIsCancelling(true);
    try {
      await expenseApi.cancelSettlement(pendingCancelTarget.id);
      setPendingCancelTarget(null);
      setMutationSuccess('Settlement cancelled successfully.');
      pushToast({
        tone: 'info',
        title: 'Settlement Cancelled',
        message: 'Group net balances have been recalculated.',
      });
      await loadGroupSettlementData(effectiveGroupId);
    } catch (error) {
      const described = describeApiError(error);
      setMutationError({ title: described.title, message: described.message });
      setPendingCancelTarget(null);
    } finally {
      setIsCancelling(false);
    }
  };

  const humanBalances = useMemo(
    () => (loadState.status === 'ready' ? loadState.balances.map(formatHumanBalance) : []),
    [loadState],
  );

  const filteredSettlements = useMemo(
    () =>
      loadState.status === 'ready'
        ? filterAndSortSettlements(loadState.settlements, statusFilter)
        : [],
    [loadState, statusFilter],
  );

  const parsedAmountMinor = parseDecimalCurrencyToMinorUnits(draft.amountMinor);
  const formattedAmountPreview =
    parsedAmountMinor !== null && parsedAmountMinor > 0 && draft.currency.trim().length === 3
      ? formatCurrencyAmount(parsedAmountMinor, draft.currency)
      : null;

  const groupMembers = useMemo(
    () =>
      activeGroupDetails?.id === effectiveGroupId ? activeGroupDetails.members : [],
    [activeGroupDetails, effectiveGroupId],
  );

  const groupTitle = effectiveGroupId
    ? (activeGroupDetails?.name ?? formatGroupDisplayName(effectiveGroupId))
    : 'Balances & Settlements';

  return (
    <div className="dashboard-stack">
      <section className="wa-section-banner">
        <div className="wa-section-banner-copy">
          <h1 className="wa-section-title">Balances &amp; Settlements</h1>
          <p className="wa-section-subtitle">
            {effectiveGroupId
              ? `${groupTitle} · Review who owes whom and record payments`
              : 'Select a group to review balances and record settlements.'}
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
            to={buildGroupRouteWithQuery('/expenses', effectiveGroupId)}
            className="btn btn-compact"
          >
            Expenses
          </Link>
        </div>
      </section>

      {loadState.status === 'no-group' ? (
        <Card title="Settlements Overview">
          <div className="empty-state" role="status">
            <h3 className="empty-state-title">No group selected</h3>
            <p className="empty-state-text">
              Choose a group from your conversation list to check balances or record a transfer.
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
        </Card>
      ) : null}

      {loadState.status === 'loading' ? (
        <div className="wa-skeleton-stack" aria-busy="true" aria-label="Loading balances and settlements">
          {[1, 2, 3].map((slot) => (
            <div key={slot} className="wa-skeleton-card">
              <div className="wa-skeleton-line wa-skeleton-line-short" />
              <div className="wa-skeleton-line wa-skeleton-line-long" />
            </div>
          ))}
        </div>
      ) : null}

      {loadState.status === 'error' ? (
        <Card title="Settlements Overview">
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
                onClick={() => void loadGroupSettlementData(effectiveGroupId)}
              >
                Retry
              </button>
            </div>
          </div>
        </Card>
      ) : null}

      {loadState.status === 'ready' ? (
        <>
          <div className="wa-settlement-grid">
            <Card>
              <div className="wa-card-header-bar">
                <div>
                  <h2 className="card-title">Who Owes Whom (Net Balances)</h2>
                  <p className="detail-note">
                    Plain-language net position across active group expenses and recorded payments.
                  </p>
                </div>
                <Badge tone={humanBalances.length === 0 ? 'success' : 'info'}>
                  {humanBalances.length === 0 ? 'All Settled' : `${humanBalances.length} Active`}
                </Badge>
              </div>

              {humanBalances.length === 0 ? (
                <div className="empty-state" role="status">
                  <Badge tone="success">All Settled</Badge>
                  <p className="empty-state-text">
                    Everyone in this group is even right now — no outstanding balances.
                  </p>
                </div>
              ) : (
                <ul className="wa-ledger-list" aria-label="Group net balances">
                  {humanBalances.map((bal) => (
                    <li key={`${bal.userId}-${bal.currency}`} className="wa-ledger-row">
                      <div className="wa-ledger-main">
                        <Avatar label={bal.userId} size="sm" kind="user" />
                        <div className="wa-ledger-copy">
                          <div className="wa-ledger-title-line">
                            <strong className="cell-primary">{bal.userId}</strong>
                            <Badge
                              tone={
                                bal.direction === 'gets-back'
                                  ? 'success'
                                  : bal.direction === 'owes'
                                    ? 'warning'
                                    : 'info'
                              }
                            >
                              {bal.direction === 'gets-back'
                                ? 'Gets Back'
                                : bal.direction === 'owes'
                                  ? 'Owes'
                                  : 'Settled'}
                            </Badge>
                          </div>
                          <p className="wa-ledger-subline">{bal.summaryText}</p>
                        </div>
                      </div>
                      <span className="wa-ledger-amount">{bal.formattedAmount}</span>
                    </li>
                  ))}
                </ul>
              )}
            </Card>

            <Card className="wa-suggestion-card">
              <div className="wa-card-header-bar">
                <div>
                  <h2 className="card-title">Suggested Transfers</h2>
                  <p className="detail-note">
                    Recommended ways to settle balances. Suggestions are never recorded until you
                    submit them below.
                  </p>
                </div>
                <Badge tone="warning">Suggested · Not Recorded</Badge>
              </div>

              {loadState.suggestions.length === 0 ? (
                <div className="empty-state" role="status">
                  <Badge tone="info">No Transfers Needed</Badge>
                  <p className="empty-state-text">No pending transfer suggestions exist.</p>
                </div>
              ) : (
                <ul className="wa-ledger-list" aria-label="Suggested settlements">
                  {loadState.suggestions.map((sug, idx) => (
                    <li
                      key={`${sug.fromUserId}-${sug.toUserId}-${sug.currency}-${idx}`}
                      className="wa-ledger-row wa-ledger-row-suggestion"
                    >
                      <div className="wa-ledger-main">
                        <Avatar label={sug.fromUserId} size="sm" kind="user" />
                        <div className="wa-ledger-copy">
                          <div className="wa-ledger-title-line">
                            <span className="cell-primary">
                              {sug.fromUserId} &rarr; {sug.toUserId}
                            </span>
                          </div>
                          <p className="wa-ledger-subline">
                            Pay <strong>{formatCurrencyAmount(sug.amountMinor, sug.currency)}</strong>{' '}
                            to clear debt
                          </p>
                        </div>
                      </div>
                      <div className="wa-ledger-aside">
                        {(() => {
                          const isCurrentUserSender =
                            !defaultUserId || sug.fromUserId === defaultUserId;
                          return (
                            <button
                              type="button"
                              className="btn btn-compact btn-primary"
                              disabled={!isCurrentUserSender}
                              title={
                                isCurrentUserSender
                                  ? undefined
                                  : `Only ${sug.fromUserId} can record this transfer`
                              }
                              onClick={() => applySuggestion(sug)}
                            >
                              {isCurrentUserSender
                                ? 'Use in Form'
                                : `Only ${sug.fromUserId} can record`}
                            </button>
                          );
                        })()}
                      </div>
                    </li>
                  ))}
                </ul>
              )}
            </Card>
          </div>

          <div ref={formSectionRef}>
            <Card>
              <div className="wa-card-header-bar">
                <div>
                  <h2 id={formHeadingId} className="card-title">
                    Record Settlement Payment
                  </h2>
                  <p className="detail-note">
                    Each submission carries an idempotency key so retries never create duplicate
                    financial records.
                  </p>
                </div>
                <Badge tone="info">Idempotent Submit</Badge>
              </div>

              <form
                className="stacked-form"
                aria-labelledby={formHeadingId}
                onSubmit={(e) => void handleSettlementSubmit(e)}
                noValidate
              >
                {groupMembers.length > 0 ? (
                  <datalist id={memberDatalistId}>
                    {groupMembers.map((member) => (
                      <option key={member.uid} value={member.uid}>
                        {member.name}
                      </option>
                    ))}
                  </datalist>
                ) : null}
                {mutationError ? (
                  <div className="alert alert-danger" role="alert">
                    <strong>{mutationError.title}:</strong> {mutationError.message}
                  </div>
                ) : null}

                {mutationSuccess ? (
                  <div className="alert alert-success" role="status">
                    {mutationSuccess}
                  </div>
                ) : null}

                <div className="form-grid-2">
                  <div className="field-group">
                    <label htmlFor="settlement-from">
                      From User ID (Sender) <span aria-hidden="true">*</span>
                    </label>
                    <div className="wa-input-with-chip">
                      <input
                        ref={fromInputRef}
                        id="settlement-from"
                        name="fromUserId"
                        type="text"
                        maxLength={100}
                        value={draft.fromUserId}
                        autoCorrect="off"
                        autoCapitalize="none"
                        spellCheck={false}
                        placeholder="User making the payment"
                        aria-invalid={fieldErrors.fromUserId ? 'true' : undefined}
                        onChange={(e) => updateSettlementField('fromUserId', e.target.value)}
                        required
                      />
                      {defaultUserId && draft.fromUserId.trim() !== defaultUserId ? (
                        <button
                          type="button"
                          className="btn btn-compact"
                          onClick={() => updateSettlementField('fromUserId', defaultUserId)}
                        >
                          Use me
                        </button>
                      ) : null}
                    </div>
                    {fieldErrors.fromUserId ? (
                      <span className="field-error" role="alert">
                        {fieldErrors.fromUserId}
                      </span>
                    ) : defaultUserId &&
                      draft.fromUserId.trim() &&
                      draft.fromUserId.trim() !== defaultUserId ? (
                      <span className="field-help">
                        Backend requires the sender to match your signed-in account ({defaultUserId}).
                      </span>
                    ) : null}
                  </div>

                  <div className="field-group">
                    <label htmlFor="settlement-to">
                      To User ID (Receiver) <span aria-hidden="true">*</span>
                    </label>
                    <input
                      id="settlement-to"
                      name="toUserId"
                      type="text"
                      list={groupMembers.length > 0 ? memberDatalistId : undefined}
                      maxLength={100}
                      value={draft.toUserId}
                      autoCorrect="off"
                      autoCapitalize="none"
                      spellCheck={false}
                      placeholder="User receiving the payment"
                      aria-invalid={fieldErrors.toUserId ? 'true' : undefined}
                      onChange={(e) => updateSettlementField('toUserId', e.target.value)}
                      required
                    />
                    {groupMembers.filter((m) => m.uid !== draft.fromUserId.trim()).length > 0 ? (
                      <div className="cu-roster-quickbar" style={{ marginTop: '0.25rem' }}>
                        {groupMembers
                          .filter((m) => m.uid !== draft.fromUserId.trim())
                          .map((member) => (
                            <button
                              key={member.uid}
                              type="button"
                              className={`wa-filter-chip ${draft.toUserId.trim() === member.uid ? 'wa-filter-chip-active' : ''}`}
                              onClick={() => updateSettlementField('toUserId', member.uid)}
                            >
                              {member.name} ({member.uid})
                            </button>
                          ))}
                      </div>
                    ) : null}
                    {fieldErrors.toUserId ? (
                      <span className="field-error" role="alert">
                        {fieldErrors.toUserId}
                      </span>
                    ) : null}
                  </div>
                </div>

                <div className="form-grid-2">
                  <div className="field-group">
                    <label htmlFor="settlement-amount">
                      Amount ({draft.currency.trim().toUpperCase() || 'CUR'}){' '}
                      <span aria-hidden="true">*</span>
                    </label>
                    <input
                      id="settlement-amount"
                      name="amountMinor"
                      type="text"
                      inputMode="decimal"
                      value={draft.amountMinor}
                      placeholder="e.g., 15.00"
                      aria-invalid={fieldErrors.amountMinor ? 'true' : undefined}
                      aria-describedby={
                        fieldErrors.amountMinor
                          ? 'settlement-amount-err'
                          : 'settlement-amount-help'
                      }
                      onChange={(e) => updateSettlementField('amountMinor', e.target.value)}
                      required
                    />
                    {fieldErrors.amountMinor ? (
                      <span id="settlement-amount-err" className="field-error" role="alert">
                        {fieldErrors.amountMinor}
                      </span>
                    ) : (
                      <span id="settlement-amount-help" className="field-help">
                        {formattedAmountPreview
                          ? `Payment total: ${formattedAmountPreview}`
                          : 'Enter positive amount with up to 2 decimals (e.g., 15.00).'}
                      </span>
                    )}
                  </div>

                  <div className="field-group">
                    <label htmlFor="settlement-currency">
                      Currency (3-letter ISO) <span aria-hidden="true">*</span>
                    </label>
                    <input
                      id="settlement-currency"
                      name="currency"
                      type="text"
                      maxLength={3}
                      value={draft.currency}
                      autoCorrect="off"
                      autoCapitalize="characters"
                      spellCheck={false}
                      aria-invalid={fieldErrors.currency ? 'true' : undefined}
                      onChange={(e) =>
                        updateSettlementField('currency', e.target.value.toUpperCase())
                      }
                      required
                    />
                    {fieldErrors.currency ? (
                      <span className="field-error" role="alert">
                        {fieldErrors.currency}
                      </span>
                    ) : null}
                  </div>
                </div>

                <div className="form-actions">
                  <button type="submit" className="btn btn-primary" disabled={isSubmitting}>
                    {isSubmitting ? 'Recording Settlement...' : 'Record Settlement'}
                  </button>
                </div>
              </form>
            </Card>
          </div>

          <Card>
            <div className="wa-card-header-bar">
              <div>
                <h2 className="card-title">Recorded Settlements</h2>
                <p className="detail-note">
                  Committed settlement ledger ordered newest first. Cancel active transfers if an
                  entry was recorded by mistake.
                </p>
              </div>
              <Badge tone="success">Recorded Ledger</Badge>
            </div>

            {loadState.settlements.length > 0 ? (
              <div className="wa-filter-chips" role="group" aria-label="Filter recorded settlements">
                {SETTLEMENT_FILTERS.map((option) => (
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
              </div>
            ) : null}

            {loadState.settlements.length === 0 ? (
              <div className="empty-state" role="status">
                <Badge tone="info">Empty</Badge>
                <p className="empty-state-text">No settlements have been recorded in this group.</p>
              </div>
            ) : filteredSettlements.length === 0 ? (
              <div className="empty-state" role="status">
                <Badge tone="info">No Matches</Badge>
                <p className="empty-state-text">No settlements match the selected status filter.</p>
              </div>
            ) : (
              <ul className="wa-ledger-list" aria-label="Recorded settlements">
                {filteredSettlements.map((settlement) => {
                  const isCancelled = settlement.status === 'CANCELLED';

                  return (
                    <li
                      key={settlement.id}
                      className={`wa-ledger-row wa-ledger-row-settlement ${isCancelled ? 'wa-ledger-row-muted' : ''}`}
                    >
                      <div className="wa-ledger-main">
                        <Avatar label={settlement.fromUserId} size="sm" kind="user" />
                        <div className="wa-ledger-copy">
                          <div className="wa-ledger-title-line">
                            <span className="cell-primary">
                              {settlement.fromUserId} paid {settlement.toUserId}
                            </span>
                            <Badge tone={isCancelled ? 'warning' : 'success'}>
                              {settlement.status}
                            </Badge>
                          </div>
                          <p className="wa-ledger-subline">
                            {formatIsoDateTime(settlement.createdAt)} · ID {settlement.id}
                          </p>
                        </div>
                      </div>

                      <div className="wa-ledger-aside">
                        <span className="wa-ledger-amount">
                          {formatCurrencyAmount(settlement.amountMinor, settlement.currency)}
                        </span>
                        {settlement.status === 'RECORDED' ? (
                          <button
                            type="button"
                            className="btn btn-compact btn-danger"
                            disabled={isCancelling}
                            onClick={() => setPendingCancelTarget(settlement)}
                          >
                            Cancel
                          </button>
                        ) : (
                          <span className="field-help">Cancelled</span>
                        )}
                      </div>
                    </li>
                  );
                })}
              </ul>
            )}
          </Card>

          <ConfirmDialog
            open={pendingCancelTarget !== null}
            title="Cancel this settlement?"
            description={
              pendingCancelTarget
                ? `This will mark the settlement from ${pendingCancelTarget.fromUserId} to ${pendingCancelTarget.toUserId} (${formatCurrencyAmount(pendingCancelTarget.amountMinor, pendingCancelTarget.currency)}) as CANCELLED.`
                : ''
            }
            confirmLabel="Confirm Cancellation"
            cancelLabel="Keep Recorded"
            isSubmitting={isCancelling}
            onConfirm={() => void handleConfirmCancelSettlement()}
            onCancel={() => setPendingCancelTarget(null)}
          />
        </>
      ) : null}
    </div>
  );
}
