import { apiRequest } from './client';
import type { ApiCallContext, IdempotentApiCallContext } from '../../types/api';
import type {
  BalanceResponse,
  CreateExpenseAdjustmentRequest,
  CreateExpenseRequest,
  ExpenseAdjustmentResponse,
  ExpenseResponse,
  SettlementRequest,
  SettlementResponse,
  SettlementSuggestionResponse,
} from '../../types/expense';

export type ExpenseApiRequester = typeof apiRequest;

export function createExpenseApi(request: ExpenseApiRequester = apiRequest) {
  return {
    createExpense(
      groupId: string,
      payload: CreateExpenseRequest,
      context: IdempotentApiCallContext,
    ): Promise<ExpenseResponse> {
      return request<ExpenseResponse>(`/api/v1/groups/${encodeURIComponent(groupId)}/expenses`, {
        method: 'POST',
        body: payload,
        ...context,
      });
    },

    listGroupExpenses(groupId: string, context?: ApiCallContext): Promise<ExpenseResponse[]> {
      return request<ExpenseResponse[]>(`/api/v1/groups/${encodeURIComponent(groupId)}/expenses`, {
        method: 'GET',
        ...context,
      });
    },

    getExpense(expenseId: string, context?: ApiCallContext): Promise<ExpenseResponse> {
      return request<ExpenseResponse>(`/api/v1/expenses/${encodeURIComponent(expenseId)}`, {
        method: 'GET',
        ...context,
      });
    },

    cancelExpense(expenseId: string, context?: ApiCallContext): Promise<ExpenseResponse> {
      return request<ExpenseResponse>(`/api/v1/expenses/${encodeURIComponent(expenseId)}/cancel`, {
        method: 'POST',
        ...context,
      });
    },

    createExpenseAdjustment(
      expenseId: string,
      payload: CreateExpenseAdjustmentRequest,
      context?: ApiCallContext,
    ): Promise<ExpenseAdjustmentResponse> {
      return request<ExpenseAdjustmentResponse>(
        `/api/v1/expenses/${encodeURIComponent(expenseId)}/adjustments`,
        {
          method: 'POST',
          body: payload,
          ...context,
        },
      );
    },

    listExpenseAdjustments(
      expenseId: string,
      context?: ApiCallContext,
    ): Promise<ExpenseAdjustmentResponse[]> {
      return request<ExpenseAdjustmentResponse[]>(
        `/api/v1/expenses/${encodeURIComponent(expenseId)}/adjustments`,
        {
          method: 'GET',
          ...context,
        },
      );
    },

    createSettlement(
      groupId: string,
      payload: SettlementRequest,
      context: IdempotentApiCallContext,
    ): Promise<SettlementResponse> {
      return request<SettlementResponse>(
        `/api/v1/groups/${encodeURIComponent(groupId)}/settlements`,
        {
          method: 'POST',
          body: payload,
          ...context,
        },
      );
    },

    listGroupSettlements(groupId: string, context?: ApiCallContext): Promise<SettlementResponse[]> {
      return request<SettlementResponse[]>(
        `/api/v1/groups/${encodeURIComponent(groupId)}/settlements`,
        {
          method: 'GET',
          ...context,
        },
      );
    },

    cancelSettlement(settlementId: string, context?: ApiCallContext): Promise<SettlementResponse> {
      return request<SettlementResponse>(
        `/api/v1/settlements/${encodeURIComponent(settlementId)}/cancel`,
        {
          method: 'POST',
          ...context,
        },
      );
    },

    getGroupBalances(groupId: string, context?: ApiCallContext): Promise<BalanceResponse[]> {
      return request<BalanceResponse[]>(`/api/v1/groups/${encodeURIComponent(groupId)}/balances`, {
        method: 'GET',
        ...context,
      });
    },

    getSettlementSuggestions(
      groupId: string,
      context?: ApiCallContext,
    ): Promise<SettlementSuggestionResponse[]> {
      return request<SettlementSuggestionResponse[]>(
        `/api/v1/groups/${encodeURIComponent(groupId)}/settlement-suggestions`,
        {
          method: 'GET',
          ...context,
        },
      );
    },
  };
}

export const expenseApi = createExpenseApi();
