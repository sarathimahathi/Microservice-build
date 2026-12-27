package com.circleup.admin_service.grpc;

import com.circleup.admin_service.config.CorrelationIdSupport;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Propagates the authenticated moderator/admin RS256 Bearer token, correlation ID, caller service
 * identity, and optional internal shared-secret metadata on outgoing Admin -> Expense/Media gRPC calls.
 */
@Component
@EnableConfigurationProperties(AdminGrpcClientProperties.class)
public class GrpcClientAuthMetadataInterceptor implements ClientInterceptor {

    public static final Metadata.Key<String> AUTHORIZATION_HEADER =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    public static final Metadata.Key<String> CORRELATION_ID_HEADER =
            Metadata.Key.of("x-correlation-id", Metadata.ASCII_STRING_MARSHALLER);
    public static final Metadata.Key<String> CALLER_SERVICE_HEADER =
            Metadata.Key.of("x-caller-service", Metadata.ASCII_STRING_MARSHALLER);
    public static final Metadata.Key<String> INTERNAL_SERVICE_TOKEN_HEADER =
            Metadata.Key.of("x-internal-service-token", Metadata.ASCII_STRING_MARSHALLER);

    private final AdminGrpcClientProperties properties;

    public GrpcClientAuthMetadataInterceptor(AdminGrpcClientProperties properties) {
        this.properties = properties;
    }

    @Override
    public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
            MethodDescriptor<ReqT, RespT> method,
            CallOptions callOptions,
            Channel next
    ) {
        return new ForwardingClientCall.SimpleForwardingClientCall<>(next.newCall(method, callOptions)) {
            @Override
            public void start(Listener<RespT> responseListener, Metadata headers) {
                String tokenValue = resolveCurrentBearerToken();
                if (StringUtils.hasText(tokenValue)) {
                    headers.put(AUTHORIZATION_HEADER, "Bearer " + tokenValue.trim());
                }

                String correlationId = MDC.get(CorrelationIdSupport.MDC_KEY);
                String safeCorrelationId = StringUtils.hasText(correlationId)
                        ? CorrelationIdSupport.resolveOrGenerate(correlationId)
                        : UUID.randomUUID().toString();
                headers.put(CORRELATION_ID_HEADER, safeCorrelationId);

                if (StringUtils.hasText(properties.getCallerServiceName())) {
                    headers.put(CALLER_SERVICE_HEADER, properties.getCallerServiceName().trim());
                }
                if (StringUtils.hasText(properties.getInternalServiceSecret())) {
                    headers.put(INTERNAL_SERVICE_TOKEN_HEADER, properties.getInternalServiceSecret().trim());
                }

                super.start(responseListener, headers);
            }
        };
    }

    private static String resolveCurrentBearerToken() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuth && jwtAuth.getToken() != null) {
            return jwtAuth.getToken().getTokenValue();
        }
        return null;
    }
}
