package com.circleup.media_service.security;

import com.circleup.media_service.exception.AuthenticationRequiredException;
import com.circleup.media_service.exception.AuthorizationServiceException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityBoundaryTest {

    private final ServletActorAuthenticationResolver authResolver = new ServletActorAuthenticationResolver();
    private final UnconfiguredGroupAuthorizationClient groupAuthorizationClient = new UnconfiguredGroupAuthorizationClient();

    @Test
    void rejectsMissingPrincipalAndDoesNotTrustRawHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-User-Id", "spoofed-user-123");

        assertThatThrownBy(() -> authResolver.resolveAuthenticatedUserId(request))
                .isInstanceOf(AuthenticationRequiredException.class);
    }

    @Test
    void rejectsBlankPrincipalName() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setUserPrincipal(() -> "   ");

        assertThatThrownBy(() -> authResolver.resolveAuthenticatedUserId(request))
                .isInstanceOf(AuthenticationRequiredException.class);
    }

    @Test
    void resolvesVerifiedPrincipalName() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setUserPrincipal(() -> "  user-42  ");

        assertThat(authResolver.resolveAuthenticatedUserId(request)).isEqualTo("user-42");
    }

    @Test
    void defaultGroupAuthorizationFailsClosedUntilContractIsConfigured() {
        assertThatThrownBy(() -> groupAuthorizationClient.verifyUploadPermission("group-1", "user-42"))
                .isInstanceOf(AuthorizationServiceException.class)
                .hasMessageContaining("not yet configured");
    }
}
