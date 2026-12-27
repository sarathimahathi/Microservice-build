package com.circleup.media_service.security;

/**
 * Authorization boundary for verifying whether an authenticated actor belongs to a group
 * and may upload or retrieve media for it via the external Group Service.
 */
public interface GroupAuthorizationClient {

    /**
     * Verifies upload permission for {@code actorUserId} in {@code groupId}.
     * Throws {@link com.circleup.media_service.exception.GroupAccessDeniedException} if unauthorized, or
     * {@link com.circleup.media_service.exception.AuthorizationServiceException} if Group Service cannot be verified.
     */
    void verifyUploadPermission(String groupId, String actorUserId);

    /**
     * Verifies read/gallery access permission for {@code actorUserId} in {@code groupId}.
     * Throws {@link com.circleup.media_service.exception.GroupAccessDeniedException} if unauthorized, or
     * {@link com.circleup.media_service.exception.AuthorizationServiceException} if Group Service cannot be verified.
     */
    void verifyReadPermission(String groupId, String actorUserId);

    /**
     * Verifies write/modification permission (e.g., album creation, item curation, deletion)
     * for {@code actorUserId} in {@code groupId}.
     */
    void verifyWritePermission(String groupId, String actorUserId);

    /**
     * Returns any media size/quota limits resolved by the most recent group authorization check
     * for {@code groupId} on the current execution context, or {@link GroupAuthorizationContract.GroupMediaLimits#UNSPECIFIED}
     * if the active contract/client does not supply per-group limits.
     */
    default GroupAuthorizationContract.GroupMediaLimits getResolvedMediaLimits(String groupId) {
        return GroupAuthorizationContract.GroupMediaLimits.UNSPECIFIED;
    }
}
