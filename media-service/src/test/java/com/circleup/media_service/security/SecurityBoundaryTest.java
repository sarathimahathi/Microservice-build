package com.circleup.media_service.security;

import com.circleup.media_service.config.GroupAuthorizationConfig;
import com.circleup.media_service.config.SecurityConfig;
import com.circleup.media_service.exception.AuthenticationRequiredException;
import com.circleup.media_service.exception.AuthorizationServiceException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import tools.jackson.databind.ObjectMapper;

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

        assertThatThrownBy(() -> groupAuthorizationClient.verifyReadPermission("group-1", "user-42"))
                .isInstanceOf(AuthorizationServiceException.class)
                .hasMessageContaining("not yet configured");

        assertThatThrownBy(() -> groupAuthorizationClient.verifyWritePermission("group-1", "user-42"))
                .isInstanceOf(AuthorizationServiceException.class)
                .hasMessageContaining("not yet configured");
    }

    @Test
    void validatesActorUserIdLengthAndBlanknessConsistently() {
        assertThatThrownBy(() -> ActorIdentityValidator.validateAndNormalize(null))
                .isInstanceOf(AuthenticationRequiredException.class);
        assertThatThrownBy(() -> ActorIdentityValidator.validateAndNormalize("   "))
                .isInstanceOf(AuthenticationRequiredException.class);

        String valid100 = "a".repeat(100);
        assertThat(ActorIdentityValidator.validateAndNormalize("  " + valid100 + "  "))
                .isEqualTo(valid100);

        String tooLong101 = "a".repeat(101);
        assertThatThrownBy(() -> ActorIdentityValidator.validateAndNormalize(tooLong101))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("100");
    }

    @Test
    void unconfiguredJwtDecoderAndGroupAuthorizationConfigFailClosedByDefault() {
        new ApplicationContextRunner()
                .withUserConfiguration(SecurityConfig.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    JwtDecoder decoder = ctx.getBean(JwtDecoder.class);
                    assertThatThrownBy(() -> decoder.decode("eyJhbGciOiJSUzI1NiJ9.e30.sig"))
                            .isInstanceOf(BadJwtException.class);
                });

        new ApplicationContextRunner()
                .withUserConfiguration(GroupAuthorizationConfig.class)
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(GroupAuthorizationClient.class))
                            .isInstanceOf(UnconfiguredGroupAuthorizationClient.class);
                });

        new ApplicationContextRunner()
                .withUserConfiguration(GroupAuthorizationConfig.class)
                .withPropertyValues(
                        "media.security.group-service.enabled=true",
                        "media.security.group-service.contract-verified=true",
                        "media.security.group-service.base-url=http://group-service:8083"
                )
                .run(ctx -> assertThat(ctx).hasFailed());
    }
}
