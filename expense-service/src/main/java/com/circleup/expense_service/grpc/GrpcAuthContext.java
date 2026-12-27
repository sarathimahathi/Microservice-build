package com.circleup.expense_service.grpc;

import io.grpc.Context;
import java.util.Set;

/**
 * Per-RPC gRPC context keys holding cryptographically verified actor identity, roles, and correlation ID.
 */
public final class GrpcAuthContext {

    public static final Context.Key<String> ACTOR_USER_ID = Context.key("circleup-actor-user-id");
    public static final Context.Key<Set<String>> ACTOR_ROLES = Context.key("circleup-actor-roles");
    public static final Context.Key<String> CORRELATION_ID = Context.key("circleup-correlation-id");

    private GrpcAuthContext() {
    }

    public static String requireActorUserId() {
        String actorUserId = ACTOR_USER_ID.get();
        if (actorUserId == null || actorUserId.isBlank()) {
            throw new SecurityException("Authenticated gRPC actor identity is missing");
        }
        return actorUserId;
    }
}
