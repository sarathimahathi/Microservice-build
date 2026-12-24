package com.circleup.expense_service.client;

import java.util.Set;

/**
 * Integration boundary for validating group existence and membership with CircleUp Group Service.
 */
public interface GroupMembershipClient {

    /**
     * Verifies that the group exists and the authenticated caller belongs to it.
     */
    void validateGroupAccess(String groupId, String actorUserId);

    /**
     * Verifies that the group exists, the authenticated caller belongs to it,
     * and all referenced participant/settlement user IDs are valid members of the group.
     */
    void validateGroupMembers(String groupId, String actorUserId, Set<String> memberUserIds);
}
