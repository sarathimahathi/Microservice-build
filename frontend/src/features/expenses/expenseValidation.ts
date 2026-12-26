import { ApiClientError } from '../../types/api';
import type {
  CreateExpenseAdjustmentRequest,
  CreateExpenseRequest,
  ExpenseAdjustmentShareRequest,
  ExpenseShareRequest,
  SettlementRequest,
  SplitType,
} from '../../types/expense';

export const MAX_IDENTIFIER_LENGTH = 100;
export const MAX_EXPENSE_DESCRIPTION_LENGTH = 255;
export const MAX_ADJUSTMENT_REASON_LENGTH = 500;

export interface ExpenseShareDraft {
  id: string;
  userId: string;
  shareMinor: string;
  percentageBasisPoints: string;
}

export interface CreateExpenseDraft {
  payerUserId: string;
  description: string;
  amountMinor: string;
  currency: string;
  splitType: SplitType;
  shares: ExpenseShareDraft[];
}

export interface AdjustmentShareDraft {
  id: string;
  userId: string;
  shareDeltaMinor: string;
}

export interface CreateAdjustmentDraft {
  reason: string;
  createdBy: string;
  amountDeltaMinor: string;
  shares: AdjustmentShareDraft[];
}

export interface CreateSettlementDraft {
  fromUserId: string;
  toUserId: string;
  amountMinor: string;
  currency: string;
}

export interface ValidationResult<T> {
  value?: T;
  errors: Record<string, string>;
}

function parseStrictInteger(raw: string): number | null {
  const trimmed = raw.trim();
  if (!/^-?\d+$/.test(trimmed)) {
    return null;
  }
  const parsed = Number(trimmed);
  if (!Number.isSafeInteger(parsed)) {
    return null;
  }
  return parsed;
}

export function validateGroupId(rawGroupId: string): string | null {
  const trimmed = rawGroupId.trim();
  if (!trimmed) {
    return 'Group ID is required.';
  }
  if (trimmed.length > MAX_IDENTIFIER_LENGTH) {
    return `Group ID must not exceed ${MAX_IDENTIFIER_LENGTH} characters.`;
  }
  return null;
}

