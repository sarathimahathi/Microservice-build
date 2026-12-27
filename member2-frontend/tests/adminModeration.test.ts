import assert from 'node:assert/strict';
import test from 'node:test';
import {
  createSingleFlightGuard,
  describeAdminApiError,
  formatAdminJsonBlock,
  getAllowedNextStatuses,
  MAX_EVIDENCE_ENTRIES,
  statusRequiresReason,
  validateAdminUuid,
  validateAuditLogsFilterDraft,
  validateCreateReportDraft,
  validateModerationDecisionDraft,
  validateReportsFilterDraft,
  validateUpdateStatusDraft,
} from '../src/features/admin/adminValidation';
import { createAdminApi } from '../src/services/api/adminApi';
import { ApiClientError } from '../src/types/api';

test('validateCreateReportDraft enforces CreateReportRequest field limits and evidenceSnapshot scalars', () => {
  const missingFields = validateCreateReportDraft({
    targetType: '',
    targetId: '   ',
    targetOwnerId: 'o'.repeat(65),
    category: '',
    reason: 'abcd',
    evidenceEntries: [{ id: '1', key: '   ', value: 'some-value' }],
  });

  assert.equal(missingFields.value, undefined);
  assert.equal(missingFields.errors.targetType, 'Target type is required.');
  assert.equal(missingFields.errors.targetId, 'Target ID is required.');
  assert.equal(
    missingFields.errors.targetOwnerId,
    'Target owner ID must not exceed 64 characters.',
  );
  assert.equal(missingFields.errors.category, 'Report category is required.');
  assert.equal(missingFields.errors.reason, 'Reason must be between 5 and 2000 characters.');
  assert.equal(
    missingFields.errors['evidence.0.key'],
    'Evidence key is required when value is provided.',
  );

  const tooManyEntries = Array.from({ length: MAX_EVIDENCE_ENTRIES + 1 }, (_, i) => ({
    id: `${i}`,
    key: `k${i}`,
    value: '1',
  }));
  const overLimit = validateCreateReportDraft({
    targetType: 'MEDIA',
    targetId: 'media-1',
    targetOwnerId: '',
    category: 'INAPPROPRIATE_CONTENT',
    reason: 'Inappropriate media uploaded to shared group album.',
    evidenceEntries: tooManyEntries,
  });
  assert.equal(
    overLimit.errors.evidenceSnapshot,
    'Evidence snapshot must not contain more than 20 entries.',
  );

  const valid = validateCreateReportDraft({
    targetType: 'EXPENSE',
    targetId: 'exp-9001',
    targetOwnerId: 'user-202',
    category: 'FRAUD',
    reason: 'Duplicate receipt submitted twice for reimbursement.',
    evidenceEntries: [
      { id: '1', key: 'amountMinor', value: '2500' },
      { id: '2', key: 'confirmed', value: 'true' },
      { id: '3', key: 'receipt', value: 'RCP-55' },
    ],
  });
  assert.deepEqual(valid.errors, {});
  assert.deepEqual(valid.value, {
    targetType: 'EXPENSE',
    targetId: 'exp-9001',
    targetOwnerId: 'user-202',
    category: 'FRAUD',
    reason: 'Duplicate receipt submitted twice for reimbursement.',
    evidenceSnapshot: {
      amountMinor: 2500,
      confirmed: true,
      receipt: 'RCP-55',
    },
  });
});

test('validateModerationDecisionDraft and validateUpdateStatusDraft enforce state machine and DISMISS rules', () => {
  assert.deepEqual(getAllowedNextStatuses('PENDING'), ['UNDER_REVIEW', 'APPROVED', 'DISMISSED']);
  assert.deepEqual(getAllowedNextStatuses('UNDER_REVIEW'), ['PENDING', 'APPROVED', 'DISMISSED']);
  assert.deepEqual(getAllowedNextStatuses('APPROVED'), []);
  assert.deepEqual(getAllowedNextStatuses('DISMISSED'), []);

  assert.equal(statusRequiresReason('UNDER_REVIEW'), false);
  assert.equal(statusRequiresReason('PENDING'), true);
  assert.equal(statusRequiresReason('APPROVED'), true);

  const releaseMissingReason = validateUpdateStatusDraft(
    'UNDER_REVIEW',
    { targetStatus: 'PENDING', reason: '   ' },
    2,
  );
  assert.equal(
    releaseMissingReason.errors.reason,
    'Reason is required when transitioning to PENDING.',
  );

  const validClaim = validateUpdateStatusDraft(
    'PENDING',
    { targetStatus: 'UNDER_REVIEW', reason: '' },
    0,
  );
  assert.deepEqual(validClaim.value, {
    targetStatus: 'UNDER_REVIEW',
    reason: null,
    expectedVersion: 0,
  });

  const invalidDismissEnforcement = validateModerationDecisionDraft(
    'UNDER_REVIEW',
    {
      decision: 'DISMISS',
      reason: 'Insufficient policy violation evidence',
      rationale: '',
      enforcementInstruction: 'CONTENT_REMOVAL_REQUESTED',
    },
    1,
  );
  assert.equal(
    invalidDismissEnforcement.errors.enforcementInstruction,
    'Enforcement instruction must be NONE when dismissing a report.',
  );

  const terminalReject = validateModerationDecisionDraft(
    'APPROVED',
    {
      decision: 'DISMISS',
      reason: 'Re-evaluating',
      rationale: '',
      enforcementInstruction: 'NONE',
    },
    3,
  );
  assert.equal(terminalReject.errors.decision, 'Report is already resolved (APPROVED).');

  const validApprove = validateModerationDecisionDraft(
    'UNDER_REVIEW',
    {
      decision: 'APPROVE',
      reason: 'Verified policy violation on media asset',
      rationale: 'Matches group moderator review guidelines.',
      enforcementInstruction: 'CONTENT_REMOVAL_REQUESTED',
    },
    1,
  );
  assert.deepEqual(validApprove.value, {
    decision: 'APPROVE',
    reason: 'Verified policy violation on media asset',
    rationale: 'Matches group moderator review guidelines.',
    enforcementInstruction: 'CONTENT_REMOVAL_REQUESTED',
    expectedVersion: 1,
  });
});

