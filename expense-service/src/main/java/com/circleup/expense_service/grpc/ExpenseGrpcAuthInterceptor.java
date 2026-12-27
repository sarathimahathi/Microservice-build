package com.circleup.expense_service.grpc;

import com.circleup.expense_service.filter.CorrelationIdFilter;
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
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * Fail-closed gRPC server interceptor authenticating callers with the service's RS256 {@link JwtDecoder},
 * requiring {@code ROLE_ADMIN} or {@code ROLE_MODERATOR}, optionally checking internal service-to-service
 * secret headers when configured, and propagating validated correlation IDs into SLF4J {@link MDC}.
 */
@Component
public class ExpenseGrpcAuthInterceptor implements ServerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(ExpenseGrpcAuthInterceptor.class);

    public static final Metadata.Key<String> AUTHORIZATION_KEY =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    public static final Metadata.Key<String> CORRELATION_ID_KEY =
            Metadata.Key.of("x-correlation-id", Metadata.ASCII_STRING_MARSHALLER);
    public static final Metadata.Key<String> CALLER_SERVICE_KEY =
            Metadata.Key.of("x-caller-service", Metadata.ASCII_STRING_MARSHALLER);
    public static final Metadata.Key<String> INTERNAL_SECRET_KEY =
            Metadata.Key.of("x-internal-service-token", Metadata.ASCII_STRING_MARSHALLER);

    private final JwtDecoder jwtDecoder;
    private final ExpenseGrpcProperties properties;

    public ExpenseGrpcAuthInterceptor(JwtDecoder jwtDecoder, ExpenseGrpcProperties properties) {
        this.jwtDecoder = jwtDecoder;
        this.properties = properties;
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call,
            Metadata headers,
            ServerCallHandler<ReqT, RespT> next
    ) {
        String correlationId = resolveCorrelationId(headers);

        if (!isInternalServiceAuthorized(headers)) {
            log.warn("[corr={}] Rejected Expense gRPC call {}: invalid internal service credentials",
                    correlationId, call.getMethodDescriptor().getFullMethodName());
            call.close(Status.UNAUTHENTICATED.withDescription("Internal service authentication failed"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }

        String rawAuth = headers.get(AUTHORIZATION_KEY);
        if (rawAuth == null || !rawAuth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            call.close(Status.UNAUTHENTICATED.withDescription("Missing Bearer JWT credential"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }

        String token = rawAuth.substring(7).trim();
        if (token.isEmpty()) {
            call.close(Status.UNAUTHENTICATED.withDescription("Bearer JWT credential is empty"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }

        final Jwt jwt;
        try {
            jwt = jwtDecoder.decode(token);
        } catch (JwtException ex) {
            log.warn("[corr={}] Rejected Expense gRPC JWT on {}: {}",
                    correlationId, call.getMethodDescriptor().getFullMethodName(), ex.getClass().getSimpleName());
            call.close(Status.UNAUTHENTICATED.withDescription("Bearer JWT failed validation"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }

        String subject = jwt.getSubject();
        if (subject == null || subject.isBlank()) {
            call.close(Status.UNAUTHENTICATED.withDescription("Bearer JWT missing subject claim"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }

        Set<String> authorities = extractRoles(jwt);
        if (!authorities.contains("ROLE_ADMIN") && !authorities.contains("ROLE_MODERATOR")) {
            log.warn("[corr={}] Denied Expense gRPC call {} for subject={}: missing ADMIN/MODERATOR role",
                    correlationId, call.getMethodDescriptor().getFullMethodName(), subject.trim());
            call.close(Status.PERMISSION_DENIED.withDescription("Requires ADMIN or MODERATOR role"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }

        Context context = Context.current()
                .withValue(GrpcAuthContext.ACTOR_USER_ID, subject.trim())
                .withValue(GrpcAuthContext.ACTOR_ROLES, authorities)
                .withValue(GrpcAuthContext.CORRELATION_ID, correlationId);

        ServerCall.Listener<ReqT> delegate = Contexts.interceptCall(context, call, headers, next);
        return new MdcScopingServerCallListener<>(delegate, correlationId);
    }

    private boolean isInternalServiceAuthorized(Metadata headers) {
        String configuredSecret = properties.getInternalServiceSecret();
        if (configuredSecret == null || configuredSecret.isBlank()) {
            return true;
        }
        String suppliedSecret = headers.get(INTERNAL_SECRET_KEY);
        if (suppliedSecret == null || suppliedSecret.isBlank()) {
            return false;
        }
        String expectedCaller = properties.getExpectedCallerService();
        if (expectedCaller != null && !expectedCaller.isBlank()) {
            String suppliedCaller = headers.get(CALLER_SERVICE_KEY);
            if (suppliedCaller == null || !expectedCaller.trim().equals(suppliedCaller.trim())) {
                return false;
            }
        }
        return MessageDigest.isEqual(
                configuredSecret.trim().getBytes(StandardCharsets.UTF_8),
                suppliedSecret.trim().getBytes(StandardCharsets.UTF_8)
        );
    }

    private Set<String> extractRoles(Jwt jwt) {
        String rolesClaim = properties.getRolesClaim();
        if (rolesClaim == null || rolesClaim.isBlank()) {
            return Set.of();
        }
        Object rawClaim = jwt.getClaim(rolesClaim.trim());
        if (rawClaim == null) {
            return Set.of();
        }
        Set<String> rawRoles = new LinkedHashSet<>();
        if (rawClaim instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item instanceof String role && !role.isBlank()) {
                    rawRoles.add(role.trim());
                }
            }
        } else if (rawClaim instanceof String delimited) {
            Arrays.stream(delimited.split("[,\\s]+"))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .forEach(rawRoles::add);
        }

        String prefix = properties.getRolePrefix() == null ? "" : properties.getRolePrefix().trim().toUpperCase(Locale.ROOT);
        Set<String> normalizedRoles = new LinkedHashSet<>();
        for (String role : rawRoles) {
            String upper = role.toUpperCase(Locale.ROOT);
            String normalized = (prefix.isEmpty() || upper.startsWith(prefix)) ? upper : prefix + upper;
            normalizedRoles.add(normalized);
            if ("CIRCLE-ADMIN".equals(upper) || "ROLE_CIRCLE-ADMIN".equals(normalized)) {
                normalizedRoles.add("ROLE_ADMIN");
            }
        }
        return Set.copyOf(normalizedRoles);
    }

    private static String resolveCorrelationId(Metadata headers) {
        String candidate = headers.get(CORRELATION_ID_KEY);
        if (CorrelationIdFilter.isValid(candidate)) {
            return candidate.trim();
        }
        return UUID.randomUUID().toString();
    }

    private static final class MdcScopingServerCallListener<ReqT>
            extends ForwardingServerCallListener.SimpleForwardingServerCallListener<ReqT> {

        private final String correlationId;

        private MdcScopingServerCallListener(ServerCall.Listener<ReqT> delegate, String correlationId) {
            super(delegate);
            this.correlationId = correlationId;
        }

        @Override
        public void onMessage(ReqT message) {
            runWithMdc(() -> super.onMessage(message));
        }

        @Override
        public void onHalfClose() {
            runWithMdc(super::onHalfClose);
        }

        @Override
        public void onCancel() {
            runWithMdc(super::onCancel);
        }

        @Override
        public void onComplete() {
            runWithMdc(super::onComplete);
        }

        @Override
        public void onReady() {
            runWithMdc(super::onReady);
        }

        private void runWithMdc(Runnable action) {
            String previous = MDC.get(CorrelationIdFilter.MDC_KEY);
            MDC.put(CorrelationIdFilter.MDC_KEY, correlationId);
            try {
                action.run();
            } finally {
                if (previous != null) {
                    MDC.put(CorrelationIdFilter.MDC_KEY, previous);
                } else {
                    MDC.remove(CorrelationIdFilter.MDC_KEY);
                }
            }
        }
    }
}
