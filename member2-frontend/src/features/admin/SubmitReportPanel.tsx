import { useId, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { useAuth } from '@/features/auth/AuthContext';
import { formatIsoDateTime } from '@/features/expenses/expenseValidation';
import {
  createSingleFlightGuard,
  describeAdminApiError,
  getPriorityBadgeTone,
  getReportStatusBadgeTone,
  MAX_EVIDENCE_ENTRIES,
  MAX_EVIDENCE_KEY_LENGTH,
  MAX_REPORT_REASON_LENGTH,
  MAX_TARGET_ID_LENGTH,
  MAX_TARGET_OWNER_ID_LENGTH,
  REPORT_CATEGORIES,
  TARGET_TYPES,
  validateCreateReportDraft,
  type CreateReportDraft,
  type EvidenceEntryDraft,
} from '@/features/admin/adminValidation';
import { adminApi } from '@/services/api';
import type { ReportCreatedResponse, TargetType } from '@/types/admin';

interface SubmitReportPanelProps {
  initialTargetType?: TargetType | '';
  initialTargetId?: string;
  initialTargetOwnerId?: string;
  onSubmitted?: (created: ReportCreatedResponse) => void;
  onCancel?: () => void;
}

function createEmptyEvidenceEntry(index: number): EvidenceEntryDraft {
  return {
    id: `ev-${Date.now()}-${index}-${Math.random().toString(36).slice(2, 6)}`,
    key: '',
    value: '',
  };
}

function createInitialDraft(
  initialTargetType: TargetType | '' = '',
  initialTargetId = '',
  initialTargetOwnerId = '',
): CreateReportDraft {
  return {
    targetType: initialTargetType,
    targetId: initialTargetId,
    targetOwnerId: initialTargetOwnerId,
    category: '',
    reason: '',
    evidenceEntries: [],
  };
}

export function SubmitReportPanel({
  initialTargetType = '',
  initialTargetId = '',
  initialTargetOwnerId = '',
  onSubmitted,
  onCancel,
}: SubmitReportPanelProps) {
  const { hasAnyRole } = useAuth();
  const canInspectSubmittedReport = hasAnyRole(['ADMIN', 'MODERATOR']);
  const targetTypeId = useId();
  const targetIdInputId = useId();
  const targetOwnerInputId = useId();
  const categoryId = useId();
  const reasonId = useId();
  const evidenceCounterRef = useRef(1);
  const submitGuardRef = useRef(createSingleFlightGuard());

  const [draft, setDraft] = useState<CreateReportDraft>(() =>
    createInitialDraft(initialTargetType, initialTargetId, initialTargetOwnerId),
  );
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<{ title: string; message: string } | null>(null);
  const [createdReport, setCreatedReport] = useState<ReportCreatedResponse | null>(null);

  const clearFieldError = (key: string) => {
    setFieldErrors((prev) => {
      if (!prev[key]) {
        return prev;
      }
      const next = { ...prev };
      delete next[key];
      return next;
    });
  };

  const handleAddEvidenceEntry = () => {
    if (draft.evidenceEntries.length >= MAX_EVIDENCE_ENTRIES) {
      return;
    }
    const index = evidenceCounterRef.current++;
    setDraft((prev) => ({
      ...prev,
      evidenceEntries: [...prev.evidenceEntries, createEmptyEvidenceEntry(index)],
    }));
  };

  const handleRemoveEvidenceEntry = (entryId: string) => {
    setDraft((prev) => ({
      ...prev,
      evidenceEntries: prev.evidenceEntries.filter((entry) => entry.id !== entryId),
    }));
    clearFieldError('evidenceSnapshot');
  };

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (submitGuardRef.current.isRunning()) {
      return;
    }

    const validation = validateCreateReportDraft(draft);
    if (!validation.value) {
      setFieldErrors(validation.errors);
      return;
    }

    const payload = validation.value;
    setFieldErrors({});
    setSubmitError(null);
    setCreatedReport(null);
    setIsSubmitting(true);

    try {
      await submitGuardRef.current.run(async () => {
        const response = await adminApi.submitReport(payload);
        setCreatedReport(response);
        setDraft(createInitialDraft());
        onSubmitted?.(response);
      });
    } catch (error) {
      const described = describeAdminApiError(error, 'submission');
      if (described.fieldErrors) {
        setFieldErrors(described.fieldErrors);
      }
      setSubmitError({ title: described.title, message: described.message });
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <Card title="Submit Policy Report">
      <form className="stacked-form" onSubmit={handleSubmit} noValidate>
        <p className="field-help">
          Submits a report to CircleUp Trust &amp; Safety via <code>POST /api/v1/reports</code>.
          Reporter identity is resolved strictly from your authenticated session.
        </p>

        <div className="form-grid-2">
          <div className="field-group">
            <label htmlFor={targetTypeId}>
              Target Type <span aria-hidden="true">*</span>
            </label>
            <select
              id={targetTypeId}
              name="targetType"
              value={draft.targetType}
              disabled={isSubmitting}
              aria-invalid={fieldErrors.targetType ? 'true' : undefined}
              aria-describedby={fieldErrors.targetType ? `${targetTypeId}-error` : undefined}
              onChange={(event) => {
                setDraft((prev) => ({
                  ...prev,
                  targetType: event.target.value as CreateReportDraft['targetType'],
                }));
                clearFieldError('targetType');
              }}
            >
              <option value="">Select target type...</option>
              {TARGET_TYPES.map((type) => (
                <option key={type} value={type}>
                  {type}
                </option>
              ))}
            </select>
            {fieldErrors.targetType ? (
              <span id={`${targetTypeId}-error`} className="field-error" role="alert">
                {fieldErrors.targetType}
              </span>
            ) : null}
          </div>

          <div className="field-group">
            <label htmlFor={categoryId}>
              Category <span aria-hidden="true">*</span>
            </label>
            <select
              id={categoryId}
              name="category"
              value={draft.category}
              disabled={isSubmitting}
              aria-invalid={fieldErrors.category ? 'true' : undefined}
              aria-describedby={fieldErrors.category ? `${categoryId}-error` : undefined}
              onChange={(event) => {
                setDraft((prev) => ({
                  ...prev,
                  category: event.target.value as CreateReportDraft['category'],
                }));
                clearFieldError('category');
              }}
            >
              <option value="">Select category...</option>
              {REPORT_CATEGORIES.map((category) => (
                <option key={category} value={category}>
                  {category}
                </option>
              ))}
            </select>
            {fieldErrors.category ? (
              <span id={`${categoryId}-error`} className="field-error" role="alert">
                {fieldErrors.category}
              </span>
            ) : null}
          </div>

          <div className="field-group">
            <label htmlFor={targetIdInputId}>
              Target ID <span aria-hidden="true">*</span>
            </label>
            <input
              id={targetIdInputId}
              name="targetId"
              type="text"
              maxLength={MAX_TARGET_ID_LENGTH}
              value={draft.targetId}
              disabled={isSubmitting}
              autoCorrect="off"
              autoCapitalize="none"
              spellCheck={false}
              placeholder="Exact target identifier (max 64 chars)"
              aria-invalid={fieldErrors.targetId ? 'true' : undefined}
              aria-describedby={fieldErrors.targetId ? `${targetIdInputId}-error` : undefined}
              onChange={(event) => {
                setDraft((prev) => ({ ...prev, targetId: event.target.value }));
                clearFieldError('targetId');
              }}
            />
            {fieldErrors.targetId ? (
              <span id={`${targetIdInputId}-error`} className="field-error" role="alert">
                {fieldErrors.targetId}
              </span>
            ) : null}
          </div>

          <div className="field-group">
            <label htmlFor={targetOwnerInputId}>Target Owner ID (optional)</label>
            <input
              id={targetOwnerInputId}
              name="targetOwnerId"
              type="text"
              maxLength={MAX_TARGET_OWNER_ID_LENGTH}
              value={draft.targetOwnerId}
              disabled={isSubmitting}
              autoCorrect="off"
              autoCapitalize="none"
              spellCheck={false}
              placeholder="Optional resource owner ID"
              aria-invalid={fieldErrors.targetOwnerId ? 'true' : undefined}
              aria-describedby={
                fieldErrors.targetOwnerId ? `${targetOwnerInputId}-error` : undefined
              }
              onChange={(event) => {
                setDraft((prev) => ({ ...prev, targetOwnerId: event.target.value }));
                clearFieldError('targetOwnerId');
              }}
            />
            {fieldErrors.targetOwnerId ? (
              <span id={`${targetOwnerInputId}-error`} className="field-error" role="alert">
                {fieldErrors.targetOwnerId}
              </span>
            ) : null}
          </div>
        </div>

        <div className="field-group">
          <label htmlFor={reasonId}>
            Reason <span aria-hidden="true">*</span>
          </label>
          <textarea
            id={reasonId}
            name="reason"
            rows={3}
            maxLength={MAX_REPORT_REASON_LENGTH}
            value={draft.reason}
            disabled={isSubmitting}
            placeholder="Describe the policy violation (5 to 2000 characters)"
            aria-invalid={fieldErrors.reason ? 'true' : undefined}
            aria-describedby={fieldErrors.reason ? `${reasonId}-error` : `${reasonId}-help`}
            onChange={(event) => {
              setDraft((prev) => ({ ...prev, reason: event.target.value }));
              clearFieldError('reason');
            }}
          />
          {fieldErrors.reason ? (
            <span id={`${reasonId}-error`} className="field-error" role="alert">
              {fieldErrors.reason}
            </span>
          ) : (
            <span id={`${reasonId}-help`} className="field-help">
              {draft.reason.trim().length}/{MAX_REPORT_REASON_LENGTH} characters (minimum 5).
            </span>
          )}
        </div>

        <fieldset className="fieldset-box">
          <legend>
            Optional Evidence Snapshot ({draft.evidenceEntries.length}/{MAX_EVIDENCE_ENTRIES})
          </legend>
          {draft.evidenceEntries.length === 0 ? (
            <p className="field-help">
              Attach key-value context (e.g., filename or group ID) only when factually observed.
            </p>
          ) : (
            <div className="share-rows">
              {draft.evidenceEntries.map((entry, index) => (
                <div key={entry.id} className="share-row">
                  <div className="field-group">
                    <label htmlFor={`evidence-key-${entry.id}`}>Key {index + 1}</label>
                    <input
                      id={`evidence-key-${entry.id}`}
                      type="text"
                      maxLength={MAX_EVIDENCE_KEY_LENGTH}
                      value={entry.key}
                      disabled={isSubmitting}
                      autoCorrect="off"
                      autoCapitalize="none"
                      spellCheck={false}
                      placeholder="e.g. filename"
                      aria-invalid={fieldErrors[`evidence.${index}.key`] ? 'true' : undefined}
                      onChange={(event) => {
                        const value = event.target.value;
                        setDraft((prev) => ({
                          ...prev,
                          evidenceEntries: prev.evidenceEntries.map((item) =>
                            item.id === entry.id ? { ...item, key: value } : item,
                          ),
                        }));
                        clearFieldError(`evidence.${index}.key`);
                      }}
                    />
                    {fieldErrors[`evidence.${index}.key`] ? (
                      <span className="field-error" role="alert">
                        {fieldErrors[`evidence.${index}.key`]}
                      </span>
                    ) : null}
                  </div>
                  <div className="field-group">
                    <label htmlFor={`evidence-val-${entry.id}`}>Value</label>
                    <input
                      id={`evidence-val-${entry.id}`}
                      type="text"
                      value={entry.value}
                      disabled={isSubmitting}
                      placeholder="String, number, boolean, or null"
                      onChange={(event) => {
                        const value = event.target.value;
                        setDraft((prev) => ({
                          ...prev,
                          evidenceEntries: prev.evidenceEntries.map((item) =>
                            item.id === entry.id ? { ...item, value } : item,
                          ),
                        }));
                      }}
                    />
                  </div>
                  <div className="share-row-actions">
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={isSubmitting}
                      onClick={() => handleRemoveEvidenceEntry(entry.id)}
                    >
                      Remove
                    </button>
                  </div>
                </div>
              ))}
            </div>
          )}

          {fieldErrors.evidenceSnapshot ? (
            <span className="field-error" role="alert">
              {fieldErrors.evidenceSnapshot}
            </span>
          ) : null}

          <div className="wa-share-toolbar">
            <button
              type="button"
              className="btn btn-compact"
              disabled={isSubmitting || draft.evidenceEntries.length >= MAX_EVIDENCE_ENTRIES}
              onClick={handleAddEvidenceEntry}
            >
              + Add Evidence Entry
            </button>
          </div>
        </fieldset>

        {submitError ? (
          <div className="alert alert-danger" role="alert">
            <strong>{submitError.title}:</strong> {submitError.message}
          </div>
        ) : null}

        {createdReport ? (
          <div className="alert alert-success" role="status">
            <div className="detail-header-bar">
              <strong>Report Submitted</strong>
              <div className="page-actions-row">
                <Badge tone={getReportStatusBadgeTone(createdReport.status)}>
                  {createdReport.status}
                </Badge>
                <Badge tone={getPriorityBadgeTone(createdReport.priority)}>
                  {createdReport.priority}
                </Badge>
              </div>
            </div>
            <p className="detail-note">
              Report <code>{createdReport.id}</code> created for{' '}
              <code>
                {createdReport.targetType}:{createdReport.targetId}
              </code>{' '}
              ({createdReport.category}) at {formatIsoDateTime(createdReport.createdAt)}.{' '}
              {canInspectSubmittedReport ? (
                <Link to={`/admin/reports/${encodeURIComponent(createdReport.id)}`}>
                  Review Report &rarr;
                </Link>
              ) : null}
            </p>
          </div>
        ) : null}

        <div className="form-actions">
          <button type="submit" className="btn btn-primary" disabled={isSubmitting}>
            {isSubmitting ? 'Submitting Report...' : 'Submit Report'}
          </button>
          {onCancel ? (
            <button type="button" className="btn" disabled={isSubmitting} onClick={onCancel}>
              Close
            </button>
          ) : null}
        </div>
      </form>
    </Card>
  );
}
