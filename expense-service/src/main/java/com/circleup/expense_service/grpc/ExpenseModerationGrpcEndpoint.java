package com.circleup.expense_service.grpc;

import com.circleup.expense.moderation.v1.ApplyExpenseModerationActionRequest;
import com.circleup.expense.moderation.v1.ApplyExpenseModerationActionResponse;
import com.circleup.expense.moderation.v1.ExpenseModerationApiGrpc;
import com.circleup.expense.moderation.v1.GetExpenseModerationViewRequest;
import com.circleup.expense.moderation.v1.GetExpenseModerationViewResponse;
import com.circleup.expense_service.exception.IdempotencyConflictException;
import com.circleup.expense_service.grpc.ExpenseModerationDomainService.UnsupportedModerationActionException;
import io.grpc.Context;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import java.util.NoSuchElementException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * gRPC server endpoint implementing {@code ExpenseModerationApi} over authenticated internal transport.
 */
@Service
public class ExpenseModerationGrpcEndpoint extends ExpenseModerationApiGrpc.ExpenseModerationApiImplBase {

    private static final Logger log = LoggerFactory.getLogger(ExpenseModerationGrpcEndpoint.class);

    private final ExpenseModerationDomainService domainService;

    public ExpenseModerationGrpcEndpoint(ExpenseModerationDomainService domainService) {
        this.domainService = domainService;
    }

    @Override
    public void getExpenseModerationView(
            GetExpenseModerationViewRequest request,
            StreamObserver<GetExpenseModerationViewResponse> responseObserver
    ) {
        try {
            checkNotCancelled();
            GrpcAuthContext.requireActorUserId();
            GetExpenseModerationViewResponse response = domainService.getModerationView(request.getExpenseId());
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (RuntimeException ex) {
            responseObserver.onError(toGrpcStatus(ex));
        }
    }

    @Override
    public void applyExpenseModerationAction(
            ApplyExpenseModerationActionRequest request,
            StreamObserver<ApplyExpenseModerationActionResponse> responseObserver
    ) {
        try {
            checkNotCancelled();
            String actorUserId = GrpcAuthContext.requireActorUserId();
            ApplyExpenseModerationActionResponse response =
                    domainService.applyModerationAction(request, actorUserId);
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (RuntimeException ex) {
            responseObserver.onError(toGrpcStatus(ex));
        }
    }

    private static void checkNotCancelled() {
        if (Context.current().isCancelled()) {
            throw new StatusRuntimeException(Status.DEADLINE_EXCEEDED.withDescription("gRPC deadline exceeded or cancelled"));
        }
    }

    private StatusRuntimeException toGrpcStatus(RuntimeException ex) {
        if (ex instanceof StatusRuntimeException sre) {
            return sre;
        }
        if (ex instanceof SecurityException) {
            return Status.PERMISSION_DENIED.withDescription(ex.getMessage()).asRuntimeException();
        }
        if (ex instanceof IllegalArgumentException) {
            return Status.INVALID_ARGUMENT.withDescription(ex.getMessage()).asRuntimeException();
        }
        if (ex instanceof NoSuchElementException) {
            return Status.NOT_FOUND.withDescription(ex.getMessage()).asRuntimeException();
        }
        if (ex instanceof IdempotencyConflictException) {
            return Status.ALREADY_EXISTS.withDescription(ex.getMessage()).asRuntimeException();
        }
        if (ex instanceof UnsupportedModerationActionException || ex instanceof IllegalStateException) {
            return Status.FAILED_PRECONDITION.withDescription(ex.getMessage()).asRuntimeException();
        }
        if (ex instanceof DataIntegrityViolationException) {
            return Status.ABORTED.withDescription("Concurrent moderation conflict; retry with same operation_id").asRuntimeException();
        }
        log.error("Unexpected Expense gRPC error ({})", ex.getClass().getSimpleName(), ex);
        return Status.INTERNAL.withDescription("Internal Expense moderation error").asRuntimeException();
    }
}
