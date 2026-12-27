package com.circleup.media_service.grpc;

import com.circleup.media_service.config.CorrelationIdSupport;
import com.circleup.media_service.config.MediaJwtProperties;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Enforces RS256 JWT authentication, moderator/admin RBAC, optional internal shared-secret
 * defense-in-depth, and correlation-ID propagation for Media moderation gRPC endpoints.
 */
@Component
@EnableConfigurationProperties(MediaGrpcProperties.class)
public class MediaGrpcAuthInterceptor implements ServerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(MediaGrpcAuthInterceptor.class);

    public static final Metadata.Key<String> AUTHORIZATION_HEADER =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    public static final Metadata.Key<String> CORRELATION_ID_HEADER =
            Metadata.Key.of("x-correlation-id", Metadata.ASCII_STRING_MARSHALLER);
    public static final Metadata.Key<String> CALLER_SERVICE_HEADER =
            Metadata.Key.of("x-caller-service", Metadata.ASCII_STRING_MARSHALLER);
    public static final Metadata.Key<String> INTERNAL_SERVICE_TOKEN_HEADER =
            Metadata.Key.of("x-internal-service-token", Metadata.ASCII_STRING_MARSHALLER);

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtDecoder jwtDecoder;
    private final MediaJwtProperties jwtProperties;
    private final MediaGrpcProperties grpcProperties;

    public MediaGrpcAuthInterceptor(
            JwtDecoder jwtDecoder,
            MediaJwtProperties jwtProperties,
            MediaGrpcProperties grpcProperties
    ) {
        this.jwtDecoder = jwtDecoder;
        this.jwtProperties = jwtProperties;
        this.grpcProperties = grpcProperties;
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call,
            Metadata headers,
            ServerCallHandler<ReqT, RespT> next
    ) {
        String correlationId = CorrelationIdSupport.resolveOrGenerate(headers.get(CORRELATION_ID_HEADER), null);

        if (!validateInternalServiceSecret(headers, call.getMethodDescriptor().getFullMethodName())) {
            call.close(Status.PERMISSION_DENIED.withDescription("Caller service authentication failed"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        String authHeader = headers.get(AUTHORIZATION_HEADER);
        if (!StringUtils.hasText(authHeader) || !authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            call.close(Status.UNAUTHENTICATED.withDescription("Missing Bearer JWT credential"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        String rawToken = authHeader.substring(BEARER_PREFIX.length()).trim();
        if (rawToken.isEmpty()) {
            call.close(Status.UNAUTHENTICATED.withDescription("Empty Bearer JWT credential"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(rawToken);
        } catch (JwtException ex) {
            log.warn("Rejected Media gRPC call {} due to invalid JWT ({})",
                    call.getMethodDescriptor().getFullMethodName(), ex.getClass().getSimpleName());
            call.close(Status.UNAUTHENTICATED.withDescription("Invalid or expired JWT"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        String subject = jwt.getSubject();
        if (!StringUtils.hasText(subject)) {
            call.close(Status.UNAUTHENTICATED.withDescription("JWT missing required sub claim"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        Set<String> roles = extractNormalizedRoles(jwt);
        if (!roles.contains("ROLE_ADMIN") && !roles.contains("ROLE_MODERATOR")) {
            log.warn("Denied Media gRPC call {} for actor {}: missing ADMIN/MODERATOR role",
                    call.getMethodDescriptor().getFullMethodName(), subject);
            call.close(Status.PERMISSION_DENIED.withDescription("Requires ADMIN or MODERATOR role"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        Context enriched = Context.current()
                .withValue(MediaGrpcAuthContext.ACTOR_USER_ID, subject.trim())
                .withValue(MediaGrpcAuthContext.ACTOR_ROLES, Set.copyOf(roles))
                .withValue(MediaGrpcAuthContext.CORRELATION_ID, correlationId);

        ServerCall.Listener<ReqT> delegate = Contexts.interceptCall(enriched, call, headers, next);
        return new MdcServerCallListener<>(delegate, correlationId);
    }

    private boolean validateInternalServiceSecret(Metadata headers, String methodName) {
        String configuredSecret = grpcProperties.getInternalServiceSecret();
        if (!StringUtils.hasText(configuredSecret)) {
            return true;
        }
        String expectedCaller = grpcProperties.getExpectedCallerService();
        if (StringUtils.hasText(expectedCaller)) {
            String callerService = headers.get(CALLER_SERVICE_HEADER);
            if (!StringUtils.hasText(callerService) || !expectedCaller.trim().equals(callerService.trim())) {
                log.warn("Rejected Media gRPC call {} due to unexpected caller service header", methodName);
                return false;
            }
        }
        String providedSecret = headers.get(INTERNAL_SERVICE_TOKEN_HEADER);
        if (!StringUtils.hasText(providedSecret)) {
            log.warn("Rejected Media gRPC call {} due to missing internal service token", methodName);
            return false;
        }
        boolean match = MessageDigest.isEqual(
                configuredSecret.trim().getBytes(StandardCharsets.UTF_8),
                providedSecret.trim().getBytes(StandardCharsets.UTF_8)
        );
        if (!match) {
            log.warn("Rejected Media gRPC call {} due to mismatched internal service token", methodName);
        }
        return match;
    }

    private Set<String> extractNormalizedRoles(Jwt jwt) {
        String rolesClaim = StringUtils.hasText(jwtProperties.getRolesClaim())
                ? jwtProperties.getRolesClaim().trim()
                : "roles";
        Object claimValue = jwt.getClaims().get(rolesClaim);
        List<String> rawValues = new ArrayList<>();
        if (claimValue instanceof String str) {
            Arrays.stream(str.split("[,\\s]+"))
                    .map(String::trim)
                    .filter(StringUtils::hasText)
                    .forEach(rawValues::add);
        } else if (claimValue instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item != null && StringUtils.hasText(item.toString())) {
                    rawValues.add(item.toString().trim());
                }
            }
        }
        String rolePrefix = jwtProperties.getRolePrefix() != null ? jwtProperties.getRolePrefix().trim() : "ROLE_";
        Set<String> normalized = new LinkedHashSet<>();
        for (String raw : rawValues) {
            String upper = raw.toUpperCase(Locale.ROOT);
            String formatted = (!rolePrefix.isEmpty() && !upper.startsWith(rolePrefix.toUpperCase(Locale.ROOT)))
                    ? rolePrefix + upper
                    : upper;
            normalized.add(formatted);
            if ("CIRCLE-ADMIN".equals(upper) || "ROLE_CIRCLE-ADMIN".equals(formatted)) {
                normalized.add("ROLE_ADMIN");
            }
        }
        return normalized;
    }

    private static final class MdcServerCallListener<ReqT> extends ForwardingServerCallListener.SimpleForwardingServerCallListener<ReqT> {

        private final String correlationId;

        private MdcServerCallListener(ServerCall.Listener<ReqT> delegate, String correlationId) {
            super(delegate);
            this.correlationId = correlationId;
        }

        @Override
        public void onMessage(ReqT message) {
            MDC.put(CorrelationIdSupport.MDC_KEY, correlationId);
            try {
                super.onMessage(message);
            } finally {
                MDC.remove(CorrelationIdSupport.MDC_KEY);
            }
        }

        @Override
        public void onHalfClose() {
            MDC.put(CorrelationIdSupport.MDC_KEY, correlationId);
            try {
                super.onHalfClose();
            } finally {
                MDC.remove(CorrelationIdSupport.MDC_KEY);
            }
        }

        @Override
        public void onCancel() {
            MDC.put(CorrelationIdSupport.MDC_KEY, correlationId);
            try {
                super.onCancel();
            } finally {
                MDC.remove(CorrelationIdSupport.MDC_KEY);
            }
        }

        @Override
        public void onComplete() {
            MDC.put(CorrelationIdSupport.MDC_KEY, correlationId);
            try {
                super.onComplete();
            } finally {
                MDC.remove(CorrelationIdSupport.MDC_KEY);
            }
        }
    }
}
