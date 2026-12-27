package com.circleup.media_service.config;

import com.circleup.media_service.dto.ApiErrorResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import tools.jackson.databind.ObjectMapper;

/**
 * Stateless OAuth2 Resource Server security configuration for Media Service.
 * Validates Bearer JWTs (signature, timestamps, non-blank {@code sub}, and configured issuer/audience)
 * and fails closed with {@code 401 Unauthorized} when no JWT verification contract is configured.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties(MediaJwtProperties.class)
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            JwtAuthenticationConverter jwtAuthenticationConverter,
            ObjectMapper objectMapper,
            @Value("${media.security.openapi.public-access:false}") boolean openApiPublicAccess
    ) throws Exception {
        AuthenticationEntryPoint entryPoint = (request, response, authException) ->
                writeErrorResponse(response, HttpStatus.UNAUTHORIZED, "Unauthorized",
                        "Authentication is required", objectMapper);
        AccessDeniedHandler deniedHandler = (request, response, accessDeniedException) ->
                writeErrorResponse(response, HttpStatus.FORBIDDEN, "Forbidden",
                        "Access is denied", objectMapper);

        http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> {
                    authorize.requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll();
                    authorize.requestMatchers("/actuator/**").hasRole("ADMIN");
                    if (openApiPublicAccess) {
                        authorize.requestMatchers(
                                HttpMethod.GET,
                                "/v3/api-docs/**",
                                "/v3/api-docs.yaml",
                                "/swagger-ui/**",
                                "/swagger-ui.html"
                        ).permitAll();
                    }
                    authorize.requestMatchers("/api/v1/**").authenticated();
                    authorize.anyRequest().authenticated();
                })
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtAuthenticationConverter)
                        )
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(deniedHandler)
                )
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(deniedHandler)
                );

        return http.build();
    }

    /**
     * Maps the verified JWT {@code sub} claim to {@code Principal.getName()} and converts
     * configured role-claim entries into normalized authorities without duplicating prefixes.
     */
    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter(MediaJwtProperties jwtProperties) {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setPrincipalClaimName(JwtClaimNames.SUB);
        converter.setJwtGrantedAuthoritiesConverter(jwt -> extractRoleAuthorities(jwt, jwtProperties));
        return converter;
    }

    private static Collection<GrantedAuthority> extractRoleAuthorities(Jwt jwt, MediaJwtProperties jwtProperties) {
        String rolesClaim = jwtProperties != null ? trimToNull(jwtProperties.getRolesClaim()) : null;
        if (rolesClaim == null) {
            return Set.of();
        }

        Object rawClaim = jwt.getClaim(rolesClaim);
        if (rawClaim == null) {
            return Set.of();
        }

        Set<String> rawRoles = new LinkedHashSet<>();
        if (rawClaim instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item instanceof String roleValue) {
                    String trimmed = trimToNull(roleValue);
                    if (trimmed != null) {
                        rawRoles.add(trimmed);
                    }
                }
            }
        } else if (rawClaim instanceof String delimited) {
            Arrays.stream(delimited.split("[,\\s]+"))
                    .map(SecurityConfig::trimToNull)
                    .filter(roleValue -> roleValue != null)
                    .forEach(rawRoles::add);
        }

        String rolePrefix = jwtProperties.getRolePrefix() != null ? jwtProperties.getRolePrefix().trim() : "";
        Set<GrantedAuthority> authorities = new LinkedHashSet<>();
        for (String role : rawRoles) {
            String normalized = normalizeRoleAuthority(role, rolePrefix);
            authorities.add(new SimpleGrantedAuthority(normalized));
            if (isCircleAdminRole(role, rolePrefix)) {
                authorities.add(new SimpleGrantedAuthority("ROLE_ADMIN"));
            }
        }
        return authorities.stream().collect(Collectors.toUnmodifiableSet());
    }

    private static boolean isCircleAdminRole(String rawRole, String rolePrefix) {
        if ("circle-admin".equalsIgnoreCase(rawRole)) {
            return true;
        }
        return !rolePrefix.isEmpty() && (rolePrefix + "circle-admin").equalsIgnoreCase(rawRole);
    }

    private static String normalizeRoleAuthority(String rawRole, String rolePrefix) {
        if (rolePrefix.isEmpty()) {
            return rawRole;
        }
        if (rawRole.length() >= rolePrefix.length()
                && rawRole.regionMatches(true, 0, rolePrefix, 0, rolePrefix.length())) {
            return rolePrefix + rawRole.substring(rolePrefix.length());
        }
        return rolePrefix + rawRole;
    }

    /**
     * Builds a real JWKS/OIDC or RSA public-key {@link JwtDecoder} only when configured via
     * environment properties; otherwise registers a fail-closed {@link JwtDecoder} rejecting all
     * bearer tokens cleanly with 401.
     */
    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    public JwtDecoder mediaJwtDecoder(
            Environment environment,
            MediaJwtProperties jwtProperties,
            ResourceLoader resourceLoader
    ) {
        String jwkSetUri = trimToNull(environment.getProperty("spring.security.oauth2.resourceserver.jwt.jwk-set-uri"));
        String issuerUri = trimToNull(environment.getProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri"));
        String publicKeyLocation = trimToNull(
                environment.getProperty("spring.security.oauth2.resourceserver.jwt.public-key-location"));
        String configuredExpectedIssuer = trimToNull(jwtProperties.getExpectedIssuer());
        String effectiveIssuer = configuredExpectedIssuer != null ? configuredExpectedIssuer : issuerUri;
        String audience = trimToNull(jwtProperties.getExpectedAudience());
        if (audience == null) {
            audience = trimToNull(jwtProperties.getAudience());
        }

        if (jwkSetUri != null) {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
            decoder.setJwtValidator(createJwtValidator(effectiveIssuer, audience));
            return decoder;
        }
        if (issuerUri != null) {
            NimbusJwtDecoder decoder = (NimbusJwtDecoder) JwtDecoders.fromIssuerLocation(issuerUri);
            decoder.setJwtValidator(createJwtValidator(effectiveIssuer, audience));
            return decoder;
        }
        if (publicKeyLocation != null) {
            RSAPublicKey publicKey = loadRsaPublicKey(resourceLoader, publicKeyLocation);
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey).build();
            decoder.setJwtValidator(createJwtValidator(effectiveIssuer, audience));
            return decoder;
        }

        log.warn("No JWT issuer-uri, jwk-set-uri, or public-key-location configured; bearer token authentication will fail closed (401)");
        return token -> {
            throw new BadJwtException("JWT issuer, JWK Set URI, or public key location is not configured");
        };
    }

    private static RSAPublicKey loadRsaPublicKey(ResourceLoader resourceLoader, String publicKeyLocation) {
        Resource resource = resourceLoader.getResource(publicKeyLocation);
        if (!resource.exists()) {
            throw new IllegalStateException(
                    "Configured JWT public key resource does not exist: " + publicKeyLocation);
        }
        try (InputStream inputStream = resource.getInputStream()) {
            RSAPublicKey key = RsaKeyConverters.x509().convert(inputStream);
            if (key == null) {
                throw new IllegalStateException(
                        "Failed to parse RSA public key from location: " + publicKeyLocation);
            }
            return key;
        } catch (IOException | RuntimeException ex) {
            if (ex instanceof IllegalStateException ise) {
                throw ise;
            }
            throw new IllegalStateException(
                    "Failed to load RSA public key from configured location: " + publicKeyLocation, ex);
        }
    }

    /**
     * Builds a reusable JWT validator enforcing timestamp validity, non-blank {@code sub},
     * and optional issuer/audience matching when configured.
     */
    public static OAuth2TokenValidator<Jwt> createJwtValidator(String expectedIssuer, String expectedAudience) {
        List<OAuth2TokenValidator<Jwt>> validators = new ArrayList<>();
        validators.add(new JwtTimestampValidator());
        validators.add(new JwtClaimValidator<String>(
                JwtClaimNames.SUB,
                sub -> sub != null && !sub.isBlank()
        ));
        String normalizedIssuer = trimToNull(expectedIssuer);
        if (normalizedIssuer != null) {
            validators.add(new JwtIssuerValidator(normalizedIssuer));
        }
        String normalizedAudience = trimToNull(expectedAudience);
        if (normalizedAudience != null) {
            OAuth2Error invalidAudienceError = new OAuth2Error(
                    "invalid_token",
                    "The required audience is missing",
                    null
            );
            validators.add(jwt -> {
                Collection<String> aud = jwt.getAudience();
                return (aud != null && aud.contains(normalizedAudience))
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(invalidAudienceError);
            });
        }
        return new DelegatingOAuth2TokenValidator<>(validators);
    }

    private void writeErrorResponse(
            HttpServletResponse response,
            HttpStatus status,
            String error,
            String message,
            ObjectMapper objectMapper
    ) throws IOException {
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        ApiErrorResponse body = new ApiErrorResponse(Instant.now(), status.value(), error, message, Map.of());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
