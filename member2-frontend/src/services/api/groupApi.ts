import { apiRequest } from './client';
import type { ApiCallContext } from '../../types/api';
import type { GroupDetailsResponse, GroupDirectoryResponse } from '../../types/group';

export type GroupApiRequester = typeof apiRequest;

export function createGroupApi(request: GroupApiRequester = apiRequest) {
  return {
    async listGroups(context?: ApiCallContext): Promise<GroupDirectoryResponse> {
      const payload = await request<GroupDetailsResponse[] | { groups?: GroupDetailsResponse[] }>('/api/groups', {
        method: 'GET',
        ...context,
      });
      if (Array.isArray(payload)) {
        return payload;
      }
      if (payload && typeof payload === 'object' && Array.isArray(payload.groups)) {
        return payload.groups;
      }
      return [];
    },

    getGroup(groupId: string, context?: ApiCallContext): Promise<GroupDetailsResponse> {
      return request<GroupDetailsResponse>(`/api/groups/${encodeURIComponent(groupId)}`, {
        method: 'GET',
        ...context,
      });
    },
  };
}

export const groupApi = createGroupApi();
