package com.circleup.expense_service.client;

import com.circleup.expense_service.exception.ExternalServiceUnavailableException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Fail-closed fallback used when Group Service integration is disabled or unconfigured.
 */
@Component
@ConditionalOnProperty(
        name = "circleup.group-service.enabled",
        havingValue = "false",
        matchIfMissing = true
)
public class FailClosedGroupMembershipClient implements GroupMembershipClient {

    @Override
    public void validateGroupAccess(String groupId, String actorUserId) {
        throw new ExternalServiceUnavailableException(
                "Group validation service is unavailable"
        );
    }

    @Override
    public void validateGroupMembers(
            String groupId,
            String actorUserId,
            Set<String> memberUserIds) {

        throw new ExternalServiceUnavailableException(
                "Group validation service is unavailable"
        );
    }
}
