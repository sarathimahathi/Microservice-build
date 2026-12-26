import assert from 'node:assert/strict';
import test from 'node:test';
import {
  basisPointsToPercentInput,
  minorUnitsToDecimalInput,
  parseDecimalCurrencyToMinorUnits,
  parsePercentToBasisPoints,
} from '../src/features/expenses/expenseValidation';
import {
  createQueuedPhotoItems,
  summarizeUploadBatch,
  type QueuedPhotoItem,
} from '../src/features/media/multiUploadQueue';

test('parseDecimalCurrencyToMinorUnits converts decimal currency cleanly without float drift', () => {
  assert.equal(parseDecimalCurrencyToMinorUnits('42.50'), 4250);
  assert.equal(parseDecimalCurrencyToMinorUnits('19.99'), 1999);
  assert.equal(parseDecimalCurrencyToMinorUnits('10'), 1000);
  assert.equal(parseDecimalCurrencyToMinorUnits('10.5'), 1050);
  assert.equal(parseDecimalCurrencyToMinorUnits('0.05'), 5);
  assert.equal(parseDecimalCurrencyToMinorUnits('0.00'), 0);

  // Reject negative when allowNegative is false
  assert.equal(parseDecimalCurrencyToMinorUnits('-3.25'), null);
  assert.equal(parseDecimalCurrencyToMinorUnits('-3.25', { allowNegative: true }), -325);
  assert.equal(parseDecimalCurrencyToMinorUnits('+2.50', { allowNegative: true }), 250);

  // Reject >2 decimals or invalid formats
  assert.equal(parseDecimalCurrencyToMinorUnits('12.345'), null);
  assert.equal(parseDecimalCurrencyToMinorUnits('abc'), null);
  assert.equal(parseDecimalCurrencyToMinorUnits('   '), null);

  assert.equal(minorUnitsToDecimalInput(4250), '42.50');
  assert.equal(minorUnitsToDecimalInput(-325), '-3.25');
  assert.equal(minorUnitsToDecimalInput(0), '0.00');
});

test('parsePercentToBasisPoints and basisPointsToPercentInput convert human percentages accurately', () => {
  assert.equal(parsePercentToBasisPoints('50'), 5000);
  assert.equal(parsePercentToBasisPoints('33.33'), 3333);
  assert.equal(parsePercentToBasisPoints('12.5%'), 1250);
  assert.equal(parsePercentToBasisPoints('100'), 10000);
  assert.equal(parsePercentToBasisPoints('0'), 0);

  assert.equal(parsePercentToBasisPoints('100.01'), null);
  assert.equal(parsePercentToBasisPoints('-5'), null);
  assert.equal(parsePercentToBasisPoints('33.333'), null);
  assert.equal(parsePercentToBasisPoints(''), null);

  assert.equal(basisPointsToPercentInput(2500), '25');
  assert.equal(basisPointsToPercentInput(3333), '33.33');
  assert.equal(basisPointsToPercentInput(1250), '12.5');
});

test('createQueuedPhotoItems validates mixed multi-file selections and summarizes batch progress', () => {
  const validPng = new File([new Uint8Array([137, 80, 78, 71])], 'trip-one.png', {
    type: 'image/png',
  });
  const validJpg = new File([new Uint8Array([255, 216, 255])], 'receipt-two.jpg', {
    type: 'image/jpeg',
  });
  const badSvg = new File(['<svg/>'], 'bad.svg', {
    type: 'image/svg+xml',
  });

  const queued = createQueuedPhotoItems('11111111-1111-4111-8111-000000000001', [
    validPng,
    validJpg,
    badSvg,
  ]);

  assert.equal(queued.length, 3);
  const [first, second, third] = queued;
  if (!first || !second || !third) {
    throw new Error('Expected 3 queued items');
  }

  assert.equal(first.status, 'queued');
  assert.equal(first.validationError, null);
  assert.equal(second.status, 'queued');
  assert.equal(second.validationError, null);
  assert.equal(third.status, 'invalid');
  assert.equal(Boolean(third.validationError?.includes('Unsupported extension')), true);

  const inProgressQueue: QueuedPhotoItem[] = [
    { ...first, status: 'ready', progressPct: 100 },
    { ...second, status: 'uploading', progressPct: 50 },
    third,
  ];
  const summary = summarizeUploadBatch(inProgressQueue);
  assert.equal(summary.total, 3);
  assert.equal(summary.validCount, 2);
  assert.equal(summary.invalidCount, 1);
  assert.equal(summary.readyCount, 1);
  assert.equal(summary.activeCount, 1);
  // (100 + (10 + round(50 * 0.75))) / 2 => (100 + 48) / 2 = 74
  assert.equal(summary.overallProgressPct, 74);
});
