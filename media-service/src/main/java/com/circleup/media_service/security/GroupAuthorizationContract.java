package com.circleup.media_service.security;

import org.springframework.web.client.RestClient;

/**
 * Contract bridge isolating the external Group Service HTTP endpoint path, HTTP method,
 * authentication headers, and request/response DTO schema from {@link RestClientGroupAuthorizationClient}.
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

    record GroupMediaLimits(Long maxImageBytes, Long maxStorageBytes) {
        public static final GroupMediaLimits UNSPECIFIED = new GroupMediaLimits(null, null);
    }

    sealed interface AuthorizationDecision permits Allowed, Denied, Unavailable {

        static AuthorizationDecision allow() {
            return Allowed.INSTANCE;
        }

        static AuthorizationDecision allow(GroupMediaLimits limits) {
            return limits == null ? Allowed.INSTANCE : new Allowed(limits);
        }

        static AuthorizationDecision deny(String reason) {
            return new Denied(reason);
        }

        static AuthorizationDecision unavailable(String reason) {
            return new Unavailable(reason);
        }
    }

    final class Allowed implements AuthorizationDecision {
        private static final Allowed INSTANCE = new Allowed(GroupMediaLimits.UNSPECIFIED);
        private final GroupMediaLimits limits;

        private Allowed(GroupMediaLimits limits) {
            this.limits = limits == null ? GroupMediaLimits.UNSPECIFIED : limits;
        }

        public GroupMediaLimits limits() {
            return limits;
        }
    }

    record Denied(String reason) implements AuthorizationDecision {
    }

    record Unavailable(String reason) implements AuthorizationDecision {
    }
}
