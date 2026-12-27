package com.circleup.admin_service.grpc;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GrpcRetryHelperUnitTest {

    @Test
    void retriesTransientUnavailableAndRecovers() {
        AtomicInteger calls = new AtomicInteger();
        GrpcRetryHelper.GrpcCallResult<String> result = GrpcRetryHelper.executeWithBoundedRetry(
                "test-transient-recovery",
                3,
                1L,
                () -> {
                    int attempt = calls.incrementAndGet();
                    if (attempt < 3) {
                        throw new StatusRuntimeException(Status.UNAVAILABLE.withDescription("transient down"));
                    }
                    return "ok-attempt-3";
                }
        );

        assertThat(result.succeeded()).isTrue();
        assertThat(result.response()).isEqualTo("ok-attempt-3");
        assertThat(result.attemptCount()).isEqualTo(3);
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    void doesNotRetryTerminalErrors() {
        for (Status.Code terminalCode : new Status.Code[] {
                Status.Code.INVALID_ARGUMENT,
                Status.Code.NOT_FOUND,
                Status.Code.PERMISSION_DENIED,
                Status.Code.FAILED_PRECONDITION,
                Status.Code.ALREADY_EXISTS
        }) {
            AtomicInteger calls = new AtomicInteger();
            GrpcRetryHelper.GrpcCallResult<String> result = GrpcRetryHelper.executeWithBoundedRetry(
                    "test-terminal-" + terminalCode,
                    3,
                    1L,
                    () -> {
                        calls.incrementAndGet();
                        throw new StatusRuntimeException(Status.fromCode(terminalCode).withDescription("terminal"));
                    }
            );

            assertThat(result.succeeded()).isFalse();
            assertThat(result.retryableFailure()).isFalse();
            assertThat(result.errorCode()).isEqualTo(terminalCode);
            assertThat(result.attemptCount()).isEqualTo(1);
            assertThat(calls.get()).isEqualTo(1);
        }
    }
}
