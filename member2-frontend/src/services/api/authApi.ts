import { apiRequest } from './client';
import type { ApiCallContext } from '../../types/api';
import type { DevTokenRequest, DevTokenResponse } from '../../features/auth/authSession';

export type AuthApiRequester = typeof apiRequest;

export function createAuthApi(request: AuthApiRequester = apiRequest) {
  return {
    issueDevToken(
      payload: DevTokenRequest,
      context?: Omit<ApiCallContext, 'accessToken'>,
    ): Promise<DevTokenResponse> {
      return request<DevTokenResponse>('/api/v1/dev-auth/token', {
        method: 'POST',
        body: payload,
        accessToken: '',
        ...context,
      });
    },
  };
}

export const authApi = createAuthApi();