export function validateCreateExpenseDraft(
  groupId: string,
  draft: CreateExpenseDraft,
): ValidationResult<CreateExpenseRequest> {
  const errors: Record<string, string> = {};

  const groupError = validateGroupId(groupId);
  if (groupError) {
    errors.groupId = groupError;
  }

  const payerUserId = draft.payerUserId.trim();
  if (!payerUserId) {
    errors.payerUserId = 'Payer user ID is required.';
  } else if (payerUserId.length > MAX_IDENTIFIER_LENGTH) {
    errors.payerUserId = `Payer user ID must not exceed ${MAX_IDENTIFIER_LENGTH} characters.`;
  }

  const description = draft.description.trim();
  if (!description) {
    errors.description = 'Description is required.';
  } else if (description.length > MAX_EXPENSE_DESCRIPTION_LENGTH) {
    errors.description = `Description must not exceed ${MAX_EXPENSE_DESCRIPTION_LENGTH} characters.`;
  }

  const amountMinor = parseStrictInteger(draft.amountMinor);
  if (amountMinor === null || amountMinor <= 0) {
    errors.amountMinor = 'Amount (minor units) must be a positive whole number.';
  }

  const currency = draft.currency.trim().toUpperCase();
  if (!/^[A-Z]{3}$/.test(currency)) {
    errors.currency = 'Currency must be a 3-letter ISO code (e.g., INR or USD).';
  }

  if (draft.shares.length === 0) {
    errors.shares = 'At least one participant share is required.';
  }

  const seenUsers = new Set<string>();
  const normalizedShares: ExpenseShareRequest[] = [];
  let customSum = 0;
  let percentageSum = 0;

  draft.shares.forEach((row, index) => {
    const userId = row.userId.trim();
    if (!userId) {
      errors[`shares.${index}.userId`] = 'Participant user ID is required.';
    } else if (userId.length > MAX_IDENTIFIER_LENGTH) {
      errors[`shares.${index}.userId`] = `User ID must not exceed ${MAX_IDENTIFIER_LENGTH} characters.`;
    } else if (seenUsers.has(userId)) {
      errors[`shares.${index}.userId`] = 'Duplicate participant user ID.';
    } else {
      seenUsers.add(userId);
    }

    if (draft.splitType === 'CUSTOM') {
      const shareMinor = parseStrictInteger(row.shareMinor);
      if (shareMinor === null || shareMinor < 0) {
        errors[`shares.${index}.shareMinor`] = 'Share amount must be a whole number >= 0.';
      } else {
        customSum += shareMinor;
        normalizedShares.push({ userId, shareMinor });
      }
    } else if (draft.splitType === 'PERCENTAGE') {
      const bps = parseStrictInteger(row.percentageBasisPoints);
      if (bps === null || bps < 0 || bps > 10000) {
        errors[`shares.${index}.percentageBasisPoints`] =
          'Basis points must be a whole number between 0 and 10000.';
      } else {
        percentageSum += bps;
        normalizedShares.push({ userId, percentageBasisPoints: bps });
      }
    } else {
      normalizedShares.push({ userId });
    }
  });

  if (
    draft.splitType === 'CUSTOM' &&
    amountMinor !== null &&
    amountMinor > 0 &&
    draft.shares.length > 0 &&
    !Object.keys(errors).some((k) => k.endsWith('.shareMinor')) &&
    customSum !== amountMinor
  ) {
    errors.shares = `Custom shares sum (${customSum}) must equal total amount (${amountMinor}).`;
  }

  if (
    draft.splitType === 'PERCENTAGE' &&
    draft.shares.length > 0 &&
    !Object.keys(errors).some((k) => k.endsWith('.percentageBasisPoints')) &&
    percentageSum !== 10000
  ) {
    errors.shares = `Percentage basis points sum (${percentageSum}) must equal 10000 (100.00%).`;
  }

  if (Object.keys(errors).length > 0 || amountMinor === null) {
    return { errors };
  }

  return {
    errors,
    value: {
      payerUserId,
      description,
      amountMinor,
      currency,
      splitType: draft.splitType,
      shares: normalizedShares,
    },
  };
}

export function validateCreateAdjustmentDraft(
  draft: CreateAdjustmentDraft,
  expenseStatus?: string,
): ValidationResult<CreateExpenseAdjustmentRequest> {
  const errors: Record<string, string> = {};

  if (expenseStatus && expenseStatus !== 'ACTIVE') {
    errors.form = 'Only ACTIVE expenses can be adjusted.';
  }

  const reason = draft.reason.trim();
  if (!reason) {
    errors.reason = 'Adjustment reason is required.';
  } else if (reason.length > MAX_ADJUSTMENT_REASON_LENGTH) {
    errors.reason = `Reason must not exceed ${MAX_ADJUSTMENT_REASON_LENGTH} characters.`;
  }

  const createdBy = draft.createdBy.trim();
  if (!createdBy) {
    errors.createdBy = 'Creator user ID is required.';
  } else if (createdBy.length > MAX_IDENTIFIER_LENGTH) {
    errors.createdBy = `Creator user ID must not exceed ${MAX_IDENTIFIER_LENGTH} characters.`;
  }

  const amountDeltaMinor = parseStrictInteger(draft.amountDeltaMinor);
  if (amountDeltaMinor === null || amountDeltaMinor === 0) {
    errors.amountDeltaMinor = 'Adjustment delta (minor units) must be a non-zero whole number.';
  }

  if (draft.shares.length === 0) {
    errors.shares = 'At least one participant share delta is required.';
  }

  const seenUsers = new Set<string>();
  const normalizedShares: ExpenseAdjustmentShareRequest[] = [];
  let deltaSum = 0;

  draft.shares.forEach((row, index) => {
    const userId = row.userId.trim();
    if (!userId) {
      errors[`shares.${index}.userId`] = 'Participant user ID is required.';
    } else if (userId.length > MAX_IDENTIFIER_LENGTH) {
      errors[`shares.${index}.userId`] = `User ID must not exceed ${MAX_IDENTIFIER_LENGTH} characters.`;
    } else if (seenUsers.has(userId)) {
      errors[`shares.${index}.userId`] = 'Duplicate participant user ID.';
    } else {
      seenUsers.add(userId);
    }

    const shareDeltaMinor = parseStrictInteger(row.shareDeltaMinor);
    if (shareDeltaMinor === null) {
      errors[`shares.${index}.shareDeltaMinor`] = 'Share delta must be a whole number.';
    } else {
      deltaSum += shareDeltaMinor;
      normalizedShares.push({ userId, shareDeltaMinor });
    }
  });

  if (
    amountDeltaMinor !== null &&
    amountDeltaMinor !== 0 &&
    draft.shares.length > 0 &&
    !Object.keys(errors).some((k) => k.endsWith('.shareDeltaMinor')) &&
    deltaSum !== amountDeltaMinor
  ) {
    errors.shares = `Participant share delta sum (${deltaSum}) must equal adjustment delta (${amountDeltaMinor}).`;
  }

  if (Object.keys(errors).length > 0 || amountDeltaMinor === null) {
    return { errors };
  }

  return {
    errors,
    value: {
      reason,
      createdBy,
      amountDeltaMinor,
      shares: normalizedShares,
    },
  };
}

