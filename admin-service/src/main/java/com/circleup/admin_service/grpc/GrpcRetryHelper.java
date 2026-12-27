package com.circleup.admin_service.grpc;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Executes idempotent gRPC calls with bounded retries strictly limited to transient
 * transport or deadline failures ({@code UNAVAILABLE} and {@code DEADLINE_EXCEEDED}).
 */
public final class GrpcRetryHelper {

    private static final Logger log = LoggerFactory.getLogger(GrpcRetryHelper.class);

    private GrpcRetryHelper() {
    }

    public static boolean isTransientRetryable(Status.Code code) {
        return code == Status.Code.UNAVAILABLE || code == Status.Code.DEADLINE_EXCEEDED;
    }

    public static <T> GrpcCallResult<T> executeWithBoundedRetry(
            String operationName,
            int configuredMaxAttempts,
            long backoffMs,
            Supplier<T> invocation
    ) {
        int maxAttempts = Math.max(1, configuredMaxAttempts);
        long safeBackoffMs = Math.max(0L, backoffMs);

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                T response = invocation.get();
                return GrpcCallResult.success(response, attempt);
            } catch (StatusRuntimeException ex) {
                Status.Code code = ex.getStatus().getCode();
                String description = ex.getStatus().getDescription();
                boolean retryable = isTransientRetryable(code);

                if (!retryable || attempt >= maxAttempts) {
                    log.warn("gRPC call {} failed on attempt {}/{} with code={} retryable={}",
                            operationName, attempt, maxAttempts, code, retryable);
                    return GrpcCallResult.failure(code, description, retryable, attempt, ex);
                }

                log.warn("Transient gRPC failure on {} attempt {}/{} (code={}); retrying after {}ms",
                        operationName, attempt, maxAttempts, code, safeBackoffMs);
                if (safeBackoffMs > 0) {
                    try {
                        Thread.sleep(safeBackoffMs * attempt);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return GrpcCallResult.failure(
                                Status.Code.CANCELLED,
                                "Interrupted while waiting for gRPC retry backoff",
                                true,
                                attempt,
                                ex
                        );
                    }
                }
            }
        }
        throw new IllegalStateException("Unreachable gRPC retry termination state for " + operationName);
    }

    public record GrpcCallResult<T>(
            boolean succeeded,
            T response,
            int attemptCount,
            Status.Code errorCode,
            String errorMessage,
            boolean retryableFailure,
            StatusRuntimeException exception
    ) {
        public static <T> GrpcCallResult<T> success(T response, int attemptCount) {
            return new GrpcCallResult<>(true, response, attemptCount, Status.Code.OK, null, false, null);
        }

        public static <T> GrpcCallResult<T> failure(
                Status.Code errorCode,
                String errorMessage,
                boolean retryableFailure,
                int attemptCount,
                StatusRuntimeException exception
        ) {
            return new GrpcCallResult<>(
                    false,
                    null,
                    attemptCount,
                    errorCode != null ? errorCode : Status.Code.UNKNOWN,
                    errorMessage != null ? errorMessage : "gRPC call failed",
                    retryableFailure,
                    exception
            );
        }
    }
}
