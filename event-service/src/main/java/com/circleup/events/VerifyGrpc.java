package com.circleup.events;

import com.circleup.events.rpc.EventApi.*;
import com.circleup.events.rpc.EventsGrpc;
import io.grpc.*;
import io.grpc.health.v1.*;
import io.grpc.stub.MetadataUtils;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

/** Run via Test-gRPC.cmd. Creates and cancels a sample event. */
public final class VerifyGrpc {
    private VerifyGrpc() {}
    public static void main(String[] args) throws Exception {
        int port=Integer.parseInt(System.getenv().getOrDefault("GRPC_PORT","9094"));
        var channel=ManagedChannelBuilder.forAddress("127.0.0.1",port).usePlaintext().build();
        try {
            var status=HealthGrpc.newBlockingStub(channel).withDeadlineAfter(15,TimeUnit.SECONDS)
                .check(HealthCheckRequest.newBuilder().setService(EventsGrpc.SERVICE_NAME).build());
            if(status.getStatus()!=HealthCheckResponse.ServingStatus.SERVING)
                throw new IllegalStateException("gRPC is not serving");
            var headers=new Metadata();
            headers.put(Metadata.Key.of("x-user-id",Metadata.ASCII_STRING_MARSHALLER),"sasmitha");
            var api=EventsGrpc.newBlockingStub(channel).withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
                .withDeadlineAfter(30,TimeUnit.SECONDS);
            Instant start=Instant.now().plusSeconds(3600);
            var event=api.createEvent(CreateRequest.newBuilder().setGroupId("temple-trip")
                .setDetails(Details.newBuilder().setTitle("gRPC check").setCapacity(3)
                    .setStartsAt(start.toString()).setEndsAt(start.plusSeconds(3600).toString())).build());
            var ref=event.getRef();
            System.out.println("Created "+ref.getEventId());
            if(!api.getEvent(ref).equals(event)) throw new IllegalStateException("Read-back mismatch");
            var cancelled=api.cancelEvent(CancelRequest.newBuilder().setRef(ref).setReason("Local verification").build());
            if(!cancelled.getStatus().equals("CANCELLED")) throw new IllegalStateException("Cancellation failed");
            System.out.println("PASS - gRPC health, create, read and cancel on port "+port);
        } finally {
            channel.shutdownNow().awaitTermination(5,TimeUnit.SECONDS);
        }
    }
}
