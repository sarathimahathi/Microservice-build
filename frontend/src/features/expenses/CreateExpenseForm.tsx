import { useId, useMemo, useRef, useState, type FormEvent } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { useToast } from '@/components/ui/ToastContext';
import {
  computeLiveSplitPreview,
  formatCurrencyAmount,
} from '@/features/expenses/expenseUiModel';
import { createIdempotentSubmissionController } from '@/features/expenses/idempotentSubmission';
import {
  describeApiError,
  parseDecimalCurrencyToMinorUnits,
  parsePercentToBasisPoints,
  validateCreateExpenseDraft,
  type CreateExpenseDraft,
  type ExpenseShareDraft,
} from '@/features/expenses/expenseValidation';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import { expenseApi } from '@/services/api';
import type { ExpenseResponse, SplitType } from '@/types/expense';

interface CreateExpenseFormProps {
  groupId: string;
  defaultPayerUserId?: string;
  embeddedInDialog?: boolean;
  onCancel?: () => void;
  onCreated: (expense: ExpenseResponse) => void;
}

interface HumanShareRow {
  id: string;
  userId: string;
  shareAmountInput: string;
  sharePercentInput: string;
}

interface HumanExpenseFormState {
  payerUserId: string;
  description: string;
  amountInput: string;
  currency: string;
  splitType: SplitType;
  shares: HumanShareRow[];
}

function createEmptyHumanShareRow(index: number, userId = ''): HumanShareRow {
  return {
    id: `share-${Date.now()}-${index}-${Math.random().toString(36).slice(2, 6)}`,
    userId,
    shareAmountInput: '',
    sharePercentInput: '',
  };
}

function createInitialFormState(defaultPayerUserId = ''): HumanExpenseFormState {
  const normalizedDefault = defaultPayerUserId.trim();
  return {
    payerUserId: normalizedDefault,
    description: '',
    amountInput: '',
    currency: 'USD',
    splitType: 'EQUAL',
    shares: [createEmptyHumanShareRow(0, normalizedDefault)],
  };
}

function toMinorUnitDraft(state: HumanExpenseFormState): CreateExpenseDraft {
  const totalMinor = parseDecimalCurrencyToMinorUnits(state.amountInput);
  const shares: ExpenseShareDraft[] = state.shares.map((row) => {
    const minor = parseDecimalCurrencyToMinorUnits(row.shareAmountInput);
    const bps = parsePercentToBasisPoints(row.sharePercentInput);
    return {
      id: row.id,
      userId: row.userId,
      shareMinor: minor !== null ? String(minor) : row.shareAmountInput.trim(),
      percentageBasisPoints: bps !== null ? String(bps) : row.sharePercentInput.trim(),
    };
  });

  return {
    payerUserId: state.payerUserId,
    description: state.description,
    amountMinor: totalMinor !== null ? String(totalMinor) : state.amountInput.trim(),
    currency: state.currency,
    splitType: state.splitType,
    shares,
  };
}

const SPLIT_OPTIONS: ReadonlyArray<{ value: SplitType; label: string; hint: string }> = [
  { value: 'EQUAL', label: 'Equal split', hint: 'Splits amount evenly across all selected members' },
  { value: 'CUSTOM', label: 'Custom amounts', hint: 'Enter exact share per member (e.g. 12.50)' },
  { value: 'PERCENTAGE', label: 'Percentages (%)', hint: 'Enter share percentages totaling 100%' },
];

