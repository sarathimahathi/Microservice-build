package com.circleup.media_service.security;

import com.circleup.media_service.exception.AuthenticationRequiredException;

/**
 * Shared validation utility enforcing consistent authenticated actor identifier rules
 * across all Media Service entry points without silent truncation.
 */
public final class ActorIdentityValidator {

    public static final int MAX_ACTOR_USER_ID_LENGTH = 100;

    private ActorIdentityValidator() {
    }

    /**
     * Validates that {@code actorUserId} is non-null, non-blank, and does not exceed
     * {@value #MAX_ACTOR_USER_ID_LENGTH} trimmed characters.
     */
    public static String validateAndNormalize(String actorUserId) {
        if (actorUserId == null || actorUserId.isBlank()) {
            throw new AuthenticationRequiredException("Authenticated actor user ID is required");
        }
        String trimmed = actorUserId.trim();
        if (trimmed.length() > MAX_ACTOR_USER_ID_LENGTH) {
            throw new IllegalArgumentException(
                    "Authenticated actor user ID exceeds maximum length of " + MAX_ACTOR_USER_ID_LENGTH
            );
        }
        return trimmed;
    }
}