export function validateCreateSettlementDraft(
  groupId: string,
  draft: CreateSettlementDraft,
): ValidationResult<SettlementRequest> {
  const errors: Record<string, string> = {};

  const groupError = validateGroupId(groupId);
  if (groupError) {
    errors.groupId = groupError;
  }

  const fromUserId = draft.fromUserId.trim();
  if (!fromUserId) {
    errors.fromUserId = 'Sender user ID is required.';
  } else if (fromUserId.length > MAX_IDENTIFIER_LENGTH) {
    errors.fromUserId = `Sender user ID must not exceed ${MAX_IDENTIFIER_LENGTH} characters.`;
  }

  const toUserId = draft.toUserId.trim();
  if (!toUserId) {
    errors.toUserId = 'Receiver user ID is required.';
  } else if (toUserId.length > MAX_IDENTIFIER_LENGTH) {
    errors.toUserId = `Receiver user ID must not exceed ${MAX_IDENTIFIER_LENGTH} characters.`;
  } else if (fromUserId && toUserId === fromUserId) {
    errors.toUserId = 'Sender and receiver user IDs must be different.';
  }

  const amountMinor = parseStrictInteger(draft.amountMinor);
  if (amountMinor === null || amountMinor <= 0) {
    errors.amountMinor = 'Settlement amount (minor units) must be a positive whole number.';
  }

  const currency = draft.currency.trim().toUpperCase();
  if (!/^[A-Z]{3}$/.test(currency)) {
    errors.currency = 'Currency must be a 3-letter ISO code (e.g., INR or USD).';
  }

  if (Object.keys(errors).length > 0 || amountMinor === null) {
    return { errors };
  }

  return {
    errors,
    value: {
      fromUserId,
      toUserId,
      amountMinor,
      currency,
    },
  };
}

