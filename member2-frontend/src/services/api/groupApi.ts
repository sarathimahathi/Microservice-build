import { apiRequest } from './client';
import type { ApiCallContext } from '../../types/api';
import type { GroupDetailsResponse, GroupDirectoryResponse } from '../../types/group';

export type GroupApiRequester = typeof apiRequest;

export function createGroupApi(request: GroupApiRequester = apiRequest) {
  return {
    listGroups(context?: ApiCallContext): Promise<GroupDirectoryResponse> {
      return request<GroupDirectoryResponse>('/api/groups', {
        method: 'GET',
        ...context,
      });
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