test('createSingleFlightGuard prevents concurrent duplicate moderation or report submissions', async () => {
  const guard = createSingleFlightGuard();
  let calls = 0;
  let release!: () => void;
  const barrier = new Promise<void>((resolve) => {
    release = resolve;
  });

  const firstRun = guard.run(async () => {
    calls += 1;
    await barrier;
    return 'committed';
  });
  assert.equal(guard.isRunning(), true);

  const duplicateAttempt = await guard.run(async () => {
    calls += 1;
    return 'duplicate';
  });
  assert.deepEqual(duplicateAttempt, { executed: false });

  release();
  const firstResult = await firstRun;
  assert.deepEqual(firstResult, { executed: true, result: 'committed' });
  assert.equal(guard.isRunning(), false);
  assert.equal(calls, 1);
});

test('validateReportsFilterDraft, validateAuditLogsFilterDraft, and formatAdminJsonBlock handle optional state safely', () => {
  const badRange = validateReportsFilterDraft(
    {
      status: 'PENDING',
      category: '',
      priority: '',
      targetType: '',
      targetId: '',
      assignedAdminId: '',
      createdFrom: '2026-12-25T15:00',
      createdTo: '2026-12-25T14:00',
      sortBy: 'createdAt',
      direction: 'DESC',
    },
    0,
  );
  assert.equal(
    badRange.errors.createdTo,
    'Created To must not be earlier than Created From.',
  );

  const badAuditUuid = validateAuditLogsFilterDraft(
    {
      actorId: 'admin-1',
      eventType: '',
      entityType: 'REPORT',
      entityId: 'not-a-uuid',
      createdFrom: '',
      createdTo: '',
    },
    0,
  );
  assert.equal(badAuditUuid.errors.entityId, 'Entity ID must be a valid UUID.');
  assert.equal(validateAdminUuid('11111111-1111-4111-8111-000000000001'), null);

  assert.equal(formatAdminJsonBlock(null), null);
  assert.equal(formatAdminJsonBlock({}), null);
  assert.equal(formatAdminJsonBlock({ status: 'APPROVED' }), '{\n  "status": "APPROVED"\n}');
});

test('describeAdminApiError handles 401, 403 ADMIN-only audit restriction, 404, 409, and network errors honestly', () => {
  const unauth = describeAdminApiError(new ApiClientError('Unauthorized', 401), 'moderation');
  assert.equal(unauth.title, 'Authentication Required (HTTP 401)');
  assert.equal(unauth.isBoundaryUnavailable, true);
  assert.equal(unauth.isAccessDenied, false);

  const auditForbidden = describeAdminApiError(new ApiClientError('', 403), 'audit');
  assert.equal(auditForbidden.title, 'ADMIN Role Required for Audit Logs (HTTP 403)');
  assert.equal(auditForbidden.isAccessDenied, true);

  const reportNotFound = describeAdminApiError(new ApiClientError('Missing report', 404));
  assert.equal(reportNotFound.title, 'Report Not Found (HTTP 404)');

  const conflict = describeAdminApiError(new ApiClientError('Version mismatch', 409));
  assert.equal(conflict.title, 'Conflict or Invalid State Transition (HTTP 409)');

  const network = describeAdminApiError(
    new ApiClientError('Unable to reach APISIX gateway.', 0, { kind: 'network' }),
  );
  assert.equal(network.title, 'Gateway Network Error');
  assert.equal(network.message, 'Unable to reach APISIX gateway.');
});

test('createAdminApi surfaces 403 access-denied on audit logs and routes endpoints accurately without mock data', async () => {
  const calledPaths: string[] = [];
  const api = createAdminApi(async <T>(path: string) => {
    calledPaths.push(path);
    if (path.startsWith('/api/v1/admin/audit-logs')) {
      throw new ApiClientError('Requires ADMIN role', 403);
    }
    return {
      content: [],
      page: 0,
      size: 20,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
    } as T;
  });

  const emptyQueue = await api.listPendingReports({ page: 0, size: 20 });
  assert.equal(emptyQueue.content.length, 0);
  assert.equal(emptyQueue.totalElements, 0);
  assert.equal(calledPaths[0], '/api/v1/admin/reports/pending?page=0&size=20');

  await assert.rejects(
    () => api.listAuditLogs({ page: 0, size: 20 }),
    (err: unknown) => err instanceof ApiClientError && err.status === 403,
  );
});
