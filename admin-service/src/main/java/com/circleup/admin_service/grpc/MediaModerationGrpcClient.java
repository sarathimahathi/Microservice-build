package com.circleup.admin_service.grpc;

import com.circleup.media.moderation.v1.ApplyMediaModerationActionRequest;
import com.circleup.media.moderation.v1.ApplyMediaModerationActionResponse;
import com.circleup.media.moderation.v1.GetMediaModerationViewRequest;
import com.circleup.media.moderation.v1.GetMediaModerationViewResponse;
import com.circleup.media.moderation.v1.MediaModerationActionType;
import com.circleup.media.moderation.v1.MediaModerationApiGrpc;
import io.grpc.Channel;
import io.grpc.ManagedChannel;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import jakarta.annotation.PreDestroy;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * gRPC client communicating with Media Service's internal {@code MediaModerationApi}.
 */
@Component
public class MediaModerationGrpcClient {

    private final AdminGrpcClientProperties properties;
    private final GrpcClientAuthMetadataInterceptor authMetadataInterceptor;
    private final ManagedChannel managedChannel;
    private final Channel overrideChannel;

    @Autowired
    public MediaModerationGrpcClient(
            AdminGrpcClientProperties properties,
            GrpcClientAuthMetadataInterceptor authMetadataInterceptor
    ) {
        this.properties = properties;
        this.authMetadataInterceptor = authMetadataInterceptor;
        AdminGrpcClientProperties.TargetProperties target = properties.getMedia();
        this.managedChannel = NettyChannelBuilder.forAddress(target.getHost(), target.getPort())
                .usePlaintext()
                .build();
        this.overrideChannel = null;
    }

    /**
     * Package-private constructor supporting in-process test channels.
     */
    MediaModerationGrpcClient(
            AdminGrpcClientProperties properties,
            GrpcClientAuthMetadataInterceptor authMetadataInterceptor,
            Channel overrideChannel
    ) {
        this.properties = properties;
        this.authMetadataInterceptor = authMetadataInterceptor;
        this.managedChannel = null;
        this.overrideChannel = overrideChannel;
    }

    public GetMediaModerationViewResponse getMediaModerationView(UUID mediaId) {
        AdminGrpcClientProperties.TargetProperties target = properties.getMedia();
        long deadlineMs = Math.max(250L, target.getDeadlineMs());
        GetMediaModerationViewRequest request = GetMediaModerationViewRequest.newBuilder()
                .setMediaId(mediaId.toString())
                .build();

        return stub()
                .withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS)
                .getMediaModerationView(request);
    }

    public GrpcRetryHelper.GrpcCallResult<ApplyMediaModerationActionResponse> removeMedia(
            UUID operationId,
            UUID reportId,
            UUID mediaId,
            String reason
    ) {
        AdminGrpcClientProperties.TargetProperties target = properties.getMedia();
        long deadlineMs = Math.max(250L, target.getDeadlineMs());
        ApplyMediaModerationActionRequest request = ApplyMediaModerationActionRequest.newBuilder()
                .setOperationId(operationId.toString())
                .setReportId(reportId.toString())
                .setMediaId(mediaId.toString())
                .setActionType(MediaModerationActionType.REMOVE_MEDIA)
                .setReason(reason)
                .build();

        return GrpcRetryHelper.executeWithBoundedRetry(
                "MediaModerationApi.ApplyMediaModerationAction",
                target.getMaxAttempts(),
                target.getRetryBackoffMs(),
                () -> stub()
                        .withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS)
                        .applyMediaModerationAction(request)
        );
    }

    private MediaModerationApiGrpc.MediaModerationApiBlockingStub stub() {
        Channel activeChannel = overrideChannel != null ? overrideChannel : managedChannel;
        return MediaModerationApiGrpc.newBlockingStub(activeChannel)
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
