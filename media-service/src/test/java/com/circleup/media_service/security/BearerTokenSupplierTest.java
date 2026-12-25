package com.circleup.media_service.security;

import com.circleup.media_service.exception.AuthenticationRequiredException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BearerTokenSupplierTest {

    private final BearerTokenSupplier supplier = new BearerTokenSupplier();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsVerifiedBearerTokenWhenSubjectMatchesExpectedActor() {
        String rawToken = "verified.jwt.secret-token";
        Jwt jwt = Jwt.withTokenValue(rawToken)
                .header("alg", "RS256")
                .subject("user-42")
                .issuedAt(Instant.now().minusSeconds(30))
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(
                jwt,
                List.of(new SimpleGrantedAuthority("ROLE_circle-member")),
                "user-42"
        );
        SecurityContextHolder.getContext().setAuthentication(authentication);

        assertThat(supplier.getVerifiedBearerToken("  user-42  ")).isEqualTo(rawToken);
    }

    @Test
    void rejectsMissingOrNonJwtAuthentication() {
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> supplier.getVerifiedBearerToken("user-42"))
                .isInstanceOf(AuthenticationRequiredException.class);

        TestingAuthenticationToken nonJwtAuth = new TestingAuthenticationToken("user-42", "creds", "ROLE_circle-member");
        nonJwtAuth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(nonJwtAuth);

        assertThatThrownBy(() -> supplier.getVerifiedBearerToken("user-42"))
                .isInstanceOf(AuthenticationRequiredException.class);
    }

    @Test
    void rejectsUnauthenticatedJwtTokenAndSubjectMismatch() {
        Jwt jwt = Jwt.withTokenValue("valid.token.value")
                .header("alg", "RS256")
                .subject("actual-user")
                .build();

        // Constructor without authorities marks token unauthenticated
        JwtAuthenticationToken unauthenticatedToken = new JwtAuthenticationToken(jwt);
        SecurityContextHolder.getContext().setAuthentication(unauthenticatedToken);
        assertThatThrownBy(() -> supplier.getVerifiedBearerToken("actual-user"))
                .isInstanceOf(AuthenticationRequiredException.class);

        // Authenticated token for different user
        JwtAuthenticationToken mismatchedAuth = new JwtAuthenticationToken(jwt, List.of(), "actual-user");
        SecurityContextHolder.getContext().setAuthentication(mismatchedAuth);
        assertThatThrownBy(() -> supplier.getVerifiedBearerToken("other-user"))
                .isInstanceOf(AuthenticationRequiredException.class)
                .hasMessageNotContaining("valid.token.value");
    }

    @Test
    void rejectsBlankTokenValueWithoutExposingTokenData() {
        Jwt mockJwt = mock(Jwt.class);
        when(mockJwt.getSubject()).thenReturn("user-42");
        when(mockJwt.getTokenValue()).thenReturn("   ");
        JwtAuthenticationToken auth = new JwtAuthenticationToken(mockJwt, List.of(), "user-42");
        SecurityContextHolder.getContext().setAuthentication(auth);

        assertThatThrownBy(() -> supplier.getVerifiedBearerToken("user-42"))
                .isInstanceOf(AuthenticationRequiredException.class)
                .hasMessageContaining("blank");
    }
}
