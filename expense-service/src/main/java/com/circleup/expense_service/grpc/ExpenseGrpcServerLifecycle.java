package com.circleup.expense_service.grpc;

import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Manages the lifecycle of the internal Expense gRPC Netty server on {@code circleup.grpc.server.port}.
 */
@Component
@ConditionalOnProperty(name = "circleup.grpc.server.enabled", havingValue = "true")
public class ExpenseGrpcServerLifecycle implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ExpenseGrpcServerLifecycle.class);

    private final ExpenseGrpcProperties properties;
    private final ExpenseModerationGrpcEndpoint endpoint;
    private final ExpenseGrpcAuthInterceptor authInterceptor;

    private volatile Server server;
    private volatile boolean running;

    public ExpenseGrpcServerLifecycle(
            ExpenseGrpcProperties properties,
            ExpenseModerationGrpcEndpoint endpoint,
            ExpenseGrpcAuthInterceptor authInterceptor
    ) {
        this.properties = properties;
        this.endpoint = endpoint;
        this.authInterceptor = authInterceptor;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        try {
            server = NettyServerBuilder.forPort(properties.getPort())
                    .addService(endpoint)
                    .addService(ProtoReflectionServiceV1.newInstance())
                    .intercept(authInterceptor)
                    .build()
                    .start();
            running = true;
            log.info("Started Expense gRPC server on port {}", server.getPort());
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start Expense gRPC server on port " + properties.getPort(), ex);
        }
    }

    @Override
    public synchronized void stop() {
        if (!running || server == null) {
            return;
        }
        server.shutdown();
        try {
            if (!server.awaitTermination(5, TimeUnit.SECONDS)) {
                server.shutdownNow();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            server.shutdownNow();
        } finally {
            running = false;
            log.info("Stopped Expense gRPC server");
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    public int getListeningPort() {
        return server != null ? server.getPort() : properties.getPort();
    }
}
