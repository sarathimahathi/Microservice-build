export type SplitType = 'EQUAL' | 'CUSTOM' | 'PERCENTAGE';

export type ExpenseStatus = 'ACTIVE' | 'CANCELLED';

export type SettlementStatus = 'RECORDED' | 'CANCELLED';

export interface ExpenseShareRequest {
  userId: string;
  shareMinor?: number | null;
  percentageBasisPoints?: number | null;
}

export interface CreateExpenseRequest {
  payerUserId: string;
  description: string;
  amountMinor: number;
  currency: string;
  splitType: SplitType;
  shares: ExpenseShareRequest[];
}

export interface ExpenseResponse {
  id: string;
  groupId: string;
  payerUserId: string;
  description: string;
  amountMinor: number;
  effectiveAmountMinor: number;
  currency: string;
  status: ExpenseStatus;
  createdAt: string;
}

export interface ExpenseAdjustmentShareRequest {
  userId: string;
  shareDeltaMinor: number;
}

export interface CreateExpenseAdjustmentRequest {
  reason: string;
  createdBy: string;
  amountDeltaMinor: number;
  shares: ExpenseAdjustmentShareRequest[];
}

export interface ExpenseAdjustmentShareResponse {
  userId: string;
  shareDeltaMinor: number;
}

export interface ExpenseAdjustmentResponse {
  id: string;
  expenseId: string;
  reason: string;
  amountDeltaMinor: number;
  createdBy: string;
  createdAt: string;
  shares: ExpenseAdjustmentShareResponse[];
}

export interface SettlementRequest {
  fromUserId: string;
  toUserId: string;
  amountMinor: number;
  currency: string;
}

export interface SettlementResponse {
  id: string;
  groupId: string;
  fromUserId: string;
  toUserId: string;
  amountMinor: number;
  currency: string;
  status: SettlementStatus;
  createdAt: string;
}

export interface BalanceResponse {
  userId: string;
  currency: string;
  netBalanceMinor: number;
}

export interface SettlementSuggestionResponse {
  fromUserId: string;
  toUserId: string;
  currency: string;
  amountMinor: number;
}