export function CreateExpenseForm({
  groupId,
  defaultPayerUserId = '',
  embeddedInDialog = false,
  onCancel,
  onCreated,
}: CreateExpenseFormProps) {
  const formHeadingId = useId();
  const memberDatalistId = useId();
  const { activeGroupDetails } = useGroupWorkspace();
  const { pushToast } = useToast();

  const groupMembers = useMemo(
    () => (activeGroupDetails?.id === groupId ? activeGroupDetails.members : []),
    [activeGroupDetails, groupId],
  );

  const [formState, setFormState] = useState<HumanExpenseFormState>(() =>
    createInitialFormState(defaultPayerUserId),
  );
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [serverError, setServerError] = useState<{ title: string; message: string } | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);
  const [isSubmitting, setIsSubmitting] = useState(false);

  // Reuse the same Idempotency-Key across retries of the same logical submission.
  const submitControllerRef = useRef(createIdempotentSubmissionController('exp'));

  const invalidateLogicalKey = () => {
    submitControllerRef.current.invalidate();
  };

  const updateForm = (updater: (prev: HumanExpenseFormState) => HumanExpenseFormState) => {
    invalidateLogicalKey();
    setSuccessMessage(null);
    setFormState(updater);
  };

  const handleFieldChange = <K extends keyof HumanExpenseFormState>(
    field: K,
    value: HumanExpenseFormState[K],
    errorKey?: string,
  ) => {
    updateForm((prev) => ({ ...prev, [field]: value }));
    const key = errorKey ?? (field === 'amountInput' ? 'amountMinor' : String(field));
    if (fieldErrors[key] || fieldErrors.shares) {
      setFieldErrors((prev) => {
        const next = { ...prev };
        delete next[key];
        if (field === 'amountInput' || field === 'splitType') {
          delete next.shares;
        }
        return next;
      });
    }
  };

  const handleShareChange = (
    index: number,
    field: 'userId' | 'shareAmountInput' | 'sharePercentInput',
    value: string,
  ) => {
    updateForm((prev) => ({
      ...prev,
      shares: prev.shares.map((item, idx) => (idx === index ? { ...item, [field]: value } : item)),
    }));
    const mappedErrorField =
      field === 'shareAmountInput'
        ? 'shareMinor'
        : field === 'sharePercentInput'
          ? 'percentageBasisPoints'
          : 'userId';
    const key = `shares.${index}.${mappedErrorField}`;
    if (fieldErrors[key] || fieldErrors.shares) {
      setFieldErrors((prev) => {
        const next = { ...prev };
        delete next[key];
        delete next.shares;
        return next;
      });
    }
  };

  const handleAddMemberParticipant = (userId: string) => {
    updateForm((prev) => {
      if (prev.shares.some((r) => r.userId.trim() === userId)) {
        return prev;
      }
      const emptyIdx = prev.shares.findIndex((r) => !r.userId.trim());
      if (emptyIdx !== -1) {
        return {
          ...prev,
          shares: prev.shares.map((row, idx) => (idx === emptyIdx ? { ...row, userId } : row)),
        };
      }
      return {
        ...prev,
        shares: [...prev.shares, createEmptyHumanShareRow(prev.shares.length, userId)],
      };
    });
  };

  const handleAddAllGroupMembers = () => {
    if (groupMembers.length === 0) {
      return;
    }
    updateForm((prev) => {
      const existing = new Set(prev.shares.map((s) => s.userId.trim()).filter(Boolean));
      const baseRows = prev.shares.filter((s) => s.userId.trim() !== '');
      const additions = groupMembers
        .filter((m) => !existing.has(m.uid))
        .map((m, idx) => createEmptyHumanShareRow(baseRows.length + idx, m.uid));
      const combined = [...baseRows, ...additions];
      return {
        ...prev,
        shares: combined.length > 0 ? combined : [createEmptyHumanShareRow(0)],
      };
    });
  };

  const minorUnitDraft = useMemo(() => toMinorUnitDraft(formState), [formState]);
  const splitPreview = useMemo(() => computeLiveSplitPreview(minorUnitDraft), [minorUnitDraft]);
  const parsedAmountMinor = parseDecimalCurrencyToMinorUnits(formState.amountInput);
  const formattedTotalPreview =
    parsedAmountMinor !== null && parsedAmountMinor > 0 && formState.currency.trim().length === 3
      ? formatCurrencyAmount(parsedAmountMinor, formState.currency)
      : null;

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (submitControllerRef.current.isInFlight()) {
      return;
    }

    setServerError(null);
    setSuccessMessage(null);

    const validation = validateCreateExpenseDraft(groupId, minorUnitDraft);
    const mergedErrors: Record<string, string> = { ...validation.errors };

    if (parsedAmountMinor === null || parsedAmountMinor <= 0) {
      mergedErrors.amountMinor =
        'Amount must be a positive number with up to 2 decimals (e.g., 42.50).';
    }

    if (formState.splitType === 'CUSTOM') {
      formState.shares.forEach((row, index) => {
        const val = parseDecimalCurrencyToMinorUnits(row.shareAmountInput);
        if (val === null || val < 0) {
          mergedErrors[`shares.${index}.shareMinor`] =
            'Share must be a valid amount >= 0 (e.g., 12.50).';
        }
      });
    } else if (formState.splitType === 'PERCENTAGE') {
      formState.shares.forEach((row, index) => {
        const bps = parsePercentToBasisPoints(row.sharePercentInput);
        if (bps === null) {
          mergedErrors[`shares.${index}.percentageBasisPoints`] =
            'Enter a percentage between 0 and 100 (e.g., 50 or 33.33).';
        }
      });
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
        expenseApi.createExpense(groupId, payload, { idempotencyKey }),
      );
      if (outcome.skipped || !outcome.result) {
        return;
      }
      setFormState(createInitialFormState(defaultPayerUserId));
      const msg = `"${outcome.result.description}" (${formatCurrencyAmount(outcome.result.amountMinor, outcome.result.currency)}) created.`;
      setSuccessMessage(msg);
      pushToast({ tone: 'success', title: 'Expense Recorded', message: msg });
      onCreated(outcome.result);
    } catch (error) {
      const described = describeApiError(error);
      setServerError({ title: described.title, message: described.message });
      if (described.fieldErrors) {
        setFieldErrors((prev) => ({ ...prev, ...described.fieldErrors }));
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const formContent = (
    <form
      className="stacked-form"
      aria-labelledby={embeddedInDialog ? undefined : formHeadingId}
      onSubmit={(event) => void handleSubmit(event)}
      noValidate
    >
      {groupMembers.length > 0 ? (
        <datalist id={memberDatalistId}>
          {groupMembers.map((member) => (
            <option key={member.uid} value={member.uid}>
              {member.name} ({member.role ?? 'MEMBER'})
            </option>
          ))}
        </datalist>
      ) : null}

      {fieldErrors.groupId ? (
        <div className="alert alert-danger" role="alert">
          {fieldErrors.groupId}
        </div>
      ) : null}

      {serverError ? (
        <div className="alert alert-danger" role="alert">
          <strong>{serverError.title}:</strong> {serverError.message}
        </div>
      ) : null}

      {successMessage ? (
        <div className="alert alert-success" role="status">
          {successMessage}
        </div>
      ) : null}

      <div className="form-grid-2">
        <div className="field-group">
          <label htmlFor="create-expense-description">
            Description <span aria-hidden="true">*</span>
          </label>
          <input
            id="create-expense-description"
            name="description"
            type="text"
            value={formState.description}
            maxLength={255}
            placeholder="e.g., Dinner at Harbor Kitchen"
            autoFocus={embeddedInDialog}
            aria-invalid={fieldErrors.description ? 'true' : undefined}
            aria-describedby={fieldErrors.description ? 'create-expense-desc-err' : undefined}
            onChange={(e) => handleFieldChange('description', e.target.value)}
            required
          />
          {fieldErrors.description ? (
            <span id="create-expense-desc-err" className="field-error" role="alert">
              {fieldErrors.description}
            </span>
          ) : null}
        </div>

        <div className="field-group">
          <label htmlFor="create-expense-payer">
            Paid by <span aria-hidden="true">*</span>
          </label>
          <div className="wa-input-with-chip">
            <input
              id="create-expense-payer"
              name="payerUserId"
              type="text"
              list={groupMembers.length > 0 ? memberDatalistId : undefined}
              value={formState.payerUserId}
              maxLength={100}
              autoCorrect="off"
              autoCapitalize="none"
              spellCheck={false}
              aria-invalid={fieldErrors.payerUserId ? 'true' : undefined}
              aria-describedby={fieldErrors.payerUserId ? 'create-expense-payer-err' : undefined}
              onChange={(e) => handleFieldChange('payerUserId', e.target.value)}
              required
            />
            {defaultPayerUserId && formState.payerUserId.trim() !== defaultPayerUserId ? (
              <button
                type="button"
                className="btn btn-compact"
                onClick={() => handleFieldChange('payerUserId', defaultPayerUserId)}
              >
                Use me
              </button>
            ) : null}
          </div>
          {fieldErrors.payerUserId ? (
            <span id="create-expense-payer-err" className="field-error" role="alert">
              {fieldErrors.payerUserId}
            </span>
          ) : null}
        </div>
      </div>

      <div className="form-grid-2">
        <div className="field-group">
          <label htmlFor="create-expense-amount">
            Amount ({formState.currency.trim().toUpperCase() || 'CUR'}) <span aria-hidden="true">*</span>
          </label>
          <input
            id="create-expense-amount"
            name="amountInput"
            type="text"
            inputMode="decimal"
            value={formState.amountInput}
            placeholder="e.g., 42.50"
            aria-invalid={fieldErrors.amountMinor ? 'true' : undefined}
            aria-describedby={
              fieldErrors.amountMinor ? 'create-expense-amount-err' : 'create-expense-amount-help'
            }
            onChange={(e) => handleFieldChange('amountInput', e.target.value, 'amountMinor')}
            required
          />
          {fieldErrors.amountMinor ? (
            <span id="create-expense-amount-err" className="field-error" role="alert">
              {fieldErrors.amountMinor}
            </span>
          ) : (
            <span id="create-expense-amount-help" className="field-help">
              {formattedTotalPreview
                ? `Total: ${formattedTotalPreview}`
                : 'Enter amount with up to 2 decimals (e.g., 42.50).'}
            </span>
          )}
        </div>

        <div className="field-group">
          <label htmlFor="create-expense-currency">
            Currency (3-letter ISO) <span aria-hidden="true">*</span>
          </label>
          <input
            id="create-expense-currency"
            name="currency"
            type="text"
            value={formState.currency}
            maxLength={3}
            autoCorrect="off"
            autoCapitalize="characters"
            spellCheck={false}
            aria-invalid={fieldErrors.currency ? 'true' : undefined}
            aria-describedby={fieldErrors.currency ? 'create-expense-currency-err' : undefined}
            onChange={(e) => handleFieldChange('currency', e.target.value.toUpperCase())}
            required
          />
          {fieldErrors.currency ? (
            <span id="create-expense-currency-err" className="field-error" role="alert">
              {fieldErrors.currency}
            </span>
          ) : null}
        </div>
      </div>

      <fieldset className="fieldset-box">
        <legend>Split Strategy</legend>
        <div className="radio-group">
          {SPLIT_OPTIONS.map((option) => (
            <label
              key={option.value}
              className={`radio-option ${formState.splitType === option.value ? 'radio-option-active' : ''}`}
            >
              <input
                type="radio"
                name="splitType"
                value={option.value}
                checked={formState.splitType === option.value}
                onChange={() => handleFieldChange('splitType', option.value)}
              />
              <span>
                <strong>{option.label}</strong>
                <small>{option.hint}</small>
              </span>
            </label>
          ))}
        </div>
      </fieldset>

      <fieldset className="fieldset-box">
        <legend>Participants &amp; Shares</legend>

        <div className="wa-split-preview-bar" role="status">
          <Badge tone={splitPreview.isBalanced ? 'success' : 'info'}>
            {splitPreview.isBalanced ? 'Balanced' : 'Draft'}
          </Badge>
          <span>{splitPreview.summaryText}</span>
        </div>

        {groupMembers.length > 0 ? (
          <div className="cu-roster-quickbar" aria-label="Quick add group members">
            <span className="wa-scope-chips-label">Group Members:</span>
            <button
              type="button"
              className="wa-filter-chip"
              disabled={isSubmitting}
              onClick={handleAddAllGroupMembers}
            >
              + All ({groupMembers.length})
            </button>
            {groupMembers.map((member) => {
              const isAdded = formState.shares.some((s) => s.userId.trim() === member.uid);
              return (
                <button
                  key={member.uid}
                  type="button"
                  className={`wa-filter-chip ${isAdded ? 'wa-filter-chip-active' : ''}`}
                  disabled={isSubmitting || isAdded}
                  onClick={() => handleAddMemberParticipant(member.uid)}
                >
                  {isAdded ? `Added: ${member.name}` : `+ ${member.name}`}
                </button>
              );
            })}
          </div>
        ) : null}

        {fieldErrors.shares ? (
          <div className="field-error" role="alert" style={{ marginBottom: '0.75rem' }}>
            {fieldErrors.shares}
          </div>
        ) : null}

        <div className="share-rows">
          {formState.shares.map((share, index) => {
            const userErr = fieldErrors[`shares.${index}.userId`];
            const minorErr = fieldErrors[`shares.${index}.shareMinor`];
            const bpsErr = fieldErrors[`shares.${index}.percentageBasisPoints`];
            const estimatedMinor = splitPreview.perParticipantMinor?.[index];

            return (
              <div key={share.id} className="share-row">
                <div className="field-group">
                  <label htmlFor={`share-user-${share.id}`}>
                    Participant <span aria-hidden="true">*</span>
                  </label>
                  <input
                    id={`share-user-${share.id}`}
                    name={`shares[${index}].userId`}
                    type="text"
                    list={groupMembers.length > 0 ? memberDatalistId : undefined}
                    value={share.userId}
                    maxLength={100}
                    autoCorrect="off"
                    autoCapitalize="none"
                    spellCheck={false}
                    placeholder="e.g., dev-user-bob"
                    aria-invalid={userErr ? 'true' : undefined}
                    onChange={(e) => handleShareChange(index, 'userId', e.target.value)}
                    required
                  />
                  {userErr ? (
                    <span className="field-error" role="alert">
                      {userErr}
                    </span>
                  ) : estimatedMinor !== null && estimatedMinor !== undefined ? (
                    <span className="field-help">
                      Estimated share: {formatCurrencyAmount(estimatedMinor, formState.currency)}
                    </span>
                  ) : null}
                </div>

                {formState.splitType === 'CUSTOM' ? (
                  <div className="field-group">
                    <label htmlFor={`share-amount-${share.id}`}>
                      Share Amount ({formState.currency.trim().toUpperCase() || 'CUR'}){' '}
                      <span aria-hidden="true">*</span>
                    </label>
                    <input
                      id={`share-amount-${share.id}`}
                      name={`shares[${index}].shareAmount`}
                      type="text"
                      inputMode="decimal"
                      placeholder="e.g., 15.00"
                      value={share.shareAmountInput}
                      aria-invalid={minorErr ? 'true' : undefined}
                      onChange={(e) => handleShareChange(index, 'shareAmountInput', e.target.value)}
                      required
                    />
                    {minorErr ? (
                      <span className="field-error" role="alert">
                        {minorErr}
                      </span>
                    ) : null}
                  </div>
                ) : null}

                {formState.splitType === 'PERCENTAGE' ? (
                  <div className="field-group">
                    <label htmlFor={`share-pct-${share.id}`}>
                      Share (%) <span aria-hidden="true">*</span>
                    </label>
                    <input
                      id={`share-pct-${share.id}`}
                      name={`shares[${index}].sharePercent`}
                      type="text"
                      inputMode="decimal"
                      placeholder="e.g., 50 or 33.33"
                      value={share.sharePercentInput}
                      aria-invalid={bpsErr ? 'true' : undefined}
                      onChange={(e) => handleShareChange(index, 'sharePercentInput', e.target.value)}
                      required
                    />
                    {bpsErr ? (
                      <span className="field-error" role="alert">
                        {bpsErr}
                      </span>
                    ) : null}
                  </div>
                ) : null}

                <div className="share-row-actions">
                  <button
                    type="button"
                    className="btn btn-compact"
                    disabled={formState.shares.length <= 1 || isSubmitting}
                    onClick={() =>
                      updateForm((prev) => ({
                        ...prev,
                        shares: prev.shares.filter((_, idx) => idx !== index),
                      }))
                    }
                  >
                    Remove
                  </button>
                </div>
              </div>
            );
          })}
        </div>

        <div className="wa-share-toolbar">
          <button
            type="button"
            className="btn btn-compact"
            disabled={isSubmitting}
            onClick={() =>
              updateForm((prev) => ({
                ...prev,
                shares: [...prev.shares, createEmptyHumanShareRow(prev.shares.length)],
              }))
            }
          >
            + Add Participant
          </button>
          {defaultPayerUserId &&
          !formState.shares.some((row) => row.userId.trim() === defaultPayerUserId) ? (
            <button
              type="button"
              className="btn btn-compact"
              disabled={isSubmitting}
              onClick={() =>
                updateForm((prev) => ({
                  ...prev,
                  shares: [
                    ...prev.shares,
                    createEmptyHumanShareRow(prev.shares.length, defaultPayerUserId),
                  ],
                }))
              }
            >
              + Add Me ({defaultPayerUserId})
            </button>
          ) : null}
        </div>
      </fieldset>

      <div className="form-actions">
        {onCancel ? (
          <button type="button" className="btn" onClick={onCancel} disabled={isSubmitting}>
            Cancel
          </button>
        ) : null}
        <button type="submit" className="btn btn-primary" disabled={isSubmitting}>
          {isSubmitting ? 'Creating Expense...' : 'Create Expense'}
        </button>
      </div>
    </form>
  );

  if (embeddedInDialog) {
    return formContent;
  }

  return (
    <Card>
      <h2 id={formHeadingId} className="card-title">
        Create Expense
      </h2>
      {formContent}
    </Card>
  );
}
