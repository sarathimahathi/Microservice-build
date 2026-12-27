import { useCallback, useEffect, useId, useMemo, useRef, useState, type FormEvent } from 'react';
import { Link, useParams } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import {
  formatEvidenceEntries,
  formatModerationActionLabel,
  isSelfModerationCandidate,
} from '@/features/admin/adminUiModel';
import {
  createSingleFlightGuard,
  describeAdminApiError,
  ENFORCEMENT_INSTRUCTIONS,
  getAllowedNextStatuses,
  getEnforcementBadgeTone,
  getPriorityBadgeTone,
  getReportStatusBadgeTone,
  isReportTerminal,
  MAX_DECISION_RATIONALE_LENGTH,
  MAX_DECISION_REASON_LENGTH,
  MAX_STATUS_REASON_LENGTH,
  MODERATION_DECISION_TYPES,
  statusRequiresReason,
  validateAdminUuid,
  validateModerationDecisionDraft,
  validateUpdateStatusDraft,
  type ModerationDecisionDraft,
  type UpdateStatusDraft,
} from '@/features/admin/adminValidation';
import { useAuth } from '@/features/auth/AuthContext';
import { formatIsoDateTime } from '@/features/expenses/expenseValidation';
import { pickLightboxPreviewUrl } from '@/features/media/mediaUiModel';
import {
  describeMediaApiError,
  formatBytes,
  validateUuidInput,
} from '@/features/media/mediaValidation';
import { adminApi, mediaApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type {
  ModerationActionResponse,
  ModerationDecisionRequest,
  PageResponse,
  ReportDetailResponse,
  UpdateReportStatusRequest,
} from '@/types/admin';
import type { MediaDetailResponse } from '@/types/media';

type ReportDetailLoadState =
  | { status: 'loading' }
  | {
      status: 'ready';
      report: ReportDetailResponse;
      history: PageResponse<ModerationActionResponse>;
    }
  | {
      status: 'error';
      title: string;
      message: string;
      isBoundaryUnavailable: boolean;
      isAccessDenied: boolean;
    };

type PendingConfirmation =
  | { kind: 'decision'; payload: ModerationDecisionRequest; description: string }
  | { kind: 'status'; payload: UpdateReportStatusRequest; description: string };

type MediaPreviewLoadState =
  | { status: 'idle' }
  | { status: 'loading' }
  | { status: 'ready'; media: MediaDetailResponse; previewUrl: string | null }
  | { status: 'unavailable'; message: string };

function createInitialStatusDraft(): UpdateStatusDraft {
  return {
    targetStatus: '',
    reason: '',
  };
}

function createInitialDecisionDraft(): ModerationDecisionDraft {
  return {
    decision: '',
    reason: '',
    rationale: '',
    enforcementInstruction: 'NONE',
  };
}

export function ReportDetailPage() {
  const { session } = useAuth();
  const { reportId = '' } = useParams<{ reportId: string }>();
  const statusSelectId = useId();
  const statusReasonId = useId();
  const decisionReasonId = useId();
  const decisionRationaleId = useId();
  const enforcementSelectId = useId();

  const [historyPage, setHistoryPage] = useState(0);
  const [loadState, setLoadState] = useState<ReportDetailLoadState>({ status: 'loading' });
  const [mediaPreview, setMediaPreview] = useState<MediaPreviewLoadState>({ status: 'idle' });

  const [statusDraft, setStatusDraft] = useState<UpdateStatusDraft>(createInitialStatusDraft);
  const [statusErrors, setStatusErrors] = useState<Record<string, string>>({});

  const [decisionDraft, setDecisionDraft] = useState<ModerationDecisionDraft>(
    createInitialDecisionDraft,
  );
  const [decisionErrors, setDecisionErrors] = useState<Record<string, string>>({});

  const [pendingConfirm, setPendingConfirm] = useState<PendingConfirmation | null>(null);
  const [isMutating, setIsMutating] = useState(false);
  const mutationGuardRef = useRef(createSingleFlightGuard());

  const [actionError, setActionError] = useState<{
    title: string;
    message: string;
    status?: number;
  } | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);

  const loadReportAndHistory = useCallback(
    async (requestedHistoryPage: number, signal?: AbortSignal) => {
      const uuidError = validateAdminUuid(reportId, 'Report ID');
      if (uuidError) {
        setLoadState({
          status: 'error',
          title: 'Invalid Report Identifier',
          message: uuidError,
          isBoundaryUnavailable: false,
          isAccessDenied: false,
        });
        return;
      }

      setLoadState({ status: 'loading' });
      try {
        const [report, history] = await Promise.all([
          adminApi.getReportDetails(reportId, { signal }),
          adminApi.getReportHistory(reportId, { page: requestedHistoryPage, size: 20 }, { signal }),
        ]);
        if (signal?.aborted) {
          return;
        }
        setLoadState({ status: 'ready', report, history });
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
    [reportId],
  );

  useEffect(() => {
    setMediaPreview({ status: 'idle' });
    const controller = new AbortController();
    void loadReportAndHistory(historyPage, controller.signal);
    return () => controller.abort();
  }, [historyPage, loadReportAndHistory]);

  const handleLoadAuthorizedMediaPreview = async () => {
    if (loadState.status !== 'ready' || loadState.report.targetType !== 'MEDIA') {
      return;
    }
    const targetId = loadState.report.targetId;
    if (validateUuidInput(targetId, 'Media ID')) {
      setMediaPreview({
        status: 'unavailable',
        message: 'Target ID is not a valid Media UUID.',
      });
      return;
    }

    setMediaPreview({ status: 'loading' });
    try {
      const media = await mediaApi.getMediaDetails(targetId);
      let previewUrl: string | null = null;
      if (media.availableThumbnailVariants.length > 0) {
        try {
          const thumbs = await mediaApi.getMediaThumbnails(targetId);
          previewUrl = pickLightboxPreviewUrl(thumbs.thumbnails);
        } catch {
          previewUrl = null;
        }
      }
      setMediaPreview({ status: 'ready', media, previewUrl });
    } catch (error) {
      setMediaPreview({
        status: 'unavailable',
        message: describeMediaApiError(error).message,
      });
    }
  };

  const executeStatusMutation = async (payload: UpdateReportStatusRequest) => {
    if (mutationGuardRef.current.isRunning()) {
      return;
    }
    setIsMutating(true);
    setActionError(null);
    setActionSuccess(null);

    try {
      await mutationGuardRef.current.run(async () => {
        const updated = await adminApi.updateReportStatus(reportId, payload);
        setStatusDraft(createInitialStatusDraft());
        setPendingConfirm(null);
        setActionSuccess(`Report status updated to ${updated.status} (v${updated.version}).`);
        await loadReportAndHistory(0);
        setHistoryPage(0);
      });
    } catch (error) {
      setPendingConfirm(null);
      const described = describeAdminApiError(error, 'moderation');
      if (described.fieldErrors) {
        setStatusErrors(described.fieldErrors);
      }
      setActionError({
        title: described.title,
        message: described.message,
        status: described.status,
      });
    } finally {
      setIsMutating(false);
    }
  };

  const executeDecisionMutation = async (payload: ModerationDecisionRequest) => {
    if (mutationGuardRef.current.isRunning()) {
      return;
    }
    setIsMutating(true);
    setActionError(null);
    setActionSuccess(null);

    try {
      await mutationGuardRef.current.run(async () => {
        const result = await adminApi.recordModerationDecision(reportId, payload);
        setDecisionDraft(createInitialDecisionDraft());
        setPendingConfirm(null);
        setActionSuccess(
          `Moderation decision ${result.actionType} recorded (${result.previousStatus} → ${result.newStatus}, enforcement: ${result.enforcementInstruction}).`,
        );
        await loadReportAndHistory(0);
        setHistoryPage(0);
      });
    } catch (error) {
      setPendingConfirm(null);
      const described = describeAdminApiError(error, 'moderation');
      if (described.fieldErrors) {
        setDecisionErrors(described.fieldErrors);
      }
      setActionError({
        title: described.title,
        message: described.message,
        status: described.status,
      });
    } finally {
      setIsMutating(false);
    }
  };

  const handleClaimReport = () => {
    if (loadState.status !== 'ready' || loadState.report.status !== 'PENDING') {
      return;
    }
    void executeStatusMutation({
      targetStatus: 'UNDER_REVIEW',
      reason: 'Claimed for moderation review',
      expectedVersion: loadState.report.version,
    });
  };

  const handleStatusSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (loadState.status !== 'ready' || mutationGuardRef.current.isRunning()) {
      return;
    }

    const validation = validateUpdateStatusDraft(
      loadState.report.status,
      statusDraft,
      loadState.report.version,
    );
    if (!validation.value) {
      setStatusErrors(validation.errors);
      return;
    }

    setStatusErrors({});
    if (isReportTerminal(validation.value.targetStatus)) {
      setPendingConfirm({
        kind: 'status',
        payload: validation.value,
        description: `Transition report ${loadState.report.id} from ${loadState.report.status} to terminal status ${validation.value.targetStatus}? Terminal statuses cannot be reopened.`,
      });
      return;
    }

    void executeStatusMutation(validation.value);
  };

  const handleDecisionSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (loadState.status !== 'ready' || mutationGuardRef.current.isRunning()) {
      return;
    }

    const validation = validateModerationDecisionDraft(
      loadState.report.status,
      decisionDraft,
      loadState.report.version,
    );
    if (!validation.value) {
      setDecisionErrors(validation.errors);
      return;
    }

    setDecisionErrors({});
    const payload = validation.value;
    const enforcementNote =
      payload.enforcementInstruction && payload.enforcementInstruction !== 'NONE'
        ? ` Enforcement instruction "${payload.enforcementInstruction}" will be recorded and dispatched via transactional outbox.`
        : ' No downstream enforcement action will be dispatched.';

    setPendingConfirm({
      kind: 'decision',
      payload,
      description: `Confirm ${payload.decision} decision on ${loadState.report.targetType} target "${loadState.report.targetId}" (v${loadState.report.version})?${enforcementNote} Terminal decisions cannot be undone.`,
    });
  };

  const evidenceEntries = useMemo(
    () => (loadState.status === 'ready' ? formatEvidenceEntries(loadState.report.evidenceSnapshot) : []),
    [loadState],
  );

  const selfModerationFlag =
    loadState.status === 'ready' &&
    isSelfModerationCandidate(loadState.report, session?.userId);

  return (
    <div className="dashboard-stack">
      <section className="wa-section-banner">
        <div className="wa-section-banner-copy">
          <div className="wa-section-kicker-row">
            <h1 className="wa-section-title">Moderation Case Review</h1>
            {loadState.status === 'ready' ? (
              <>
                <Badge tone={getReportStatusBadgeTone(loadState.report.status)}>
                  {loadState.report.status}
                </Badge>
                <Badge tone={getPriorityBadgeTone(loadState.report.priority)}>
                  {loadState.report.priority}
                </Badge>
              </>
            ) : null}
          </div>
          <p className="wa-section-subtitle">
            Inspect full report context, authorized content details, moderation timeline, and record
            optimistic-concurrency-safe decisions.
          </p>
        </div>

        <div className="page-actions-row">
          <Link to="/admin" className="btn btn-compact">
            &larr; Moderation Queue
          </Link>
          <button
            type="button"
            className="btn btn-compact"
            onClick={() => void loadReportAndHistory(historyPage)}
            disabled={loadState.status === 'loading' || isMutating}
          >
            Refresh
          </button>
        </div>
      </section>

      {loadState.status === 'loading' ? (
        <div className="wa-skeleton-stack" aria-busy="true" aria-label="Loading report details">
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
                {loadState.isAccessDenied ? 'HTTP 403 Denied' : 'Error'}
              </Badge>
            </div>
            <p className="notice-text">{loadState.message}</p>
            <div className="action-row">
              <button
                type="button"
                className="btn btn-compact btn-primary"
                onClick={() => void loadReportAndHistory(historyPage)}
              >
                Retry
              </button>
              <Link to="/admin" className="btn btn-compact">
                Return to Queue
              </Link>
            </div>
          </div>
        </Card>
      ) : null}

      {loadState.status === 'ready' ? (
        <>
          {actionError ? (
            <div className="alert alert-danger wa-banner-with-action" role="alert">
              <div>
                <strong>{actionError.title}:</strong> {actionError.message}
              </div>
              {actionError.status === 409 ? (
                <button
                  type="button"
                  className="btn btn-compact"
                  onClick={() => {
                    setActionError(null);
                    void loadReportAndHistory(0);
                  }}
                >
                  Reload Latest Report State
                </button>
              ) : null}
            </div>
          ) : null}

          {actionSuccess ? (
            <div className="alert alert-success" role="status">
              {actionSuccess}
            </div>
          ) : null}

          <article className="wa-receipt-card">
            <div className="wa-card-header-bar">
              <div className="wa-ledger-main">
                <Avatar label={loadState.report.reporterUserId} size="sm" kind="user" />
                <div className="wa-ledger-copy">
                  <h2 className="wa-receipt-title">
                    {loadState.report.category} · {loadState.report.targetType}
                  </h2>
                  <p className="wa-ledger-subline">
                    Case ID <code>{loadState.report.id}</code> · Submitted{' '}
                    {formatIsoDateTime(loadState.report.createdAt)} · Version v
                    {loadState.report.version}
                  </p>
                </div>
              </div>

              <div className="page-actions-row">
                {loadState.report.status === 'PENDING' ? (
                  <button
                    type="button"
                    className="btn btn-compact btn-primary"
                    disabled={isMutating || selfModerationFlag}
                    title={
                      selfModerationFlag
                        ? 'Self-moderation prohibited: you submitted or own this report.'
                        : undefined
                    }
                    onClick={handleClaimReport}
                  >
                    {isMutating ? 'Claiming...' : 'Claim for Review'}
                  </button>
                ) : null}
                {selfModerationFlag ? (
                  <Badge tone="warning">Self-Moderation Prohibited</Badge>
                ) : null}
              </div>
            </div>

            <dl className="meta-list">
              <div className="meta-row">
                <dt>Reporter</dt>
                <dd>{loadState.report.reporterUserId}</dd>
              </div>
              <div className="meta-row">
                <dt>Target ID</dt>
                <dd>{loadState.report.targetId}</dd>
              </div>
              <div className="meta-row">
                <dt>Target Owner</dt>
                <dd>{loadState.report.targetOwnerId ?? 'Not specified'}</dd>
              </div>
              <div className="meta-row">
                <dt>Assigned Moderator</dt>
                <dd>{loadState.report.assignedAdminId ?? 'Unassigned'}</dd>
              </div>
              <div className="meta-row">
                <dt>Resolved By</dt>
                <dd>{loadState.report.resolvedByAdminId ?? 'Pending decision'}</dd>
              </div>
              <div className="meta-row">
                <dt>Last Updated</dt>
                <dd>{formatIsoDateTime(loadState.report.updatedAt)}</dd>
              </div>
            </dl>

            <div className="report-reason-box">
              <h3>Report Description &amp; Reason</h3>
              <p>{loadState.report.reason}</p>
            </div>

            <div className="report-evidence-box">
              <h3>Reported Content Context &amp; Evidence Snapshot</h3>
              {evidenceEntries.length > 0 ? (
                <div className="wa-summary-chips" style={{ marginBottom: '0.75rem' }}>
                  {evidenceEntries.map((item) => (
                    <span key={item.key} className="wa-summary-chip">
                      {item.key}: <strong>{item.value}</strong>
                    </span>
                  ))}
                </div>
              ) : (
                <p className="detail-note">No point-in-time evidence snapshot recorded.</p>
              )}

              <div className="wa-receipt-actions">
                {loadState.report.targetType === 'MEDIA' &&
                !validateUuidInput(loadState.report.targetId, 'Media ID') ? (
                  <>
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={mediaPreview.status === 'loading'}
                      onClick={() => void handleLoadAuthorizedMediaPreview()}
                    >
                      {mediaPreview.status === 'loading'
                        ? 'Checking Media Access...'
                        : 'Load Authorized Media Preview'}
                    </button>
                    <Link
                      to={`/media/${encodeURIComponent(loadState.report.targetId)}`}
                      className="btn btn-compact"
                    >
                      Open Media Page
                    </Link>
                  </>
                ) : null}

                {loadState.report.targetType === 'EXPENSE' ? (
                  <Link
                    to={`/expenses/${encodeURIComponent(loadState.report.targetId)}`}
                    className="btn btn-compact"
                  >
                    Open Expense Page
                  </Link>
                ) : null}

                {loadState.report.targetType === 'GROUP' ? (
                  <Link
                    to={`/dashboard?groupId=${encodeURIComponent(loadState.report.targetId)}`}
                    className="btn btn-compact"
                  >
                    Open Group Workspace
                  </Link>
                ) : null}
              </div>

              {mediaPreview.status === 'ready' ? (
                <div className="wa-mod-media-preview">
                  {mediaPreview.previewUrl ? (
                    <img
                      src={mediaPreview.previewUrl}
                      alt={mediaPreview.media.caption ?? mediaPreview.media.originalFilename}
                      className="wa-upload-preview-thumb"
                    />
                  ) : null}
                  <div className="wa-upload-preview-copy">
                    <strong>{mediaPreview.media.originalFilename}</strong>
                    <span>
                      Status: {mediaPreview.media.status} / Scan: {mediaPreview.media.scanStatus} ·{' '}
                      {formatBytes(mediaPreview.media.sizeBytes)}
                    </span>
                    {mediaPreview.media.caption ? (
                      <span>Caption: {mediaPreview.media.caption}</span>
                    ) : null}
                  </div>
                </div>
              ) : null}

              {mediaPreview.status === 'unavailable' ? (
                <p className="detail-note" role="status">
                  Authorized preview unavailable: {mediaPreview.message}
                </p>
              ) : null}
            </div>
          </article>

          <div className="admin-workflows-grid">
            <Card title="Record Moderation Decision">
              {isReportTerminal(loadState.report.status) ? (
                <div className="notice" role="status">
                  <p className="notice-text">
                    Final decision already recorded (<strong>{loadState.report.status}</strong>).
                  </p>
                </div>
              ) : (
                <form className="stacked-form" onSubmit={handleDecisionSubmit} noValidate>
                  <fieldset className="fieldset-box">
                    <legend>
                      Decision Outcome <span aria-hidden="true">*</span>
                    </legend>
                    <div className="radio-group">
                      {MODERATION_DECISION_TYPES.map((type) => (
                        <label
                          key={type}
                          className={`radio-option ${decisionDraft.decision === type ? 'radio-option-active' : ''}`}
                        >
                          <input
                            type="radio"
                            name="moderationDecision"
                            value={type}
                            checked={decisionDraft.decision === type}
                            disabled={isMutating}
                            onChange={() => {
                              setDecisionDraft((prev) => ({
                                ...prev,
                                decision: type,
                                enforcementInstruction:
                                  type === 'DISMISS' ? 'NONE' : prev.enforcementInstruction,
                              }));
                              setDecisionErrors({});
                            }}
                          />
                          <span>
                            <strong>{type}</strong>
                            <small>
                              {type === 'APPROVE'
                                ? 'Validate report and transition to APPROVED.'
                                : 'Close report as DISMISSED (enforcement must be NONE).'}
                            </small>
                          </span>
                        </label>
                      ))}
                    </div>
                    {decisionErrors.decision ? (
                      <span className="field-error" role="alert">
                        {decisionErrors.decision}
                      </span>
                    ) : null}
                  </fieldset>

                  <div className="field-group">
                    <label htmlFor={enforcementSelectId}>Enforcement Instruction</label>
                    <select
                      id={enforcementSelectId}
                      value={decisionDraft.enforcementInstruction}
                      disabled={isMutating || decisionDraft.decision === 'DISMISS'}
                      aria-invalid={decisionErrors.enforcementInstruction ? 'true' : undefined}
                      onChange={(event) =>
                        setDecisionDraft((prev) => ({
                          ...prev,
                          enforcementInstruction: event.target
                            .value as ModerationDecisionDraft['enforcementInstruction'],
                        }))
                      }
                    >
                      {ENFORCEMENT_INSTRUCTIONS.map((instruction) => (
                        <option
                          key={instruction}
                          value={instruction}
                          disabled={decisionDraft.decision === 'DISMISS' && instruction !== 'NONE'}
                        >
                          {instruction}
                        </option>
                      ))}
                    </select>
                    {decisionErrors.enforcementInstruction ? (
                      <span className="field-error" role="alert">
                        {decisionErrors.enforcementInstruction}
                      </span>
                    ) : (
                      <span className="field-help">
                        {decisionDraft.decision === 'DISMISS'
                          ? 'DISMISS decisions require NONE.'
                          : 'Select NONE or a downstream enforcement instruction.'}
                      </span>
                    )}
                  </div>

                  <div className="field-group">
                    <label htmlFor={decisionReasonId}>
                      Decision Reason <span aria-hidden="true">*</span>
                    </label>
                    <input
                      id={decisionReasonId}
                      type="text"
                      maxLength={MAX_DECISION_REASON_LENGTH}
                      value={decisionDraft.reason}
                      disabled={isMutating}
                      placeholder="Concise moderation decision summary (3 to 255 chars)"
                      aria-invalid={decisionErrors.reason ? 'true' : undefined}
                      onChange={(event) => {
                        setDecisionDraft((prev) => ({ ...prev, reason: event.target.value }));
                        if (decisionErrors.reason) {
                          setDecisionErrors((prev) => {
                            const next = { ...prev };
                            delete next.reason;
                            return next;
                          });
                        }
                      }}
                    />
                    {decisionErrors.reason ? (
                      <span className="field-error" role="alert">
                        {decisionErrors.reason}
                      </span>
                    ) : null}
                  </div>

                  <div className="field-group">
                    <label htmlFor={decisionRationaleId}>Internal Rationale (optional)</label>
                    <textarea
                      id={decisionRationaleId}
                      rows={2}
                      maxLength={MAX_DECISION_RATIONALE_LENGTH}
                      value={decisionDraft.rationale}
                      disabled={isMutating}
                      placeholder="Detailed internal investigation notes (max 2000 chars)"
                      aria-invalid={decisionErrors.rationale ? 'true' : undefined}
                      onChange={(event) =>
                        setDecisionDraft((prev) => ({ ...prev, rationale: event.target.value }))
                      }
                    />
                    {decisionErrors.rationale ? (
                      <span className="field-error" role="alert">
                        {decisionErrors.rationale}
                      </span>
                    ) : null}
                  </div>

                  <div className="form-actions">
                    <button
                      type="submit"
                      className="btn btn-primary"
                      disabled={isMutating || selfModerationFlag}
                    >
                      {isMutating ? 'Recording Decision...' : 'Review & Record Decision'}
                    </button>
                  </div>
                </form>
              )}
            </Card>

            <Card title="Manual Status Transition">
              {getAllowedNextStatuses(loadState.report.status).length === 0 ? (
                <div className="notice" role="status">
                  <p className="notice-text">
                    Report is in terminal status <strong>{loadState.report.status}</strong>. No
                    further status transitions are permitted.
                  </p>
                </div>
              ) : (
                <form className="stacked-form" onSubmit={handleStatusSubmit} noValidate>
                  <div className="field-group">
                    <label htmlFor={statusSelectId}>
                      Target Status <span aria-hidden="true">*</span>
                    </label>
                    <select
                      id={statusSelectId}
                      value={statusDraft.targetStatus}
                      disabled={isMutating}
                      aria-invalid={statusErrors.targetStatus ? 'true' : undefined}
                      aria-describedby={
                        statusErrors.targetStatus ? `${statusSelectId}-error` : undefined
                      }
                      onChange={(event) => {
                        setStatusDraft((prev) => ({
                          ...prev,
                          targetStatus: event.target.value as UpdateStatusDraft['targetStatus'],
                        }));
                        setStatusErrors({});
                      }}
                    >
                      <option value="">Select next status...</option>
                      {getAllowedNextStatuses(loadState.report.status).map((nextStatus) => (
                        <option key={nextStatus} value={nextStatus}>
                          {nextStatus}
                        </option>
                      ))}
                    </select>
                    {statusErrors.targetStatus ? (
                      <span id={`${statusSelectId}-error`} className="field-error" role="alert">
                        {statusErrors.targetStatus}
                      </span>
                    ) : null}
                  </div>

                  <div className="field-group">
                    <label htmlFor={statusReasonId}>
                      Transition Reason{' '}
                      {statusDraft.targetStatus && statusRequiresReason(statusDraft.targetStatus) ? (
                        <span aria-hidden="true">*</span>
                      ) : (
                        '(optional for UNDER_REVIEW)'
                      )}
                    </label>
                    <textarea
                      id={statusReasonId}
                      rows={2}
                      maxLength={MAX_STATUS_REASON_LENGTH}
                      value={statusDraft.reason}
                      disabled={isMutating}
                      placeholder="Concise reason (required for PENDING, APPROVED, DISMISSED)"
                      aria-invalid={statusErrors.reason ? 'true' : undefined}
                      aria-describedby={statusErrors.reason ? `${statusReasonId}-error` : undefined}
                      onChange={(event) => {
                        setStatusDraft((prev) => ({ ...prev, reason: event.target.value }));
                        if (statusErrors.reason) {
                          setStatusErrors((prev) => {
                            const next = { ...prev };
                            delete next.reason;
                            return next;
                          });
                        }
                      }}
                    />
                    {statusErrors.reason ? (
                      <span id={`${statusReasonId}-error`} className="field-error" role="alert">
                        {statusErrors.reason}
                      </span>
                    ) : null}
                  </div>

                  <div className="form-actions">
                    <button type="submit" className="btn" disabled={isMutating || selfModerationFlag}>
                      {isMutating ? 'Updating...' : 'Update Status'}
                    </button>
                  </div>
                </form>
              )}
            </Card>
          </div>

          <Card>
            <div className="wa-card-header-bar">
              <div>
                <h2 className="card-title">
                  Moderation History ({loadState.history.totalElements})
                </h2>
                <p className="detail-note">
                  Chronological immutable log of moderator claims, releases, and final decisions.
                </p>
              </div>
              <Badge tone="info">
                Page {loadState.history.page + 1} of {Math.max(1, loadState.history.totalPages)}
              </Badge>
            </div>

            {loadState.history.content.length === 0 ? (
              <div className="empty-state" role="status">
                <Badge tone="info">Empty</Badge>
                <h3 className="empty-state-title">No moderation actions recorded yet</h3>
                <p className="empty-state-text">
                  Claiming this report or recording a decision will appear in this timeline.
                </p>
              </div>
            ) : (
              <>
                <ol className="wa-ledger-list" aria-label="Moderation action history">
                  {loadState.history.content.map((action) => (
                    <li key={action.id} className="wa-ledger-row wa-mod-history-row">
                      <div className="wa-ledger-main">
                        <Avatar label={action.adminId} size="sm" kind="user" />
                        <div className="wa-ledger-copy">
                          <div className="wa-ledger-title-line">
                            <strong className="cell-primary">
                              {formatModerationActionLabel(action.actionType)}
                            </strong>
                            <Badge tone="info">
                              {action.previousStatus} &rarr; {action.newStatus}
                            </Badge>
                            <Badge tone={getEnforcementBadgeTone(action.enforcementInstruction)}>
                              {action.enforcementInstruction}
                            </Badge>
                          </div>
                          <p className="wa-ledger-subline">
                            By <strong>{action.adminId}</strong> ·{' '}
                            {formatIsoDateTime(action.createdAt)}
                          </p>
                          <p className="wa-mod-history-reason">{action.reason}</p>
                          {action.rationale ? (
                            <p className="wa-mod-history-rationale">{action.rationale}</p>
                          ) : null}
                        </div>
                      </div>
                    </li>
                  ))}
                </ol>

                {loadState.history.totalPages > 1 ? (
                  <div className="pagination-bar">
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={loadState.history.first}
                      onClick={() => setHistoryPage((prev) => Math.max(0, prev - 1))}
                    >
                      Previous Page
                    </button>
                    <span className="cell-mono">
                      Page {loadState.history.page + 1} / {loadState.history.totalPages}
                    </span>
                    <button
                      type="button"
                      className="btn btn-compact"
                      disabled={loadState.history.last}
                      onClick={() => setHistoryPage((prev) => prev + 1)}
                    >
                      Next Page
                    </button>
                  </div>
                ) : null}
              </>
            )}
          </Card>

          <ConfirmDialog
            open={pendingConfirm !== null}
            title={
              pendingConfirm?.kind === 'decision'
                ? 'Confirm Moderation Decision'
                : 'Confirm Terminal Status Transition'
            }
            description={pendingConfirm?.description ?? ''}
            confirmLabel={
              pendingConfirm?.kind === 'decision' ? 'Record Decision' : 'Confirm Transition'
            }
            cancelLabel="Review Again"
            isSubmitting={isMutating}
            onConfirm={() => {
              if (!pendingConfirm) {
                return;
              }
              if (pendingConfirm.kind === 'decision') {
                void executeDecisionMutation(pendingConfirm.payload);
              } else {
                void executeStatusMutation(pendingConfirm.payload);
              }
            }}
            onCancel={() => setPendingConfirm(null)}
          />
        </>
      ) : null}
    </div>
  );
}
