package com.circleup.admin_service.grpc;

import com.circleup.expense.moderation.v1.ApplyExpenseModerationActionRequest;
import com.circleup.expense.moderation.v1.ApplyExpenseModerationActionResponse;
import com.circleup.expense.moderation.v1.ExpenseModerationActionType;
import com.circleup.expense.moderation.v1.ExpenseModerationApiGrpc;
import com.circleup.expense.moderation.v1.GetExpenseModerationViewRequest;
import com.circleup.expense.moderation.v1.GetExpenseModerationViewResponse;
import io.grpc.Channel;
import io.grpc.ManagedChannel;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import jakarta.annotation.PreDestroy;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * gRPC client communicating with Expense Service's internal {@code ExpenseModerationApi}.
 */
@Component
public class ExpenseModerationGrpcClient {

    private final AdminGrpcClientProperties properties;
    private final GrpcClientAuthMetadataInterceptor authMetadataInterceptor;
    private final ManagedChannel managedChannel;
    private final Channel overrideChannel;

    @Autowired
    public ExpenseModerationGrpcClient(
            AdminGrpcClientProperties properties,
            GrpcClientAuthMetadataInterceptor authMetadataInterceptor
    ) {
        this.properties = properties;
        this.authMetadataInterceptor = authMetadataInterceptor;
        AdminGrpcClientProperties.TargetProperties target = properties.getExpense();
        this.managedChannel = NettyChannelBuilder.forAddress(target.getHost(), target.getPort())
                .usePlaintext()
                .build();
        this.overrideChannel = null;
    }

    /**
     * Package-private constructor supporting in-process test channels.
     */
    ExpenseModerationGrpcClient(
            AdminGrpcClientProperties properties,
            GrpcClientAuthMetadataInterceptor authMetadataInterceptor,
            Channel overrideChannel
    ) {
        this.properties = properties;
        this.authMetadataInterceptor = authMetadataInterceptor;
        this.managedChannel = null;
        this.overrideChannel = overrideChannel;
    }

    public GetExpenseModerationViewResponse getExpenseModerationView(UUID expenseId) {
        AdminGrpcClientProperties.TargetProperties target = properties.getExpense();
        long deadlineMs = Math.max(250L, target.getDeadlineMs());
        GetExpenseModerationViewRequest request = GetExpenseModerationViewRequest.newBuilder()
                .setExpenseId(expenseId.toString())
                .build();

        return stub()
                .withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS)
                .getExpenseModerationView(request);
    }

    public GrpcRetryHelper.GrpcCallResult<ApplyExpenseModerationActionResponse> cancelExpense(
            UUID operationId,
            UUID reportId,
            UUID expenseId,
            String reason
    ) {
        AdminGrpcClientProperties.TargetProperties target = properties.getExpense();
        long deadlineMs = Math.max(250L, target.getDeadlineMs());
        ApplyExpenseModerationActionRequest request = ApplyExpenseModerationActionRequest.newBuilder()
                .setOperationId(operationId.toString())
                .setReportId(reportId.toString())
                .setExpenseId(expenseId.toString())
                .setActionType(ExpenseModerationActionType.CANCEL_EXPENSE)
                .setReason(reason)
                .build();

        return GrpcRetryHelper.executeWithBoundedRetry(
                "ExpenseModerationApi.ApplyExpenseModerationAction",
                target.getMaxAttempts(),
                target.getRetryBackoffMs(),
                () -> stub()
                        .withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS)
                        .applyExpenseModerationAction(request)
        );
    }

    private ExpenseModerationApiGrpc.ExpenseModerationApiBlockingStub stub() {
        Channel activeChannel = overrideChannel != null ? overrideChannel : managedChannel;
        return ExpenseModerationApiGrpc.newBlockingStub(activeChannel)
                .withInterceptors(authMetadataInterceptor);
    }

    @PreDestroy
    public void shutdown() {
        if (managedChannel != null) {
            managedChannel.shutdown();
            try {
                if (!managedChannel.awaitTermination(3, TimeUnit.SECONDS)) {
                    managedChannel.shutdownNow();
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                managedChannel.shutdownNow();
            }
        }
    }
}
