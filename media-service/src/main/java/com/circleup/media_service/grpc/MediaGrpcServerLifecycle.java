package com.circleup.media_service.grpc;

import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Spring {@link SmartLifecycle} managing Media Service's internal Netty gRPC server.
 */
@Component
@ConditionalOnProperty(prefix = "media.grpc.server", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(MediaGrpcProperties.class)
public class MediaGrpcServerLifecycle implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(MediaGrpcServerLifecycle.class);

    private final MediaGrpcProperties properties;
    private final MediaModerationGrpcEndpoint endpoint;
    private final MediaGrpcAuthInterceptor authInterceptor;

    private volatile Server server;
    private volatile boolean running;

    public MediaGrpcServerLifecycle(
            MediaGrpcProperties properties,
            MediaModerationGrpcEndpoint endpoint,
            MediaGrpcAuthInterceptor authInterceptor
    ) {
        this.properties = properties;
        this.endpoint = endpoint;
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void start() {
        if (running) {
            return;
        }
        try {
            Server built = NettyServerBuilder.forPort(properties.getPort())
                    .addService(endpoint)
                    .addService(ProtoReflectionServiceV1.newInstance())
                    .intercept(authInterceptor)
                    .build()
                    .start();
            this.server = built;
            this.running = true;
            log.info("Media moderation gRPC server started on internal port {}", built.getPort());
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start Media moderation gRPC server on port " + properties.getPort(), ex);
        }
    }

    @Override
    public void stop() {
        Server current = this.server;
        if (current != null) {
            log.info("Shutting down Media moderation gRPC server on port {}", current.getPort());
            current.shutdown();
            try {
                if (!current.awaitTermination(5, TimeUnit.SECONDS)) {
                    current.shutdownNow();
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                current.shutdownNow();
            } finally {
                this.server = null;
                this.running = false;
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    public int getPort() {
        return server != null ? server.getPort() : properties.getPort();
    }
}
