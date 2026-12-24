package com.circleup.media_service.security;

/**
 * Authorization boundary for verifying whether an authenticated actor belongs to a group
 * and may upload media to it via the external Group Service.
 */
public interface GroupAuthorizationClient {

    /**
     * Verifies upload permission for {@code actorUserId} in {@code groupId}.
     * Throws {@link com.circleup.media_service.exception.GroupAccessDeniedException} if unauthorized, or
     * {@link com.circleup.media_service.exception.AuthorizationServiceException} if Group Service cannot be verified.
     */
    void verifyUploadPermission(String groupId, String actorUserId);
}
