import assert from 'node:assert/strict';
import test from 'node:test';
import {
  describeApiError,
  validateCreateAdjustmentDraft,
  validateCreateExpenseDraft,
  validateCreateSettlementDraft,
  validateGroupId,
} from '../src/features/expenses/expenseValidation';
import { createIdempotentSubmissionController } from '../src/features/expenses/idempotentSubmission';
import { ApiClientError } from '../src/types/api';

test('validateGroupId enforces non-blank and 100-char limit without default invention', () => {
  assert.equal(validateGroupId('   '), 'Group ID is required.');
  assert.equal(validateGroupId('a'.repeat(101)), 'Group ID must not exceed 100 characters.');
  assert.equal(validateGroupId('group-101'), null);
});

test('validateCreateExpenseDraft enforces EQUAL, CUSTOM, PERCENTAGE and unique participants', () => {
  const equalRes = validateCreateExpenseDraft('group-1', {
    payerUserId: 'user-1',
    description: 'Team Lunch',
    amountMinor: '2500',
    currency: 'inr',
    splitType: 'EQUAL',
    shares: [
      { id: '1', userId: 'user-1', shareMinor: '', percentageBasisPoints: '' },
      { id: '2', userId: 'user-2', shareMinor: '', percentageBasisPoints: '' },
    ],
  });
  assert.equal(Object.keys(equalRes.errors).length, 0);
  assert.equal(equalRes.value?.currency, 'INR');
  assert.equal(equalRes.value?.amountMinor, 2500);

  const badCustom = validateCreateExpenseDraft('group-1', {
    payerUserId: 'user-1',
    description: 'Custom split',
    amountMinor: '1000',
    currency: 'USD',
    splitType: 'CUSTOM',
    shares: [
      { id: '1', userId: 'user-1', shareMinor: '400', percentageBasisPoints: '' },
      { id: '2', userId: 'user-2', shareMinor: '500', percentageBasisPoints: '' },
    ],
  });
  assert.equal(badCustom.value, undefined);
  assert.equal(
    badCustom.errors.shares,
    'Custom shares sum (900) must equal total amount (1000).',
  );

  const badPct = validateCreateExpenseDraft('group-1', {
    payerUserId: 'user-1',
    description: 'Percent split',
    amountMinor: '1000',
    currency: 'USD',
    splitType: 'PERCENTAGE',
    shares: [
      { id: '1', userId: 'user-1', shareMinor: '', percentageBasisPoints: '6000' },
      { id: '2', userId: 'user-2', shareMinor: '', percentageBasisPoints: '3000' },
    ],
  });
  assert.equal(badPct.value, undefined);
  assert.equal(
    badPct.errors.shares,
    'Percentage basis points sum (9000) must equal 10000 (100.00%).',
  );

  const duplicateUsers = validateCreateExpenseDraft('group-1', {
    payerUserId: 'user-1',
    description: 'Dupes',
    amountMinor: '1000',
    currency: 'INR',
    splitType: 'EQUAL',
    shares: [
      { id: '1', userId: 'user-1', shareMinor: '', percentageBasisPoints: '' },
      { id: '2', userId: 'user-1', shareMinor: '', percentageBasisPoints: '' },
    ],
  });
  assert.equal(duplicateUsers.errors['shares.1.userId'], 'Duplicate participant user ID.');
});

test('validateCreateAdjustmentDraft enforces ACTIVE status, non-zero delta, and share delta balance', () => {
  const cancelledRes = validateCreateAdjustmentDraft(
    {
      reason: 'Correction',
      createdBy: 'user-1',
      amountDeltaMinor: '500',
      shares: [{ id: '1', userId: 'user-1', shareDeltaMinor: '500' }],
    },
    'CANCELLED',
  );
  assert.equal(cancelledRes.errors.form, 'Only ACTIVE expenses can be adjusted.');

  const mismatchRes = validateCreateAdjustmentDraft(
    {
      reason: 'Correction',
      createdBy: 'user-1',
      amountDeltaMinor: '500',
      shares: [{ id: '1', userId: 'user-1', shareDeltaMinor: '300' }],
    },
    'ACTIVE',
  );
  assert.equal(
    mismatchRes.errors.shares,
    'Participant share delta sum (300) must equal adjustment delta (500).',
  );
});

test('validateCreateSettlementDraft rejects same sender/receiver and invalid amounts', () => {
  const sameParty = validateCreateSettlementDraft('group-1', {
    fromUserId: 'user-1',
    toUserId: 'user-1',
    amountMinor: '0',
    currency: 'IN',
  });
  assert.equal(sameParty.errors.toUserId, 'Sender and receiver user IDs must be different.');
  assert.equal(
    sameParty.errors.amountMinor,
    'Settlement amount (minor units) must be a positive whole number.',
  );
  assert.equal(
    sameParty.errors.currency,
    'Currency must be a 3-letter ISO code (e.g., INR or USD).',
  );
});

test('idempotentSubmissionController prevents concurrent duplicate submits and reuses Idempotency-Key across retries', async () => {
  const controller = createIdempotentSubmissionController('exp');
  const seenKeys: string[] = [];

  let releaseFirst!: () => void;
  const firstGate = new Promise<void>((resolve) => {
    releaseFirst = resolve;
  });

  // First in-flight request fails after gate opens; second concurrent call must be skipped.
  const firstPromise = controller.run(async (key) => {
    seenKeys.push(key);
    await firstGate;
    throw new ApiClientError('Group Service unavailable', 503);
  });

  const duplicateConcurrent = await controller.run(async (key) => {
    seenKeys.push(key);
    return 'should-not-run';
  });
  assert.equal(duplicateConcurrent.skipped, true);
  assert.equal(seenKeys.length, 1);

  releaseFirst();
  await assert.rejects(
    () => firstPromise,
    (err: unknown) => err instanceof ApiClientError && err.status === 503,
  );

  // Retry of the same failed submission must reuse the exact same Idempotency-Key.
  const retryOutcome = await controller.run(async (key) => {
    seenKeys.push(key);
    return 'created-ok';
  });
  assert.equal(retryOutcome.skipped, false);
  assert.equal(retryOutcome.result, 'created-ok');
  assert.equal(seenKeys.length, 2);
  assert.equal(seenKeys[0], seenKeys[1]);

  // Next logical submission after confirmed success generates a fresh Idempotency-Key.
  await controller.run(async (key) => {
    seenKeys.push(key);
    return 'second-ok';
  });
  assert.equal(seenKeys.length, 3);
  assert.equal(seenKeys[2] !== seenKeys[0], true);
});

test('describeApiError maps 401 and 503 boundary responses honestly', () => {
  const err401 = describeApiError(new ApiClientError('Unauthorized', 401));
  assert.equal(err401.isBoundaryUnavailable, true);
  assert.equal(err401.title, 'Authentication Required (HTTP 401)');

  const err503 = describeApiError(new ApiClientError('Group Service unavailable', 503));
  assert.equal(err503.isBoundaryUnavailable, true);
  assert.equal(err503.title, 'Group Authorization Unavailable (HTTP 503)');
});
