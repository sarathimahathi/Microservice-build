import assert from 'node:assert/strict';
import test from 'node:test';
import {
  computeLiveSplitPreview,
  filterAndSortExpenses,
  filterAndSortSettlements,
  formatCurrencyAmount,
  formatHumanBalance,
  formatSignedCurrencyDelta,
  summarizeExpenseList,
} from '../src/features/expenses/expenseUiModel';
import type { ExpenseResponse, SettlementResponse } from '../src/types/expense';

const GROUP_ID = '11111111-1111-4111-8111-111111111111';

test('filterAndSortExpenses filters by query/status and sorts newest first', () => {
  const items: ExpenseResponse[] = [
    {
      id: 'e-old',
      groupId: GROUP_ID,
      payerUserId: 'dev-user-alice',
      description: 'Breakfast cafe',
      amountMinor: 1200,
      effectiveAmountMinor: 1200,
      currency: 'USD',
      status: 'ACTIVE',
      createdAt: '2026-12-25T09:00:00.000Z',
    },
    {
      id: 'e-new',
      groupId: GROUP_ID,
      payerUserId: 'dev-user-bob',
      description: 'Harbor dinner',
      amountMinor: 4000,
      effectiveAmountMinor: 4500,
      currency: 'USD',
      status: 'ACTIVE',
      createdAt: '2026-12-26T18:00:00.000Z',
    },
    {
      id: 'e-cancel',
      groupId: GROUP_ID,
      payerUserId: 'dev-user-alice',
      description: 'Duplicate cab',
      amountMinor: 900,
      effectiveAmountMinor: 900,
      currency: 'INR',
      status: 'CANCELLED',
      createdAt: '2026-12-26T20:00:00.000Z',
    },
  ];

  const all = filterAndSortExpenses(items, {});
  assert.deepEqual(
    all.map((e) => e.id),
    ['e-cancel', 'e-new', 'e-old'],
  );

  const activeBob = filterAndSortExpenses(items, { query: 'bob', status: 'ACTIVE' });
  assert.deepEqual(
    activeBob.map((e) => e.id),
    ['e-new'],
  );

  const cancelled = filterAndSortExpenses(items, { status: 'CANCELLED' });
  assert.deepEqual(
    cancelled.map((e) => e.id),
    ['e-cancel'],
  );
});

test('summarizeExpenseList separates multi-currency totals without mixing currencies', () => {
  const summary = summarizeExpenseList([
    {
      id: 'e-1',
      groupId: GROUP_ID,
      payerUserId: 'a',
      description: 'USD lunch',
      amountMinor: 2000,
      effectiveAmountMinor: 2500,
      currency: 'USD',
      status: 'ACTIVE',
      createdAt: '2026-12-26T10:00:00.000Z',
    },
    {
      id: 'e-2',
      groupId: GROUP_ID,
      payerUserId: 'b',
      description: 'INR auto',
      amountMinor: 5000,
      effectiveAmountMinor: 5000,
      currency: 'INR',
      status: 'ACTIVE',
      createdAt: '2026-12-26T11:00:00.000Z',
    },
    {
      id: 'e-3',
      groupId: GROUP_ID,
      payerUserId: 'a',
      description: 'Cancelled hotel',
      amountMinor: 9900,
      effectiveAmountMinor: 9900,
      currency: 'USD',
      status: 'CANCELLED',
      createdAt: '2026-12-26T12:00:00.000Z',
    },
  ]);

  assert.equal(summary.activeCount, 2);
  assert.equal(summary.cancelledCount, 1);
  assert.deepEqual(summary.activeTotalsByCurrency, [
    { currency: 'INR', totalMinor: 5000, count: 1 },
    { currency: 'USD', totalMinor: 2500, count: 1 },
  ]);
});

test('computeLiveSplitPreview computes EQUAL, CUSTOM, and PERCENTAGE previews cleanly', () => {
  const eq = computeLiveSplitPreview({
    payerUserId: 'dev-user-alice',
    description: 'Dinner',
    amountMinor: '101',
    currency: 'USD',
    splitType: 'EQUAL',
    shares: [
      { id: '1', userId: 'dev-user-alice', shareMinor: '', percentageBasisPoints: '' },
      { id: '2', userId: 'dev-user-bob', shareMinor: '', percentageBasisPoints: '' },
    ],
  });
  assert.equal(eq.isBalanced, true);
  assert.deepEqual(eq.perParticipantMinor, [51, 50]);

  const customBalanced = computeLiveSplitPreview({
    payerUserId: 'dev-user-alice',
    description: 'Groceries',
    amountMinor: '1000',
    currency: 'USD',
    splitType: 'CUSTOM',
    shares: [
      { id: '1', userId: 'dev-user-alice', shareMinor: '600', percentageBasisPoints: '' },
      { id: '2', userId: 'dev-user-bob', shareMinor: '400', percentageBasisPoints: '' },
    ],
  });
  assert.equal(customBalanced.isBalanced, true);

  const pctUnbalanced = computeLiveSplitPreview({
    payerUserId: 'dev-user-alice',
    description: 'Taxi',
    amountMinor: '2000',
    currency: 'USD',
    splitType: 'PERCENTAGE',
    shares: [
      { id: '1', userId: 'dev-user-alice', shareMinor: '', percentageBasisPoints: '6000' },
      { id: '2', userId: 'dev-user-bob', shareMinor: '', percentageBasisPoints: '3000' },
    ],
  });
  assert.equal(pctUnbalanced.isBalanced, false);
  assert.deepEqual(pctUnbalanced.perParticipantMinor, [1200, 600]);
});

test('formatHumanBalance, formatCurrencyAmount, and filterAndSortSettlements behave clearly', () => {
  const creditor = formatHumanBalance({
    userId: 'dev-user-alice',
    currency: 'USD',
    netBalanceMinor: 1550,
  });
  assert.equal(creditor.direction, 'gets-back');
  assert.equal(creditor.summaryText, 'Gets back USD 15.50');

  const debtor = formatHumanBalance({
    userId: 'dev-user-bob',
    currency: 'USD',
    netBalanceMinor: -1550,
  });
  assert.equal(debtor.direction, 'owes');
  assert.equal(debtor.summaryText, 'Owes USD 15.50');

  assert.equal(formatCurrencyAmount(4200, 'usd'), 'USD 42.00');
  assert.equal(formatSignedCurrencyDelta(500, 'usd'), '+USD 5.00');
  assert.equal(formatSignedCurrencyDelta(-500, 'usd'), '-USD 5.00');

  const settlements: SettlementResponse[] = [
    {
      id: 's1',
      groupId: GROUP_ID,
      fromUserId: 'dev-user-bob',
      toUserId: 'dev-user-alice',
      amountMinor: 500,
      currency: 'USD',
      status: 'CANCELLED',
      createdAt: '2026-12-26T09:00:00.000Z',
    },
    {
      id: 's2',
      groupId: GROUP_ID,
      fromUserId: 'dev-user-bob',
      toUserId: 'dev-user-alice',
      amountMinor: 1500,
      currency: 'USD',
      status: 'RECORDED',
      createdAt: '2026-12-26T12:00:00.000Z',
    },
  ];
  assert.deepEqual(
    filterAndSortSettlements(settlements, 'RECORDED').map((s) => s.id),
    ['s2'],
  );
  assert.deepEqual(
    filterAndSortSettlements(settlements, 'ALL').map((s) => s.id),
    ['s2', 's1'],
  );
});