export function generateIdempotencyKey(prefix: string): string {
  const uuid =
    typeof globalThis.crypto?.randomUUID === 'function'
      ? globalThis.crypto.randomUUID()
      : `${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
  return `${prefix}-${uuid}`;
}

export function formatMinorUnits(amountMinor: number, currency: string): string {
  const sign = amountMinor < 0 ? '-' : '';
  const abs = Math.abs(amountMinor);
  const whole = Math.floor(abs / 100);
  const cents = String(abs % 100).padStart(2, '0');
  return `${sign}${currency.toUpperCase()} ${whole.toLocaleString()}.${cents} (${amountMinor} minor)`;
}

/**
 * Deterministically parses a decimal currency string (up to 2 decimal places)
 * into integer minor units without binary floating-point rounding error.
 */
export function parseDecimalCurrencyToMinorUnits(
  raw: string,
  options?: { allowNegative?: boolean },
): number | null {
  const trimmed = raw.trim();
  if (!trimmed) {
    return null;
  }
  const allowNegative = options?.allowNegative ?? false;
  const pattern = allowNegative ? /^([+-])?(\d+)(?:\.(\d{1,2}))?$/ : /^(\+)?(\d+)(?:\.(\d{1,2}))?$/;
  const match = pattern.exec(trimmed);
  if (!match) {
    return null;
  }

  const signStr = match[1] ?? '';
  const wholeStr = match[2];
  const fracStr = (match[3] ?? '').padEnd(2, '0');
  const whole = Number(wholeStr);
  const cents = Number(fracStr);
  if (!Number.isSafeInteger(whole) || !Number.isSafeInteger(cents)) {
    return null;
  }
  const absMinor = whole * 100 + cents;
  if (!Number.isSafeInteger(absMinor)) {
    return null;
  }
  if (signStr === '-') {
    return absMinor === 0 ? 0 : -absMinor;
  }
  return absMinor;
}

export function minorUnitsToDecimalInput(amountMinor: number): string {
  if (!Number.isSafeInteger(amountMinor)) {
    return '';
  }
  const sign = amountMinor < 0 ? '-' : '';
  const abs = Math.abs(amountMinor);
  const whole = Math.floor(abs / 100);
  const cents = String(abs % 100).padStart(2, '0');
  return `${sign}${whole}.${cents}`;
}

/**
 * Parses a human percentage string (0 to 100 with up to 2 decimal places)
 * into integer basis points (0 to 10000).
 */
export function parsePercentToBasisPoints(raw: string): number | null {
  const trimmed = raw.trim().replace(/%$/, '').trim();
  if (!trimmed) {
    return null;
  }
  const match = /^(\d+)(?:\.(\d{1,2}))?$/.exec(trimmed);
  if (!match) {
    return null;
  }
  const whole = Number(match[1]);
  const frac = Number((match[2] ?? '').padEnd(2, '0'));
  const bps = whole * 100 + frac;
  if (!Number.isSafeInteger(bps) || bps < 0 || bps > 10000) {
    return null;
  }
  return bps;
}

export function basisPointsToPercentInput(bps: number): string {
  if (!Number.isSafeInteger(bps) || bps < 0 || bps > 10000) {
    return '';
  }
  const whole = Math.floor(bps / 100);
  const frac = bps % 100;
  if (frac === 0) {
    return String(whole);
  }
  return `${whole}.${String(frac).padStart(2, '0').replace(/0$/, '')}`;
}

export function formatIsoDateTime(iso: string): string {
  const parsed = new Date(iso);
  if (Number.isNaN(parsed.getTime())) {
    return iso;
  }
  return new Intl.DateTimeFormat(undefined, {
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(parsed);
}

export function describeApiError(error: unknown): {
  title: string;
  message: string;
  isBoundaryUnavailable: boolean;
  fieldErrors?: Record<string, string>;
} {
  if (error instanceof ApiClientError) {
    if (error.status === 401) {
      return {
        title: 'Authentication Required (HTTP 401)',
        message:
          'This request reached Expense Service via APISIX without a verified user session. Login will be available once Identity Service authentication is wired.',
        isBoundaryUnavailable: true,
      };
    }
    if (error.status === 403) {
      return {
        title: 'Access Denied (HTTP 403)',
        message: error.message || 'You are not authorized for this group or action.',
        isBoundaryUnavailable: false,
      };
    }
    if (error.status === 503) {
      return {
        title: 'Group Authorization Unavailable (HTTP 503)',
        message:
          'Group Service integration is intentionally fail-closed. Group membership cannot be verified until Group Service is connected.',
        isBoundaryUnavailable: true,
      };
    }
    if (error.kind === 'timeout' || error.kind === 'network') {
      return {
        title: error.kind === 'timeout' ? 'Gateway Request Timed Out' : 'Gateway Network Error',
        message: error.message,
        isBoundaryUnavailable: false,
      };
    }
    return {
      title: error.status > 0 ? `Request Failed (HTTP ${error.status})` : 'Request Failed',
      message: error.message,
      isBoundaryUnavailable: false,
      fieldErrors: error.fieldErrors,
    };
  }

  return {
    title: 'Unexpected Error',
    message: error instanceof Error ? error.message : 'An unexpected error occurred.',
    isBoundaryUnavailable: false,
  };
}
