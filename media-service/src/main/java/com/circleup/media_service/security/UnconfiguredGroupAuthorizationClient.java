package com.circleup.media_service.security;

import com.circleup.media_service.exception.AuthorizationServiceException;
import org.springframework.stereotype.Component;

/**
 * Fail-closed placeholder until the external Group Service authorization client contract is configured.
 * Never bypasses membership checks or allows arbitrary group uploads.
 */
@Component
public class UnconfiguredGroupAuthorizationClient implements GroupAuthorizationClient {

    @Override
    public void verifyUploadPermission(String groupId, String actorUserId) {
        throw new AuthorizationServiceException(
                "Group Service authorization integration is not yet configured; upload permission cannot be verified"
        );
    }
}
