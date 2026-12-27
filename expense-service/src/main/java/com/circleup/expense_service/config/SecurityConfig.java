package com.circleup.expense_service.config;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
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
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    private final ObjectMapper objectMapper;
    private final boolean permitSwagger;
    private final String rolesClaim;
    private final String rolePrefix;

    public SecurityConfig(
            ObjectMapper objectMapper,
            @Value("${circleup.security.permit-swagger:false}") boolean permitSwagger,
            @Value("${circleup.security.jwt.roles-claim:roles}") String rolesClaim,
            @Value("${circleup.security.jwt.role-prefix:ROLE_}") String rolePrefix) {

        this.objectMapper = objectMapper;
        this.permitSwagger = permitSwagger;
        this.rolesClaim = rolesClaim;
        this.rolePrefix = rolePrefix;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtAuthenticationConverter jwtAuthenticationConverter) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll();
                    auth.requestMatchers("/actuator/**").hasRole("ADMIN");

                    if (permitSwagger) {
                        auth.requestMatchers(
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html"
                        ).permitAll();
                    }

                    auth.anyRequest().authenticated();
                })
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint())
                        .accessDeniedHandler(accessDeniedHandler()))
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(authenticationEntryPoint())
                        .accessDeniedHandler(accessDeniedHandler())
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter)));

        return http.build();
    }

    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter scopeConverter = new JwtGrantedAuthoritiesConverter();
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setPrincipalClaimName(JwtClaimNames.SUB);
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Set<GrantedAuthority> combined = new LinkedHashSet<>(scopeConverter.convert(jwt));
            combined.addAll(extractRoleAuthorities(jwt));
            return combined;
        });
        return converter;
    }

    private Collection<GrantedAuthority> extractRoleAuthorities(Jwt jwt) {
        String claimName = trimToNull(rolesClaim);
        if (claimName == null) {
            return Set.of();
        }
        Object rawClaim = jwt.getClaim(claimName);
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

        String prefix = rolePrefix == null ? "ROLE_" : rolePrefix.trim().toUpperCase(Locale.ROOT);
        Set<GrantedAuthority> authorities = new LinkedHashSet<>();
        for (String role : rawRoles) {
            String upper = role.toUpperCase(Locale.ROOT);
            String normalized = (!prefix.isEmpty() && !upper.startsWith(prefix))
                    ? prefix + upper
                    : upper;
            authorities.add(new SimpleGrantedAuthority(normalized));
            if ("CIRCLE-ADMIN".equals(upper) || "ROLE_CIRCLE-ADMIN".equals(normalized)) {
                authorities.add(new SimpleGrantedAuthority("ROLE_ADMIN"));
            }
        }
        return authorities.stream().collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Resolves a real {@link JwtDecoder} from configured {@code jwk-set-uri}, {@code issuer-uri},
     * or {@code public-key-location} and enforces configurable issuer/audience validation;
     * otherwise registers a fail-closed {@link JwtDecoder} that rejects all bearer tokens with 401.
     */
    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    public JwtDecoder expenseJwtDecoder(Environment environment, ResourceLoader resourceLoader) {
        String jwkSetUri = trimToNull(environment.getProperty("spring.security.oauth2.resourceserver.jwt.jwk-set-uri"));
        String issuerUri = trimToNull(environment.getProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri"));
        String publicKeyLocation = trimToNull(
                environment.getProperty("spring.security.oauth2.resourceserver.jwt.public-key-location"));
        String configuredExpectedIssuer = trimToNull(environment.getProperty("circleup.security.jwt.expected-issuer"));
        String effectiveIssuer = configuredExpectedIssuer != null ? configuredExpectedIssuer : issuerUri;
        String expectedAudience = trimToNull(environment.getProperty("circleup.security.jwt.expected-audience"));

        OAuth2TokenValidator<Jwt> validator = createJwtValidator(effectiveIssuer, expectedAudience);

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

        log.warn("No JWT issuer-uri, jwk-set-uri, or public-key-location configured; bearer token authentication will fail closed (401)");
        return token -> {
            throw new BadJwtException("JWT authentication provider is not configured");
        };
    }

    /**
     * Builds the JWT claim validator enforcing timestamp validity, non-blank {@code sub},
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

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    @Bean
    public AuthenticationEntryPoint authenticationEntryPoint() {
        return (request, response, authException) ->
                writeErrorResponse(
                        response,
                        HttpStatus.UNAUTHORIZED,
                        "Authentication is required"
                );
    }

    @Bean
    public AccessDeniedHandler accessDeniedHandler() {
        return (request, response, accessDeniedException) ->
                writeErrorResponse(
                        response,
                        HttpStatus.FORBIDDEN,
                        "Access is denied"
                );
    }

    private void writeErrorResponse(
            HttpServletResponse response,
            HttpStatus status,
            String message) throws IOException {

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message);

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
