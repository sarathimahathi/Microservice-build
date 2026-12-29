export function formatGroupDisplayName(groupId: string): string {
  const trimmed = groupId.trim();
  if (!trimmed) {
    return 'LooPzyy Workspace';
  }
  if (trimmed.length <= 24) {
    return `Group ${trimmed}`;
  }
  return `Group ${trimmed.slice(0, 8)}...${trimmed.slice(-4)}`;
}

export function buildGroupRouteWithQuery(basePath: string, groupId: string): string {
  const normalized = groupId.trim();
  if (!normalized) {
    return basePath;
  }
  if (
    basePath === '/dashboard' ||
    basePath === '/expenses' ||
    basePath === '/settlements' ||
    basePath === '/media' ||
    basePath === '/groups'
  ) {
    return `${basePath}?groupId=${encodeURIComponent(normalized)}`;
  }
  return basePath;
}
