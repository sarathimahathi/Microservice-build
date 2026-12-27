package com.circleup.admin_service.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.circleup.admin_service.exception.InvalidSecurityConfigurationException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import tools.jackson.databind.json.JsonMapper;

class FailClosedSecurityConfigurationTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @SuppressWarnings("unchecked")
    void securityConfigFailsClosedWhenJwtDecoderIsUnavailable() {
        SecurityConfig securityConfig = new SecurityConfig();
        ObjectProvider<JwtDecoder> emptyProvider = Mockito.mock(ObjectProvider.class);
        Mockito.when(emptyProvider.getIfAvailable()).thenReturn(null);

        AdminJwtProperties props = new AdminJwtProperties();
        JwtRoleConverter converter = new JwtRoleConverter(props);
        JsonMapper mapper = JsonMapper.builder().build();

        assertThatThrownBy(() -> securityConfig.securityFilterChain(
                Mockito.mock(HttpSecurity.class),
                emptyProvider,
                converter,
                new SecurityAuthenticationEntryPoint(mapper),
                new SecurityAccessDeniedHandler(mapper),
                new AdminOpenApiProperties()
        ))
                .isInstanceOf(InvalidSecurityConfigurationException.class)
                .hasMessageContaining("JWT validation is not configured");
    }

    @Test
    void actorIdentityResolverRejectsAnonymousAndUnauthenticatedPrincipals() {
        ActorIdentityResolver resolver = new ActorIdentityResolver(new AdminJwtProperties());

        SecurityContextHolder.clearContext();
        assertThatThrownBy(resolver::requireAuthenticatedActor)
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);

        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                "key",
                "anonymousUser",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")
        ));
        assertThatThrownBy(resolver::requireAuthenticatedActor)
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void jwtRoleConverterHandlesCollectionAndDelimitedRolesWithoutDoublePrefix() {
        AdminJwtProperties props = new AdminJwtProperties();
        props.setRolesClaim("authorities");
        props.setRolePrefix("ROLE_");
        JwtRoleConverter converter = new JwtRoleConverter(props);

        Jwt collectionJwt = Jwt.withTokenValue("tok-1")
                .header("alg", "RS256")
                .subject("admin-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .claim("authorities", List.of("admin", "ROLE_MODERATOR", "  "))
                .build();

        AbstractAuthenticationToken token1 = converter.convert(collectionJwt);
        assertThat(token1.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_MODERATOR");

        Jwt stringJwt = Jwt.withTokenValue("tok-2")
                .header("alg", "RS256")
                .subject("mod-2")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .claim("authorities", "moderator, role_admin")
                .build();

        AbstractAuthenticationToken token2 = converter.convert(stringJwt);
        assertThat(token2.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_MODERATOR", "ROLE_ADMIN");

        Jwt circleAdminJwt = Jwt.withTokenValue("tok-circle-admin")
                .header("alg", "RS256")
                .subject("cadm-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .claim("authorities", List.of("circle-member", "circle-admin"))
                .build();

        AbstractAuthenticationToken circleAdminToken = converter.convert(circleAdminJwt);
        assertThat(circleAdminToken.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .contains("ROLE_CIRCLE-MEMBER", "ROLE_CIRCLE-ADMIN", "ROLE_ADMIN");

        Jwt missingSubjectJwt = new Jwt(
                "tok-3",
                Instant.now(),
                Instant.now().plusSeconds(60),
                Map.of("alg", "RS256"),
                Map.of("authorities", List.of("ADMIN"))
        );
        assertThatThrownBy(() -> converter.convert(missingSubjectJwt))
                .isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    void adminJwtDecoderFailsClosedWhenUnconfiguredAndSupportsJwkSetWithIssuerValidator() {
        SecurityConfig securityConfig = new SecurityConfig();
        DefaultResourceLoader resourceLoader = new DefaultResourceLoader();
        AdminJwtProperties props = new AdminJwtProperties();
        props.setExpectedIssuer("https://identity.circleup.test");
        props.setExpectedAudience(List.of("circleup-admin"));

        assertThatThrownBy(() -> securityConfig.adminJwtDecoder(new MockEnvironment(), resourceLoader, props))
                .isInstanceOf(InvalidSecurityConfigurationException.class)
                .hasMessageContaining("JWT validation is not configured");

        MockEnvironment missingKeyEnv = new MockEnvironment()
                .withProperty("spring.security.oauth2.resourceserver.jwt.public-key-location", "file:/nonexistent/admin-jwt.pem");
        assertThatThrownBy(() -> securityConfig.adminJwtDecoder(missingKeyEnv, resourceLoader, props))
                .isInstanceOf(InvalidSecurityConfigurationException.class);

        MockEnvironment jwkEnv = new MockEnvironment()
                .withProperty("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", "https://identity.circleup.test/.well-known/jwks.json");
        JwtDecoder jwkDecoder = securityConfig.adminJwtDecoder(jwkEnv, resourceLoader, props);
        assertThat(jwkDecoder).isNotNull();
    }
}
