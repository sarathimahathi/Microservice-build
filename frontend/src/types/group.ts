export interface GroupMemberInfo {
  uid: string;
  name: string;
  role?: 'OWNER' | 'MEMBER' | string;
  membership?: string;
}

export interface GroupRulesInfo {
  capacity?: number;
  expenses?: boolean;
  events?: boolean;
  pins?: boolean;
  minimum?: number;
  photos?: boolean;
  calls?: boolean;
  imageMb?: number;
  storageMb?: number;
  participants?: number;
  minutes?: number;
}

export interface GroupDetailsResponse {
  id: string;
  name: string;
  description?: string;
  owner: string;
  invite?: string;
  members: GroupMemberInfo[];
  rules: GroupRulesInfo;
}

export interface GroupDirectoryResponse {
  groups: GroupDetailsResponse[];
}
