import type { CreateExpenseDraft } from './expenseValidation';
import type {
  BalanceResponse,
  ExpenseResponse,
  ExpenseStatus,
  SettlementResponse,
  SettlementStatus,
} from '../../types/expense';

export type ExpenseStatusFilter = 'ALL' | ExpenseStatus;
export type SettlementStatusFilter = 'ALL' | SettlementStatus;

export interface CurrencySummary {
  currency: string;
  totalMinor: number;
  count: number;
}

export interface ExpenseListSummary {
  activeCount: number;
  cancelledCount: number;
  activeTotalsByCurrency: CurrencySummary[];
}

export interface SplitPreviewSummary {
  summaryText: string;
  isBalanced: boolean;
  perParticipantMinor?: Array<number | null>;
}

export interface HumanBalanceView {
  userId: string;
  currency: string;
  netBalanceMinor: number;
  direction: 'gets-back' | 'owes' | 'settled';
  summaryText: string;
  formattedAmount: string;
}

function parseTimestampMs(iso: string | null | undefined): number {
  if (typeof iso !== 'string' || !iso.trim()) {
    return Number.NEGATIVE_INFINITY;
  }
  const ms = Date.parse(iso);
  return Number.isFinite(ms) ? ms : Number.NEGATIVE_INFINITY;
}

function parseStrictNonNegativeInt(raw: string): number | null {
  const trimmed = raw.trim();
  if (!/^\d+$/.test(trimmed)) {
    return null;
  }
  const num = Number(trimmed);
  return Number.isSafeInteger(num) ? num : null;
}

export function formatCurrencyAmount(amountMinor: number, currency: string): string {
  const code = currency.trim().toUpperCase() || 'CUR';
  const sign = amountMinor < 0 ? '-' : '';
  const abs = Math.abs(amountMinor);
  const whole = Math.floor(abs / 100);
  const cents = String(abs % 100).padStart(2, '0');
  return `${sign}${code} ${whole.toLocaleString()}.${cents}`;
}

export function formatSignedCurrencyDelta(amountDeltaMinor: number, currency: string): string {
  const prefix = amountDeltaMinor > 0 ? '+' : '';
  return `${prefix}${formatCurrencyAmount(amountDeltaMinor, currency)}`;
}

export function filterAndSortExpenses(
  items: readonly ExpenseResponse[],
  options: { query?: string; status?: ExpenseStatusFilter },
): ExpenseResponse[] {
  const query = (options.query ?? '').trim().toLowerCase();
  const status = options.status ?? 'ALL';

  return items
    .filter((item) => {
      if (status !== 'ALL' && item.status !== status) {
        return false;
      }
      if (!query) {
        return true;
      }
      return (
        item.description.toLowerCase().includes(query) ||
        item.payerUserId.toLowerCase().includes(query) ||
        item.currency.toLowerCase().includes(query) ||
        item.id.toLowerCase().includes(query)
      );
    })
    .slice()
    .sort((a, b) => {
      const diff = parseTimestampMs(b.createdAt) - parseTimestampMs(a.createdAt);
      if (diff !== 0) {
        return diff;
      }
      return b.id.localeCompare(a.id);
    });
}

export function summarizeExpenseList(items: readonly ExpenseResponse[]): ExpenseListSummary {
  let activeCount = 0;
  let cancelledCount = 0;
  const byCurrency = new Map<string, CurrencySummary>();

  for (const item of items) {
    if (item.status === 'ACTIVE') {
      activeCount += 1;
      const code = item.currency.trim().toUpperCase() || 'CUR';
      const existing = byCurrency.get(code);
      if (existing) {
        existing.totalMinor += item.effectiveAmountMinor;
        existing.count += 1;
      } else {
        byCurrency.set(code, {
          currency: code,
          totalMinor: item.effectiveAmountMinor,
          count: 1,
        });
      }
    } else {
      cancelledCount += 1;
    }
  }

  return {
    activeCount,
    cancelledCount,
    activeTotalsByCurrency: Array.from(byCurrency.values()).sort((a, b) =>
      a.currency.localeCompare(b.currency),
    ),
  };
}

