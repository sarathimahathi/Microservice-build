package com.circleup.media_service.grpc;

import io.grpc.Context;
import java.util.Set;

/**
 * Per-RPC gRPC context keys propagated by {@link MediaGrpcAuthInterceptor}.
 */
public final class MediaGrpcAuthContext {

    public static final Context.Key<String> ACTOR_USER_ID = Context.key("circleup-media-actor-user-id");
    public static final Context.Key<Set<String>> ACTOR_ROLES = Context.key("circleup-media-actor-roles");
    public static final Context.Key<String> CORRELATION_ID = Context.key("circleup-media-correlation-id");

    private MediaGrpcAuthContext() {
    }
}
