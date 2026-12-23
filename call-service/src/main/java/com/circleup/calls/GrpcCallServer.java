package com.circleup.calls;

import com.circleup.calls.grpc.*;
import io.grpc.*;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import java.net.InetSocketAddress;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.web.server.ResponseStatusException;

@Component
class GrpcCallServer {
    private static final Context.Key<String> AUTH = Context.key("call-auth");
    private final CallService calls;
    private final DemoDirectory directory;
    private final int port;
    private final String address;
    private Server server;
    GrpcCallServer(CallService calls, DemoDirectory directory,
                   @Value("${circleup.grpc.port:9091}") int port,
                   @Value("${circleup.grpc.address:127.0.0.1}") String address) {
        this.calls=calls; this.directory=directory; this.port=port; this.address=address;
    }
    @PostConstruct void start() throws java.io.IOException {
        if (port==0) return;
        server=NettyServerBuilder.forAddress(new InetSocketAddress(address,port))
            .addService(new CallStatusServiceGrpc.CallStatusServiceImplBase() {
                @Override public void getCallStatus(CallStatusRequest request, StreamObserver<CallStatusResponse> observer) {
                    try {
                        long user=directory.identify(AUTH.get());
                        UUID id=UUID.fromString(request.getCallId());
                        directory.requireCallMember(user,id);
                        Call c=calls.get(id);
                        observer.onNext(CallStatusResponse.newBuilder().setCallId(id.toString())
                            .setActive(c.isActive()).setAnswered(c.answeredAt()!=null)
                            .setParticipants(c.mutedByUser().size())
                            .setOutcome(c.outcome()==null?"":c.outcome()).build());
                        observer.onCompleted();
                    } catch (ResponseStatusException e) {
                        Status status=switch(e.getStatusCode().value()) {
                            case 401 -> Status.UNAUTHENTICATED;
                            case 403 -> Status.PERMISSION_DENIED;
                            case 404 -> Status.NOT_FOUND;
                            default -> Status.FAILED_PRECONDITION;
                        };
                        observer.onError(status.asRuntimeException());
                    } catch (IllegalArgumentException e) {
                        observer.onError(Status.INVALID_ARGUMENT.asRuntimeException());
                    } catch (Exception e) {
                        observer.onError(Status.INTERNAL.asRuntimeException());
                    }
                }
            }).intercept(new ServerInterceptor() {
                @Override public <Q,R> ServerCall.Listener<Q> interceptCall(ServerCall<Q,R> call, Metadata headers, ServerCallHandler<Q,R> next) {
                    String auth=headers.get(Metadata.Key.of("authorization",Metadata.ASCII_STRING_MARSHALLER));
                    return Contexts.interceptCall(Context.current().withValue(AUTH,auth==null?"":auth),call,headers,next);
                }
            }).build().start();
    }
    @PreDestroy void stop() { if(server!=null) server.shutdownNow(); }
}