export function computeLiveSplitPreview(draft: CreateExpenseDraft): SplitPreviewSummary {
  const totalMinor = parseStrictNonNegativeInt(draft.amountMinor);
  const currency = draft.currency.trim().toUpperCase() || 'CUR';
  const count = draft.shares.length;

  if (count === 0) {
    return {
      summaryText: 'Add at least one participant to calculate shares.',
      isBalanced: false,
      perParticipantMinor: [],
    };
  }

  if (draft.splitType === 'EQUAL') {
    if (totalMinor === null || totalMinor <= 0) {
      return {
        summaryText: `Equal split across ${count} participant${count === 1 ? '' : 's'}. Enter the total to see each share.`,
        isBalanced: false,
        perParticipantMinor: draft.shares.map(() => null),
      };
    }

    const base = Math.floor(totalMinor / count);
    const remainder = totalMinor % count;
    const shares = draft.shares.map((_, idx) => base + (idx < remainder ? 1 : 0));
    const baseText = formatCurrencyAmount(base, currency);
    return {
      summaryText:
        remainder === 0
          ? `${baseText} per person across ${count} participant${count === 1 ? '' : 's'}.`
          : `~${baseText} per person (${remainder} extra minor unit${remainder === 1 ? '' : 's'} distributed first).`,
      isBalanced: true,
      perParticipantMinor: shares,
    };
  }

  if (draft.splitType === 'CUSTOM') {
    let allocated = 0;
    let allParsed = true;
    const shares = draft.shares.map((row) => {
      const val = parseStrictNonNegativeInt(row.shareMinor);
      if (val === null) {
        allParsed = false;
        return null;
      }
      allocated += val;
      return val;
    });

    if (totalMinor === null || totalMinor <= 0) {
      return {
        summaryText: `Allocated ${formatCurrencyAmount(allocated, currency)} across ${count} row${count === 1 ? '' : 's'}.`,
        isBalanced: false,
        perParticipantMinor: shares,
      };
    }

    const remaining = totalMinor - allocated;
    if (!allParsed) {
      return {
        summaryText: `Allocated ${formatCurrencyAmount(allocated, currency)} of ${formatCurrencyAmount(totalMinor, currency)}.`,
        isBalanced: false,
        perParticipantMinor: shares,
      };
    }

    if (remaining === 0) {
      return {
        summaryText: `Balanced: ${formatCurrencyAmount(allocated, currency)} fully allocated across ${count} participants.`,
        isBalanced: true,
        perParticipantMinor: shares,
      };
    }

    return {
      summaryText:
        remaining > 0
          ? `${remaining} minor unit${remaining === 1 ? '' : 's'} still unallocated (${allocated}/${totalMinor}).`
          : `Over-allocated by ${Math.abs(remaining)} minor unit${Math.abs(remaining) === 1 ? '' : 's'} (${allocated}/${totalMinor}).`,
      isBalanced: false,
      perParticipantMinor: shares,
    };
  }

  // PERCENTAGE (basis points, 10000 = 100.00%)
  let bpsSum = 0;
  let allParsed = true;
  const perParticipantMinor = draft.shares.map((row) => {
    const bps = parseStrictNonNegativeInt(row.percentageBasisPoints);
    if (bps === null || bps > 10000) {
      allParsed = false;
      return null;
    }
    bpsSum += bps;
    if (totalMinor === null || totalMinor <= 0) {
      return null;
    }
    return Math.round((totalMinor * bps) / 10000);
  });

  const pctDisplay = (bpsSum / 100).toFixed(2);
  if (allParsed && bpsSum === 10000) {
    return {
      summaryText: `Balanced: ${pctDisplay}% (${bpsSum} / 10000 bps) allocated.`,
      isBalanced: true,
      perParticipantMinor,
    };
  }

  const remainingBps = 10000 - bpsSum;
  return {
    summaryText:
      remainingBps >= 0
        ? `${pctDisplay}% assigned (${remainingBps} bps remaining to reach 100.00%).`
        : `${pctDisplay}% assigned (exceeds 100.00% by ${Math.abs(remainingBps)} bps).`,
    isBalanced: false,
    perParticipantMinor,
  };
}

export function formatHumanBalance(balance: BalanceResponse): HumanBalanceView {
  const formattedAmount = formatCurrencyAmount(Math.abs(balance.netBalanceMinor), balance.currency);
  if (balance.netBalanceMinor > 0) {
    return {
      userId: balance.userId,
      currency: balance.currency,
      netBalanceMinor: balance.netBalanceMinor,
      direction: 'gets-back',
      summaryText: `Gets back ${formattedAmount}`,
      formattedAmount,
    };
  }
  if (balance.netBalanceMinor < 0) {
    return {
      userId: balance.userId,
      currency: balance.currency,
      netBalanceMinor: balance.netBalanceMinor,
      direction: 'owes',
      summaryText: `Owes ${formattedAmount}`,
      formattedAmount,
    };
  }
  return {
    userId: balance.userId,
    currency: balance.currency,
    netBalanceMinor: 0,
    direction: 'settled',
    summaryText: `Settled (${formattedAmount})`,
    formattedAmount,
  };
}

export function filterAndSortSettlements(
  items: readonly SettlementResponse[],
  statusFilter: SettlementStatusFilter = 'ALL',
): SettlementResponse[] {
  return items
    .filter((item) => statusFilter === 'ALL' || item.status === statusFilter)
    .slice()
    .sort((a, b) => {
      const diff = parseTimestampMs(b.createdAt) - parseTimestampMs(a.createdAt);
      if (diff !== 0) {
        return diff;
      }
      return b.id.localeCompare(a.id);
    });
}
