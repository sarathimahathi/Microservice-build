package com.circleup.notifications;

import io.grpc.*;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="app.grpc.enabled", havingValue="true")
final class GrpcServer implements SmartLifecycle, ServerInterceptor {
    static final Context.Key<String> SUBJECT = Context.key("circleup.subject");
    private static final Metadata.Key<String> AUTH =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private final JwtDecoder decoder;
    private final JwtGrantedAuthoritiesConverter scopes = new JwtGrantedAuthoritiesConverter();
    private final Server server;

    GrpcServer(JwtDecoder decoder, NotificationRpc rpc, @Value("${app.auth}") String auth,
               @Value("${app.grpc.bind}") String address, @Value("${app.grpc.port}") int port) {
        if (!"jwt".equals(auth)) throw new IllegalStateException("gRPC requires AUTH_MODE=jwt");
        this.decoder = decoder;
        this.server = NettyServerBuilder.forAddress(new InetSocketAddress(address, port))
            .maxInboundMessageSize(1024 * 1024)
            .maxInboundMetadataSize(16384)
            .addService(ServerInterceptors.intercept(rpc, this)).build();
    }

    @Override
    public <Q,R> ServerCall.Listener<Q> interceptCall(ServerCall<Q,R> call, Metadata metadata,
                                                      ServerCallHandler<Q,R> next) {
        String header = metadata.get(AUTH);
        Status invalid = Status.UNAUTHENTICATED.withDescription("Valid Keycloak access token required");
        if (header == null || !header.regionMatches(true,0,"Bearer ",0,7) || header.length() <= 7)
            return reject(call, invalid);
        Jwt jwt;
        try {
            // Same signature, issuer and audience checks as the REST resource server.
            jwt = decoder.decode(header.substring(7));
        } catch (JwtException | IllegalArgumentException ex) {
            return reject(call, invalid);
        }
        String subject = jwt.getSubject();
        if (subject == null || subject.isBlank() || jwt.getExpiresAt() == null ||
                !jwt.getExpiresAt().isAfter(Instant.now())) return reject(call, invalid);

        String method = call.getMethodDescriptor().getBareMethodName();
        boolean read = "GetUnreadCount".equals(method) || "GetNotificationPreferences".equals(method);
        if (!read && scopes.convert(jwt).stream().noneMatch(
                a -> "SCOPE_notifications.write".equals(a.getAuthority())))
            return reject(call, Status.PERMISSION_DENIED.withDescription("notifications.write required"));
        return Contexts.interceptCall(Context.current().withValue(SUBJECT, subject),call,metadata,next);
    }

    private static <Q,R> ServerCall.Listener<Q> reject(ServerCall<Q,R> call, Status status) {
        call.close(status, new Metadata());
        return new ServerCall.Listener<>() {};
    }

    int port() { return server.getPort(); }
    @Override public boolean isRunning() { return started && !server.isShutdown(); }
    private volatile boolean started;
    @Override public void start() {
        try {
            server.start();
            started = true;
            LoggerFactory.getLogger(GrpcServer.class).info("JWT gRPC listening on port {}",port());
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Cannot start notification gRPC listener",ex);
        }
    }
    @Override public void stop() {
        server.shutdown();
        try {
            if (!server.awaitTermination(5, TimeUnit.SECONDS)) server.shutdownNow();
        } catch (InterruptedException ex) {
            server.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
