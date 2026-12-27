package com.circleup.media_service.grpc;

import com.circleup.media.moderation.v1.ApplyMediaModerationActionRequest;
import com.circleup.media.moderation.v1.ApplyMediaModerationActionResponse;
import com.circleup.media.moderation.v1.GetMediaModerationViewRequest;
import com.circleup.media.moderation.v1.GetMediaModerationViewResponse;
import com.circleup.media.moderation.v1.MediaModerationApiGrpc;
import com.circleup.media_service.exception.ResourceNotFoundException;
import io.grpc.Context;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * gRPC service implementation exposing Media moderation inspection and takedown enforcement.
 */
@Service
public class MediaModerationGrpcEndpoint extends MediaModerationApiGrpc.MediaModerationApiImplBase {

    private static final Logger log = LoggerFactory.getLogger(MediaModerationGrpcEndpoint.class);

    private final MediaModerationGrpcDomainService domainService;

    public MediaModerationGrpcEndpoint(MediaModerationGrpcDomainService domainService) {
        this.domainService = domainService;
    }

    @Override
    public void getMediaModerationView(
            GetMediaModerationViewRequest request,
            StreamObserver<GetMediaModerationViewResponse> responseObserver
    ) {
        try {
            ensureNotCancelledOrExpired();
            GetMediaModerationViewResponse response = domainService.getModerationView(request);
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (RuntimeException ex) {
            responseObserver.onError(mapException(ex));
        }
    }

    @Override
    public void applyMediaModerationAction(
            ApplyMediaModerationActionRequest request,
            StreamObserver<ApplyMediaModerationActionResponse> responseObserver
    ) {
        try {
            ensureNotCancelledOrExpired();
            String actorUserId = MediaGrpcAuthContext.ACTOR_USER_ID.get();
            String correlationId = MediaGrpcAuthContext.CORRELATION_ID.get();
            ApplyMediaModerationActionResponse response = domainService.applyModerationAction(
                    request,
                    actorUserId,
                    correlationId
            );
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (RuntimeException ex) {
            responseObserver.onError(mapException(ex));
        }
    }

    private static void ensureNotCancelledOrExpired() {
        Context current = Context.current();
        if (current.isCancelled()) {
            Throwable cause = current.cancellationCause();
            if (cause instanceof java.util.concurrent.TimeoutException) {
                throw Status.DEADLINE_EXCEEDED.withDescription("gRPC deadline exceeded").asRuntimeException();
            }
            throw Status.CANCELLED.withDescription("gRPC request cancelled by caller").asRuntimeException();
        }
    }

    private static StatusRuntimeException mapException(RuntimeException ex) {
        if (ex instanceof StatusRuntimeException sre) {
            return sre;
        }
        if (ex instanceof IllegalArgumentException) {
            return Status.INVALID_ARGUMENT.withDescription(ex.getMessage()).asRuntimeException();
        }
        if (ex instanceof ResourceNotFoundException) {
            return Status.NOT_FOUND.withDescription(ex.getMessage()).asRuntimeException();
        }
        if (ex instanceof DataIntegrityViolationException) {
            return Status.ALREADY_EXISTS.withDescription("Duplicate or conflicting moderation operation").asRuntimeException();
        }
        if (ex instanceof IllegalStateException) {
            return Status.FAILED_PRECONDITION.withDescription(ex.getMessage()).asRuntimeException();
        }
        if (ex instanceof DataAccessException) {
            log.warn("Transient data access failure during Media gRPC handling ({})", ex.getClass().getSimpleName());
            return Status.UNAVAILABLE.withDescription("Media persistence temporarily unavailable").asRuntimeException();
        }
        log.error("Unexpected Media gRPC failure ({})", ex.getClass().getSimpleName(), ex);
        return Status.INTERNAL.withDescription("Internal media moderation error").asRuntimeException();
    }
}
