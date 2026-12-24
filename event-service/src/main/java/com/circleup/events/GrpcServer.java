package com.circleup.events;

import io.grpc.*;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import io.grpc.protobuf.services.HealthStatusManager;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.net.InetSocketAddress;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

@Component
class GrpcServer {
    static final Context.Key<String> USER=Context.key("actor");
    private static final Metadata.Key<String> HEADER=Metadata.Key.of("x-user-id",Metadata.ASCII_STRING_MARSHALLER);
    private final HealthStatusManager health=new HealthStatusManager();
    private final Server server;
    private final String name;

    GrpcServer(GrpcEvents service, @Value("${circle.grpc.bind}") String bind,
               @Value("${circle.grpc.port}") int port) {
        name=service.bindService().getServiceDescriptor().getName();
        ServerInterceptor actor=new ServerInterceptor(){
            public <Q,R> ServerCall.Listener<Q> interceptCall(ServerCall<Q,R> call, Metadata headers,
                                                              ServerCallHandler<Q,R> next) {
                String user=headers.get(HEADER);
                if(user==null || user.isBlank()) {
                    call.close(Status.UNAUTHENTICATED.withDescription("Supply x-user-id metadata"),new Metadata());
                    return new ServerCall.Listener<>() {};
                }
                return Contexts.interceptCall(Context.current().withValue(USER,user),call,headers,next);
            }
        };
        server=NettyServerBuilder.forAddress(new InetSocketAddress(bind,port))
            .addService(ServerInterceptors.intercept(service,actor))
            .addService(ProtoReflectionServiceV1.newInstance())
            .addService(health.getHealthService()).build();
    }

    @PostConstruct void start() throws IOException {
        server.start();
        health.setStatus(name,ServingStatus.SERVING);
        org.slf4j.LoggerFactory.getLogger(getClass()).info("Event gRPC listening on port {}",port());
    }
    int port(){return server.getPort();}
    @PreDestroy void stop() {
        health.enterTerminalState();
        server.shutdown();
        try {
            if(!server.awaitTermination(5,TimeUnit.SECONDS)) server.shutdownNow();
        } catch(InterruptedException ex) {
            server.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
