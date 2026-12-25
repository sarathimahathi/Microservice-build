package com.circleup.media_service.security;

import org.springframework.web.client.RestClient;

/**
 * Contract bridge isolating the external Group Service HTTP endpoint path, HTTP method,
 * authentication headers, and request/response DTO schema from {@link RestClientGroupAuthorizationClient}.
 *
 * <p>No production implementation exists in this repository until the external Group Service API
 * contract is supplied and confirmed.
 */
@FunctionalInterface
public interface GroupAuthorizationContract {

    /**
     * Executes the contract-specific Group Service HTTP request using the supplied bounded
     * {@link RestClient} and returns the translated authorization decision.
     */
    AuthorizationDecision evaluate(
            RestClient restClient,
            String groupId,
            String actorUserId,
            GroupPermissionAction action
    );

    sealed interface AuthorizationDecision permits Allowed, Denied, Unavailable {

        static AuthorizationDecision allow() {
            return Allowed.INSTANCE;
        }

        static AuthorizationDecision deny(String reason) {
            return new Denied(reason);
        }

        static AuthorizationDecision unavailable(String reason) {
            return new Unavailable(reason);
        }
    }

    final class Allowed implements AuthorizationDecision {
        private static final Allowed INSTANCE = new Allowed();

        private Allowed() {
        }
    }

    record Denied(String reason) implements AuthorizationDecision {
    }

    record Unavailable(String reason) implements AuthorizationDecision {
    }
}
