import assert from 'node:assert/strict';
import test from 'node:test';
import { buildGroupActivityTimeline } from '../src/features/dashboard/groupActivityTimeline';
import type { ExpenseResponse, SettlementResponse } from '../src/types/expense';
import type { MediaGalleryItemResponse } from '../src/types/media';

const GROUP_ID = '11111111-1111-4111-8111-111111111111';
const NOW = new Date('2026-12-26T15:30:00.000Z');

test('buildGroupActivityTimeline merges, deduplicates, sorts chronologically, and groups by calendar day', () => {
  const expenses: ExpenseResponse[] = [
    {
      id: 'exp-2',
      groupId: GROUP_ID,
      payerUserId: 'dev-user-bob',
      description: 'Groceries run',
      amountMinor: 5000,
      effectiveAmountMinor: 4200,
      currency: 'USD',
      status: 'ACTIVE',
      createdAt: '2026-12-26T12:15:00.000Z',
    },
    {
      id: 'exp-1',
      groupId: GROUP_ID,
      payerUserId: 'dev-user-alice',
      description: 'Cancelled taxi',
      amountMinor: 1800,
      effectiveAmountMinor: 1800,
      currency: 'USD',
      status: 'CANCELLED',
      createdAt: '2026-12-25T10:00:00.000Z',
    },
    {
      id: 'exp-2',
      groupId: GROUP_ID,
      payerUserId: 'dev-user-bob',
      description: 'Groceries run duplicate',
      amountMinor: 5000,
      effectiveAmountMinor: 4200,
      currency: 'USD',
      status: 'ACTIVE',
      createdAt: '2026-12-26T12:15:00.000Z',
    },
  ];

  const settlements: SettlementResponse[] = [
    {
      id: 'set-1',
      groupId: GROUP_ID,
      fromUserId: 'dev-user-bob',
      toUserId: 'dev-user-alice',
      amountMinor: 2100,
      currency: 'USD',
      status: 'RECORDED',
      createdAt: '2026-12-26T13:00:00.000Z',
    },
    {
      id: 'set-1',
      groupId: GROUP_ID,
      fromUserId: 'dev-user-bob',
      toUserId: 'dev-user-alice',
      amountMinor: 2100,
      currency: 'USD',
      status: 'RECORDED',
      createdAt: '2026-12-26T13:00:00.000Z',
    },
  ];

  const media: MediaGalleryItemResponse[] = [
    {
      mediaAssetId: 'med-1',
      groupId: GROUP_ID,
      uploadedBy: 'dev-user-alice',
      originalFilename: 'receipt.png',
      contentType: 'image/png',
      sizeBytes: 2048,
      width: 640,
      height: 480,
      caption: 'Grocery receipt',
      createdAt: '2026-12-26T12:30:00.000Z',
      availableThumbnailVariants: ['SMALL'],
    },
    {
      mediaAssetId: 'med-1',
      groupId: GROUP_ID,
      uploadedBy: 'dev-user-alice',
      originalFilename: 'receipt.png',
      contentType: 'image/png',
      sizeBytes: 2048,
      width: 640,
      height: 480,
      caption: 'Duplicate photo',
      createdAt: '2026-12-26T12:30:00.000Z',
      availableThumbnailVariants: ['SMALL'],
    },
  ];

  const groups = buildGroupActivityTimeline({
    expenses,
    settlements,
    media,
    thumbnailUrls: { 'med-1': 'https://minio.local/thumb-med-1' },
    now: NOW,
  });

  assert.equal(groups.length, 2);
  assert.equal(groups[0]?.dateLabel, 'Yesterday');
  assert.equal(groups[0]?.items.length, 1);
  assert.equal(groups[0]?.items[0]?.entityId, 'exp-1');
  assert.equal(groups[0]?.items[0]?.isMuted, true);
  assert.equal(groups[0]?.items[0]?.statusTone, 'danger');

  assert.equal(groups[1]?.dateLabel, 'Today');
  assert.equal(groups[1]?.items.length, 3);
  assert.deepEqual(
    groups[1]?.items.map((item) => item.id),
    ['expense:exp-2', 'media:med-1', 'settlement:set-1'],
  );

  const expenseItem = groups[1]?.items[0];
  assert.equal(expenseItem?.primaryMetric, 'USD 42.00');
  assert.equal(expenseItem?.actionTo, '/expenses/exp-2');
  assert.equal(
    expenseItem?.metadata.some((m) => m.label === 'Original' && m.value === 'USD 50.00'),
    true,
  );

  const mediaItem = groups[1]?.items[1];
  assert.equal(mediaItem?.kind, 'media');
  assert.equal(mediaItem?.title, 'Grocery receipt');
  assert.equal(mediaItem?.thumbnailUrl, 'https://minio.local/thumb-med-1');
  assert.equal(mediaItem?.actionTo, '/media/med-1');
  assert.equal(mediaItem?.metadata.some((m) => m.label === 'Size' && m.value === '2.0 KB'), true);
  assert.equal(
    mediaItem?.metadata.some((m) => m.label === 'Dimensions' && m.value === '640 × 480'),
    true,
  );

  const settlementItem = groups[1]?.items[2];
  assert.equal(settlementItem?.kind, 'settlement');
  assert.equal(settlementItem?.primaryMetric, 'USD 21.00');
  assert.equal(settlementItem?.actionTo, `/settlements?groupId=${GROUP_ID}`);
});

test('buildGroupActivityTimeline handles missing or invalid timestamps safely without inventing dates', () => {
  const groups = buildGroupActivityTimeline({
    expenses: [
      {
        id: 'exp-undated',
        groupId: GROUP_ID,
        payerUserId: 'dev-user-alice',
        description: 'Legacy entry',
        amountMinor: 900,
        effectiveAmountMinor: 900,
        currency: 'USD',
        status: 'ACTIVE',
        createdAt: 'not-a-timestamp',
      },
    ],
    settlements: [],
    media: [],
    now: NOW,
  });

  assert.equal(groups.length, 1);
  assert.equal(groups[0]?.dateKey, 'unknown');
  assert.equal(groups[0]?.dateLabel, 'Date unavailable');
  assert.equal(groups[0]?.items[0]?.timestampLabel, 'Time unavailable');
  assert.equal(groups[0]?.items[0]?.timeOnlyLabel, 'Time unavailable');
});

test('buildGroupActivityTimeline returns an empty list when no group data exists', () => {
  const groups = buildGroupActivityTimeline({
    expenses: [],
    settlements: [],
    media: [],
    now: NOW,
  });
  assert.equal(groups.length, 0);
});
