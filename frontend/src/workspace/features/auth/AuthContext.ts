import { me, workspaceRoles } from "../../../api";
export function useAuth() {
  const roles = workspaceRoles();
  const hasRole = (role: string) => roles.includes(role);
  return {
    session: { userId: me.uid },
    hasRole,
    hasAnyRole: (list: string[]) => list.some(hasRole),
  };
}
