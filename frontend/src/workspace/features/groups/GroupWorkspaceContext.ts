import { createContext, useContext } from "react";
import type { GroupDetailsResponse } from "../../types/group";
export const WorkspaceGroup = createContext<GroupDetailsResponse | undefined>(
  undefined,
);
export function useGroupWorkspace() {
  const activeGroupDetails = useContext(WorkspaceGroup);
  const memberName = (id: string) =>
    activeGroupDetails?.members.find((m) => m.uid === id)?.name || id;
  return {
    memberName,
    activeGroupId: activeGroupDetails?.id || "",
    activeGroupDetails,
  };
}
