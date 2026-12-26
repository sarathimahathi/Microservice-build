package com.circleup.admin_service.security;

import com.circleup.admin_service.exception.InvalidSecurityConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Fail-closed OAuth2 Resource Server security boundary for Admin Service.
 * Requires a real {@link JwtDecoder} backed by configured Identity Service
 * issuer, JWK set, or public key properties.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties({AdminJwtProperties.class, AdminOpenApiProperties.class})
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            ObjectProvider<JwtDecoder> jwtDecoderProvider,
            JwtRoleConverter jwtRoleConverter,
            SecurityAuthenticationEntryPoint authenticationEntryPoint,
            SecurityAccessDeniedHandler accessDeniedHandler,
            AdminOpenApiProperties openApiProperties
    ) {
        JwtDecoder jwtDecoder = jwtDecoderProvider.getIfAvailable();
        if (jwtDecoder == null) {
            throw new InvalidSecurityConfigurationException(
                    "OAuth2 Resource Server JWT validation is not configured. "
                            + "Provide spring.security.oauth2.resourceserver.jwt.issuer-uri, "
                            + "jwk-set-uri, or public-key-location."
            );
        }

        return http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                )
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll();
                    auth.requestMatchers("/actuator/**").hasRole(AdminRoles.ADMIN);

                    if (openApiProperties.isPublicAccess()) {
                        auth.requestMatchers(
                                HttpMethod.GET,
                                "/v3/api-docs/**",
                                "/v3/api-docs.yaml",
                                "/swagger-ui/**",
                                "/swagger-ui.html"
                        ).permitAll();
                    } else {
                        auth.requestMatchers(
                                "/v3/api-docs/**",
                                "/v3/api-docs.yaml",
                                "/swagger-ui/**",
                                "/swagger-ui.html"
                        ).hasAnyRole(AdminRoles.ADMIN, AdminRoles.MODERATOR);
                    }

                    auth.requestMatchers("/api/v1/admin/audit-logs/**").hasRole(AdminRoles.ADMIN);
                    auth.requestMatchers("/api/v1/admin/**").hasAnyRole(AdminRoles.ADMIN, AdminRoles.MODERATOR);
                    auth.anyRequest().authenticated();
                })
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtRoleConverter)
                        )
                )
                .build();
    }

    /**
     * Builds the fail-closed {@link JwtDecoder} from configured {@code jwk-set-uri},
     * {@code issuer-uri}, or {@code public-key-location} and enforces configurable issuer,
     * audience, timestamp, and user-identifier validation across every supported decoder mode.
     */
    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    public JwtDecoder adminJwtDecoder(
            Environment environment,
            ResourceLoader resourceLoader,
            AdminJwtProperties jwtProperties
    ) {
        String jwkSetUri = trimToNull(environment.getProperty("spring.security.oauth2.resourceserver.jwt.jwk-set-uri"));
        String issuerUri = trimToNull(environment.getProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri"));
        String publicKeyLocation = trimToNull(
                environment.getProperty("spring.security.oauth2.resourceserver.jwt.public-key-location"));
        String configuredExpectedIssuer = trimToNull(jwtProperties.getExpectedIssuer());
        String effectiveIssuer = configuredExpectedIssuer != null ? configuredExpectedIssuer : issuerUri;

        OAuth2TokenValidator<Jwt> validator = createJwtValidator(
                effectiveIssuer,
                jwtProperties.getExpectedAudience(),
                jwtProperties.getUserIdClaim()
        );

        if (jwkSetUri != null) {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
            decoder.setJwtValidator(validator);
            return decoder;
        }
        if (issuerUri != null) {
            NimbusJwtDecoder decoder = (NimbusJwtDecoder) JwtDecoders.fromIssuerLocation(issuerUri);
            decoder.setJwtValidator(validator);
            return decoder;
        }
        if (publicKeyLocation != null) {
            RSAPublicKey publicKey = loadRsaPublicKey(resourceLoader, publicKeyLocation);
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey).build();
            decoder.setJwtValidator(validator);
            return decoder;
        }

        throw new InvalidSecurityConfigurationException(
                "OAuth2 Resource Server JWT validation is not configured. "
                        + "Provide spring.security.oauth2.resourceserver.jwt.issuer-uri, "
                        + "jwk-set-uri, or public-key-location."
        );
    }

    /**
     * Builds the JWT claim validator enforcing timestamp validity, non-blank subject/user-id,
     * and optional issuer/audience matching when configured.
     */
    public static OAuth2TokenValidator<Jwt> createJwtValidator(
            String expectedIssuer,
            List<String> expectedAudience,
            String userIdClaim
    ) {
        List<OAuth2TokenValidator<Jwt>> validators = new ArrayList<>();
        validators.add(new JwtTimestampValidator());
        String effectiveUserIdClaim = trimToNull(userIdClaim) != null ? userIdClaim.trim() : JwtClaimNames.SUB;
        validators.add(new JwtClaimValidator<String>(
                effectiveUserIdClaim,
                value -> value != null && !value.isBlank()
        ));

        String normalizedIssuer = trimToNull(expectedIssuer);
        if (normalizedIssuer != null) {
            validators.add(new JwtIssuerValidator(normalizedIssuer));
        }

        List<String> normalizedAudiences = expectedAudience == null
                ? List.of()
                : expectedAudience.stream()
                        .map(SecurityConfig::trimToNull)
                        .filter(java.util.Objects::nonNull)
                        .toList();
        if (!normalizedAudiences.isEmpty()) {
            OAuth2Error invalidAudienceError = new OAuth2Error(
                    "invalid_token",
                    "The required audience is missing",
                    null
            );
            validators.add(jwt -> {
                Collection<String> aud = jwt.getAudience();
                boolean matches = aud != null && normalizedAudiences.stream().anyMatch(aud::contains);
                return matches
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(invalidAudienceError);
            });
        }

        return new DelegatingOAuth2TokenValidator<>(validators);
    }

    private static RSAPublicKey loadRsaPublicKey(ResourceLoader resourceLoader, String publicKeyLocation) {
        Resource resource = resourceLoader.getResource(publicKeyLocation);
        if (!resource.exists()) {
            throw new InvalidSecurityConfigurationException(
                    "Configured JWT public key resource does not exist: " + publicKeyLocation);
        }
        try (InputStream inputStream = resource.getInputStream()) {
            RSAPublicKey key = RsaKeyConverters.x509().convert(inputStream);
            if (key == null) {
                throw new InvalidSecurityConfigurationException(
                        "Failed to parse RSA public key from location: " + publicKeyLocation);
            }
            return key;
        } catch (IOException | RuntimeException ex) {
            if (ex instanceof InvalidSecurityConfigurationException ise) {
                throw ise;
            }
            throw new InvalidSecurityConfigurationException(
                    "Failed to load RSA public key from configured location: " + publicKeyLocation, ex);
        }
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
