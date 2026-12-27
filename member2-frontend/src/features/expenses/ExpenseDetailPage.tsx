import { useCallback, useEffect, useId, useMemo, useRef, useState, type FormEvent } from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { useToast } from '@/components/ui/ToastContext';
import { useAuth } from '@/features/auth/AuthContext';
import {
  formatCurrencyAmount,
  formatSignedCurrencyDelta,
} from '@/features/expenses/expenseUiModel';
import {
  describeApiError,
  formatIsoDateTime,
  formatMinorUnits,
  parseDecimalCurrencyToMinorUnits,
  validateCreateAdjustmentDraft,
  type AdjustmentShareDraft,
  type CreateAdjustmentDraft,
} from '@/features/expenses/expenseValidation';
import {
  buildGroupRouteWithQuery,
  formatGroupDisplayName,
} from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import { expenseApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { ExpenseAdjustmentResponse, ExpenseResponse } from '@/types/expense';

type DetailLoadState =
  | { status: 'loading' }
  | { status: 'ready'; expense: ExpenseResponse; adjustments: ExpenseAdjustmentResponse[] }
  | { status: 'error'; title: string; message: string; isBoundaryUnavailable: boolean };

function createEmptyAdjustmentShare(index: number, userId = ''): AdjustmentShareDraft {
  return {
    id: `adj-share-${Date.now()}-${index}-${Math.random().toString(36).slice(2, 6)}`,
    userId,
    shareDeltaMinor: '',
  };
}

function createInitialAdjustmentDraft(defaultCreatedBy = ''): CreateAdjustmentDraft {
  const normalized = defaultCreatedBy.trim();
  return {
    reason: '',
    createdBy: normalized,
    amountDeltaMinor: '',
    shares: [createEmptyAdjustmentShare(0, normalized)],
  };
}

function toMinorUnitAdjustmentDraft(draft: CreateAdjustmentDraft): CreateAdjustmentDraft {
  const deltaMinor = parseDecimalCurrencyToMinorUnits(draft.amountDeltaMinor, { allowNegative: true });
  return {
    reason: draft.reason,
    createdBy: draft.createdBy,
    amountDeltaMinor: deltaMinor !== null ? String(deltaMinor) : draft.amountDeltaMinor.trim(),
    shares: draft.shares.map((row) => {
      const shareDelta = parseDecimalCurrencyToMinorUnits(row.shareDeltaMinor, {
        allowNegative: true,
      });
      return {
        ...row,
        shareDeltaMinor: shareDelta !== null ? String(shareDelta) : row.shareDeltaMinor.trim(),
      };
    }),
  };
}

export function ExpenseDetailPage() {
  const { session } = useAuth();
  const { activeGroupDetails, syncGroupFromUrl } = useGroupWorkspace();
  const { pushToast } = useToast();
  const { expenseId = '' } = useParams<{ expenseId: string }>();
  const [searchParams] = useSearchParams();
  const groupIdFromQuery = (searchParams.get('groupId') ?? '').trim();
  const adjustmentHeadingId = useId();
  const memberDatalistId = useId();
  const defaultUserId = (session?.userId ?? '').trim();

  const [loadState, setLoadState] = useState<DetailLoadState>({ status: 'loading' });
  const [showCancelDialog, setShowCancelDialog] = useState(false);
  const [isCancelling, setIsCancelling] = useState(false);
  const [mutationError, setMutationError] = useState<{ title: string; message: string } | null>(null);
  const [mutationSuccess, setMutationSuccess] = useState<string | null>(null);

  const [showAdjustmentForm, setShowAdjustmentForm] = useState(false);
  const [adjustmentDraft, setAdjustmentDraft] = useState<CreateAdjustmentDraft>(() =>
    createInitialAdjustmentDraft(defaultUserId),
  );
  const [adjFieldErrors, setAdjFieldErrors] = useState<Record<string, string>>({});
  const [isAdjusting, setIsAdjusting] = useState(false);
  const adjInFlightRef = useRef(false);

  const loadDetails = useCallback(
    async (signal?: AbortSignal) => {
      if (!expenseId) {
        setLoadState({
          status: 'error',
          title: 'Invalid Expense Route',
          message: 'Expense ID is missing from the route.',
          isBoundaryUnavailable: false,
        });
        return;
      }

      setLoadState({ status: 'loading' });
      try {
        const [expense, adjustments] = await Promise.all([
          expenseApi.getExpense(expenseId, { signal }),
          expenseApi.listExpenseAdjustments(expenseId, { signal }),
        ]);
        if (signal?.aborted) {
          return;
        }
        setLoadState({ status: 'ready', expense, adjustments });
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
    },
    [expenseId],
  );

  useEffect(() => {
    const controller = new AbortController();
    void loadDetails(controller.signal);
    return () => controller.abort();
  }, [loadDetails]);

  const resolvedGroupId =
    loadState.status === 'ready' ? loadState.expense.groupId : groupIdFromQuery;

  useEffect(() => {
    if (resolvedGroupId) {
      syncGroupFromUrl(resolvedGroupId);
    }
  }, [resolvedGroupId, syncGroupFromUrl]);

  const handleConfirmCancel = async () => {
    if (isCancelling || !expenseId) {
      return;
    }
    setMutationError(null);
    setMutationSuccess(null);
    setIsCancelling(true);
    try {
      await expenseApi.cancelExpense(expenseId);
      setShowCancelDialog(false);
      setShowAdjustmentForm(false);
      setMutationSuccess('Expense cancelled successfully.');
      pushToast({
        tone: 'info',
        title: 'Expense Cancelled',
        message: 'Balances have been updated cleanly.',
      });
      await loadDetails();
    } catch (error) {
      const described = describeApiError(error);
      setMutationError({ title: described.title, message: described.message });
      setShowCancelDialog(false);
    } finally {
      setIsCancelling(false);
    }
  };

  const handleAdjustmentSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (adjInFlightRef.current || loadState.status !== 'ready') {
      return;
    }
    setMutationError(null);
    setMutationSuccess(null);

    const minorDraft = toMinorUnitAdjustmentDraft(adjustmentDraft);
    const validation = validateCreateAdjustmentDraft(minorDraft, loadState.expense.status);
    const mergedErrors: Record<string, string> = { ...validation.errors };
    const parsedDeltaMinor = parseDecimalCurrencyToMinorUnits(adjustmentDraft.amountDeltaMinor, {
      allowNegative: true,
    });
    if (parsedDeltaMinor === null || parsedDeltaMinor === 0) {
      mergedErrors.amountDeltaMinor =
        'Enter a non-zero decimal delta with up to 2 decimal places (e.g., 5.00 or -3.00).';
    }
    adjustmentDraft.shares.forEach((row, index) => {
      const shareDelta = parseDecimalCurrencyToMinorUnits(row.shareDeltaMinor, {
        allowNegative: true,
      });
      if (shareDelta === null) {
        mergedErrors[`shares.${index}.shareDeltaMinor`] =
          'Enter a valid signed amount (e.g., 2.50 or -1.50).';
      }
    });

    if (!validation.value || Object.keys(mergedErrors).length > 0) {
      setAdjFieldErrors(mergedErrors);
      return;
    }

    setAdjFieldErrors({});
    adjInFlightRef.current = true;
    setIsAdjusting(true);
    try {
      await expenseApi.createExpenseAdjustment(loadState.expense.id, validation.value);
      setAdjustmentDraft(createInitialAdjustmentDraft(defaultUserId));
      setShowAdjustmentForm(false);
      const msg = 'Adjustment recorded and expense totals refreshed.';
      setMutationSuccess(msg);
      pushToast({ tone: 'success', title: 'Adjustment Recorded', message: msg });
      await loadDetails();
    } catch (error) {
      const described = describeApiError(error);
      setMutationError({ title: described.title, message: described.message });
      if (described.fieldErrors) {
        setAdjFieldErrors((prev) => ({ ...prev, ...described.fieldErrors }));
      }
    } finally {
      adjInFlightRef.current = false;
      setIsAdjusting(false);
    }
  };

  const adjustmentBalanceHint = useMemo(() => {
    const currency = loadState.status === 'ready' ? loadState.expense.currency : 'CUR';
    const target = parseDecimalCurrencyToMinorUnits(adjustmentDraft.amountDeltaMinor, {
      allowNegative: true,
    });
    let shareSum = 0;
    let allParsed = true;
    for (const row of adjustmentDraft.shares) {
      const parsed = parseDecimalCurrencyToMinorUnits(row.shareDeltaMinor, {
        allowNegative: true,
      });
      if (parsed === null) {
        allParsed = false;
      } else {
        shareSum += parsed;
      }
    }
    if (target === null || target === 0) {
      return `Participant deltas sum: ${formatSignedCurrencyDelta(shareSum, currency)}.`;
    }
    const diff = target - shareSum;
    if (allParsed && diff === 0) {
      return `Balanced: participant deltas equal target (${formatSignedCurrencyDelta(target, currency)}).`;
    }
    return `Participant deltas sum: ${formatSignedCurrencyDelta(shareSum, currency)} of ${formatSignedCurrencyDelta(target, currency)} (${formatSignedCurrencyDelta(diff, currency)} remaining).`;
  }, [adjustmentDraft.amountDeltaMinor, adjustmentDraft.shares, loadState]);

  const groupMembers = useMemo(
    () => (activeGroupDetails?.id === resolvedGroupId ? activeGroupDetails.members : []),
    [activeGroupDetails, resolvedGroupId],
  );

  const adjustmentParticipants = useMemo(() => {
    if (loadState.status !== 'ready') {
      return [];
    }
    const totals = new Map<string, number>();
    for (const adj of loadState.adjustments) {
      for (const share of adj.shares) {
        totals.set(share.userId, (totals.get(share.userId) ?? 0) + share.shareDeltaMinor);
      }
    }
    return Array.from(totals.entries()).map(([userId, netDeltaMinor]) => ({
      userId,
      netDeltaMinor,
    }));
  }, [loadState]);

  const backToExpensesUrl = buildGroupRouteWithQuery('/expenses', resolvedGroupId);

  return (
    <div className="dashboard-stack">
      <section className="wa-section-banner">
        <div className="wa-section-banner-copy">
          <div className="wa-section-kicker-row">
            <h1 className="wa-section-title">Expense Receipt</h1>
            {resolvedGroupId ? (
              <Badge tone="info">{formatGroupDisplayName(resolvedGroupId)}</Badge>
            ) : null}
          </div>
          <p className="wa-section-subtitle">
            Inspect receipt totals, recorded adjustment history, and lifecycle actions.
          </p>
        </div>

        <div className="page-actions-row">
          <Link to={backToExpensesUrl} className="btn btn-compact">
            &larr; Expenses
          </Link>
          {resolvedGroupId ? (
            <Link
              to={buildGroupRouteWithQuery('/dashboard', resolvedGroupId)}
              className="btn btn-compact"
            >
              Timeline
            </Link>
          ) : null}
          <button type="button" className="btn btn-compact" onClick={() => void loadDetails()}>
            Refresh
          </button>
        </div>
      </section>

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

      {loadState.status === 'loading' ? (
        <div className="wa-skeleton-stack" aria-busy="true" aria-label="Loading expense details">
          {[1, 2].map((slot) => (
            <div key={slot} className="wa-skeleton-card">
              <div className="wa-skeleton-line wa-skeleton-line-short" />
              <div className="wa-skeleton-line wa-skeleton-line-long" />
              <div className="wa-skeleton-line wa-skeleton-line-medium" />
            </div>
          ))}
        </div>
      ) : null}

      {loadState.status === 'error' ? (
        <Card title="Expense Record">
          <div
            className={loadState.isBoundaryUnavailable ? 'notice' : 'alert alert-danger'}
            role="alert"
          >
            <h3 className="notice-title">{loadState.title}</h3>
            <p className="notice-text">{loadState.message}</p>
            <div className="action-row">
              <button type="button" className="btn btn-compact" onClick={() => void loadDetails()}>
                Retry
              </button>
            </div>
          </div>
        </Card>
      ) : null}

      {loadState.status === 'ready' ? (
        <>
          <article className="wa-receipt-card">
            <div className="wa-receipt-hero">
              <div className="wa-receipt-title-group">
                <div className="wa-ledger-title-line">
                  <Badge tone={loadState.expense.status === 'ACTIVE' ? 'success' : 'warning'}>
                    {loadState.expense.status}
                  </Badge>
                  {loadState.expense.effectiveAmountMinor !== loadState.expense.amountMinor ? (
                    <Badge tone="info">Adjusted</Badge>
                  ) : null}
                </div>
                <h2 className="wa-receipt-title">{loadState.expense.description}</h2>
                <div className="wa-receipt-payer-row">
                  <Avatar label={loadState.expense.payerUserId} size="sm" kind="user" />
                  <span>
                    Paid by <strong>{loadState.expense.payerUserId}</strong> ·{' '}
                    {formatIsoDateTime(loadState.expense.createdAt)}
                  </span>
                </div>
              </div>

              <div className="wa-receipt-total-box">
                <span className="wa-receipt-total-label">Effective Total</span>
                <span className="wa-receipt-total-amount">
                  {formatCurrencyAmount(
                    loadState.expense.effectiveAmountMinor,
                    loadState.expense.currency,
                  )}
                </span>
                {loadState.expense.effectiveAmountMinor !== loadState.expense.amountMinor ? (
                  <span className="wa-receipt-original-note">
                    Original:{' '}
                    {formatCurrencyAmount(
                      loadState.expense.amountMinor,
                      loadState.expense.currency,
                    )}
                  </span>
                ) : null}
              </div>
            </div>

            <dl className="meta-list">
              <div className="meta-row">
                <dt>Expense ID</dt>
                <dd>{loadState.expense.id}</dd>
              </div>
              <div className="meta-row">
                <dt>Group ID</dt>
                <dd>{loadState.expense.groupId}</dd>
              </div>
              <div className="meta-row">
                <dt>Original Amount</dt>
                <dd>
                  {formatMinorUnits(loadState.expense.amountMinor, loadState.expense.currency)}
                </dd>
              </div>
              <div className="meta-row">
                <dt>Effective Amount</dt>
                <dd>
                  {formatMinorUnits(
                    loadState.expense.effectiveAmountMinor,
                    loadState.expense.currency,
                  )}
                </dd>
              </div>
            </dl>

            {loadState.expense.status === 'ACTIVE' ? (
              <div className="wa-receipt-actions">
                <button
                  type="button"
                  className="btn btn-compact btn-primary"
                  aria-expanded={showAdjustmentForm}
                  onClick={() => setShowAdjustmentForm((prev) => !prev)}
                >
                  {showAdjustmentForm ? 'Hide Adjustment Form' : '+ Record Adjustment'}
                </button>
                <button
                  type="button"
                  className="btn btn-compact btn-danger"
                  disabled={isCancelling}
                  onClick={() => setShowCancelDialog(true)}
                >
                  Cancel Expense
                </button>
                <Link
                  to={`/report?targetType=EXPENSE&targetId=${encodeURIComponent(loadState.expense.id)}&targetOwnerId=${encodeURIComponent(loadState.expense.payerUserId)}`}
                  className="btn btn-compact"
                >
                  Report Expense
                </Link>
              </div>
            ) : null}
          </article>

          <Card title="Participants & Split Availability">
            <div className="notice" role="status">
              <h3 className="notice-title">Backend Response Scope</h3>
              <p className="notice-text">
                Initial split strategy and per-participant base shares are persisted by Expense
                Service and are not returned in the current <code>GET /expenses/{'{id}'}</code>{' '}
                summary contract. Confirmed payer metadata and recorded adjustment share deltas are
                shown below.
              </p>
            </div>

            <div className="wa-participant-chips">
              <div className="wa-balance-chip">
                <Avatar label={loadState.expense.payerUserId} size="sm" kind="user" />
                <span>{loadState.expense.payerUserId}</span>
                <Badge tone="success">Payer</Badge>
              </div>
              {adjustmentParticipants.map((entry) => (
                <div key={entry.userId} className="wa-balance-chip">
                  <Avatar label={entry.userId} size="sm" kind="user" />
                  <span>{entry.userId}</span>
                  <span className="wa-balance-chip-amount">
                    Adj {formatSignedCurrencyDelta(entry.netDeltaMinor, loadState.expense.currency)}
                  </span>
                </div>
              ))}
            </div>
          </Card>

          {loadState.expense.status !== 'ACTIVE' ? (
            <Card title="Expense Adjustment">
              <div className="notice" role="status">
                <p className="notice-text">
                  Adjustments are disabled because this expense is in{' '}
                  <strong>{loadState.expense.status}</strong> status.
                </p>
              </div>
            </Card>
          ) : showAdjustmentForm ? (
            <Card>
              <h2 id={adjustmentHeadingId} className="card-title">
                Record Expense Adjustment
              </h2>
              <form
                className="stacked-form"
                aria-labelledby={adjustmentHeadingId}
                onSubmit={(e) => void handleAdjustmentSubmit(e)}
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
                {adjFieldErrors.form ? (
                  <div className="alert alert-danger" role="alert">
                    {adjFieldErrors.form}
                  </div>
                ) : null}

                <div className="form-grid-2">
                  <div className="field-group">
                    <label htmlFor="adj-created-by">
                      Creator User ID <span aria-hidden="true">*</span>
                    </label>
                    <input
                      id="adj-created-by"
                      name="createdBy"
                      type="text"
                      maxLength={100}
                      value={adjustmentDraft.createdBy}
                      autoCorrect="off"
                      autoCapitalize="none"
                      spellCheck={false}
                      aria-invalid={adjFieldErrors.createdBy ? 'true' : undefined}
                      onChange={(e) => {
                        setAdjustmentDraft((p) => ({ ...p, createdBy: e.target.value }));
                        setAdjFieldErrors((p) => {
                          const next = { ...p };
                          delete next.createdBy;
                          return next;
                        });
                      }}
                      required
                    />
                    {adjFieldErrors.createdBy ? (
                      <span className="field-error" role="alert">
                        {adjFieldErrors.createdBy}
                      </span>
                    ) : null}
                  </div>

                  <div className="field-group">
                    <label htmlFor="adj-delta-minor">
                      Amount Delta ({loadState.expense.currency}) <span aria-hidden="true">*</span>
                    </label>
                    <input
                      id="adj-delta-minor"
                      name="amountDeltaMinor"
                      type="text"
                      inputMode="decimal"
                      value={adjustmentDraft.amountDeltaMinor}
                      placeholder="e.g., 5.00 or -3.00"
                      aria-invalid={adjFieldErrors.amountDeltaMinor ? 'true' : undefined}
                      onChange={(e) => {
                        setAdjustmentDraft((p) => ({ ...p, amountDeltaMinor: e.target.value }));
                        setAdjFieldErrors((p) => {
                          const next = { ...p };
                          delete next.amountDeltaMinor;
                          delete next.shares;
                          return next;
                        });
                      }}
                      required
                    />
                    {adjFieldErrors.amountDeltaMinor ? (
                      <span className="field-error" role="alert">
                        {adjFieldErrors.amountDeltaMinor}
                      </span>
                    ) : (
                      <span className="field-help">
                        Positive adds to the total; negative reduces it (e.g., +2.50 or -1.50).
                      </span>
                    )}
                  </div>
                </div>

                <div className="field-group">
                  <label htmlFor="adj-reason">
                    Adjustment Reason <span aria-hidden="true">*</span>
                  </label>
                  <input
                    id="adj-reason"
                    name="reason"
                    type="text"
                    maxLength={500}
                    value={adjustmentDraft.reason}
                    placeholder="e.g., Added shared tip or removed item"
                    aria-invalid={adjFieldErrors.reason ? 'true' : undefined}
                    onChange={(e) => {
                      setAdjustmentDraft((p) => ({ ...p, reason: e.target.value }));
                      setAdjFieldErrors((p) => {
                        const next = { ...p };
                        delete next.reason;
                        return next;
                      });
                    }}
                    required
                  />
                  {adjFieldErrors.reason ? (
                    <span className="field-error" role="alert">
                      {adjFieldErrors.reason}
                    </span>
                  ) : null}
                </div>

                <fieldset className="fieldset-box">
                  <legend>Participant Share Deltas</legend>
                  <div className="wa-split-preview-bar" role="status">
                    <span>{adjustmentBalanceHint}</span>
                  </div>

                  {adjFieldErrors.shares ? (
                    <div className="field-error" role="alert" style={{ marginBottom: '0.75rem' }}>
                      {adjFieldErrors.shares}
                    </div>
                  ) : null}

                  <div className="share-rows">
                    {adjustmentDraft.shares.map((row, index) => (
                      <div key={row.id} className="share-row">
                        <div className="field-group">
                          <label htmlFor={`adj-user-${row.id}`}>
                            Participant User ID <span aria-hidden="true">*</span>
                          </label>
                          <input
                            id={`adj-user-${row.id}`}
                            type="text"
                            list={groupMembers.length > 0 ? memberDatalistId : undefined}
                            maxLength={100}
                            value={row.userId}
                            autoCorrect="off"
                            autoCapitalize="none"
                            spellCheck={false}
                            aria-invalid={
                              adjFieldErrors[`shares.${index}.userId`] ? 'true' : undefined
                            }
                            onChange={(e) => {
                              const val = e.target.value;
                              setAdjustmentDraft((p) => ({
                                ...p,
                                shares: p.shares.map((s, idx) =>
                                  idx === index ? { ...s, userId: val } : s,
                                ),
                              }));
                            }}
                            required
                          />
                          {adjFieldErrors[`shares.${index}.userId`] ? (
                            <span className="field-error" role="alert">
                              {adjFieldErrors[`shares.${index}.userId`]}
                            </span>
                          ) : null}
                        </div>

                        <div className="field-group">
                          <label htmlFor={`adj-delta-${row.id}`}>
                            Share Delta ({loadState.expense.currency}){' '}
                            <span aria-hidden="true">*</span>
                          </label>
                          <input
                            id={`adj-delta-${row.id}`}
                            type="text"
                            inputMode="decimal"
                            placeholder="e.g., 2.50 or -1.50"
                            value={row.shareDeltaMinor}
                            aria-invalid={
                              adjFieldErrors[`shares.${index}.shareDeltaMinor`] ? 'true' : undefined
                            }
                            onChange={(e) => {
                              const val = e.target.value;
                              setAdjustmentDraft((p) => ({
                                ...p,
                                shares: p.shares.map((s, idx) =>
                                  idx === index ? { ...s, shareDeltaMinor: val } : s,
                                ),
                              }));
                            }}
                            required
                          />
                          {adjFieldErrors[`shares.${index}.shareDeltaMinor`] ? (
                            <span className="field-error" role="alert">
                              {adjFieldErrors[`shares.${index}.shareDeltaMinor`]}
                            </span>
                          ) : null}
                        </div>

                        <div className="share-row-actions">
                          <button
                            type="button"
                            className="btn btn-compact"
                            disabled={adjustmentDraft.shares.length <= 1 || isAdjusting}
                            onClick={() =>
                              setAdjustmentDraft((p) => ({
                                ...p,
                                shares: p.shares.filter((_, idx) => idx !== index),
                              }))
                            }
                          >
                            Remove
                          </button>
                        </div>
                      </div>
                    ))}
                  </div>

                  <div className="wa-share-toolbar">
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={isAdjusting}
                      onClick={() =>
                        setAdjustmentDraft((p) => ({
                          ...p,
                          shares: [...p.shares, createEmptyAdjustmentShare(p.shares.length)],
                        }))
                      }
                    >
                      + Add Share Delta
                    </button>
                  </div>
                </fieldset>

                <div className="form-actions">
                  <button
                    type="button"
                    className="btn"
                    disabled={isAdjusting}
                    onClick={() => setShowAdjustmentForm(false)}
                  >
                    Cancel
                  </button>
                  <button type="submit" className="btn btn-primary" disabled={isAdjusting}>
                    {isAdjusting ? 'Recording Adjustment...' : 'Record Adjustment'}
                  </button>
                </div>
              </form>
            </Card>
          ) : null}

          <Card title="Adjustment History">
            {loadState.adjustments.length === 0 ? (
              <div className="empty-state" role="status">
                <Badge tone="info">Empty</Badge>
                <p className="empty-state-text">
                  No adjustments have been recorded for this expense.
                </p>
              </div>
            ) : (
              <ul className="wa-ledger-list" aria-label="Recorded expense adjustments">
                {loadState.adjustments.map((adj) => (
                  <li key={adj.id} className="wa-ledger-row">
                    <div className="wa-ledger-main">
                      <Avatar label={adj.createdBy} size="sm" kind="user" />
                      <div className="wa-ledger-copy">
                        <div className="wa-ledger-title-line">
                          <strong className="cell-primary">{adj.reason}</strong>
                          <Badge tone={adj.amountDeltaMinor >= 0 ? 'info' : 'warning'}>
                            {formatSignedCurrencyDelta(
                              adj.amountDeltaMinor,
                              loadState.expense.currency,
                            )}
                          </Badge>
                        </div>
                        <p className="wa-ledger-subline">
                          Adjusted by <strong>{adj.createdBy}</strong> ·{' '}
                          {formatIsoDateTime(adj.createdAt)}
                        </p>
                        <div className="wa-adj-share-pills">
                          {adj.shares.map((s) => (
                            <span key={`${adj.id}-${s.userId}`} className="wa-summary-chip">
                              {s.userId}:{' '}
                              <strong>
                                {formatSignedCurrencyDelta(
                                  s.shareDeltaMinor,
                                  loadState.expense.currency,
                                )}
                              </strong>
                            </span>
                          ))}
                        </div>
                      </div>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </Card>

          <ConfirmDialog
            open={showCancelDialog}
            title="Cancel this expense?"
            description={`This will mark "${loadState.expense.description}" as CANCELLED without deleting history. Cancelled expenses cannot be adjusted.`}
            confirmLabel="Confirm Cancellation"
            cancelLabel="Keep Active"
            isSubmitting={isCancelling}
            onConfirm={() => void handleConfirmCancel()}
            onCancel={() => setShowCancelDialog(false)}
          />
        </>
      ) : null}
    </div>
  );
}
