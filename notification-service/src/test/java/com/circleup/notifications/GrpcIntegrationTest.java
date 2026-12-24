package com.circleup.notifications;

import com.circleup.notifications.rpc.*;
import io.grpc.*;
import io.grpc.stub.MetadataUtils;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
    classes={NotificationApplication.class,GrpcIntegrationTest.TestTokens.class},
    properties={"app.auth=jwt","app.grpc.enabled=true","app.grpc.port=0","app.grpc.bind=127.0.0.1",
        "app.fcm=false","app.kafka=false","server.address=127.0.0.1",
        "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:grpc;MODE=PostgreSQL;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=postgres","spring.datasource.password="})
class GrpcIntegrationTest {
    // Only this test context accepts synthetic credentials. The network transport is real.
    @TestConfiguration
    static class TestTokens {
        @Bean JwtDecoder testDecoder() {
            return token -> {
                if (!token.matches("(writer|reader|expired)-[a-z0-9-]+")) throw new BadJwtException("invalid");
                return Jwt.withTokenValue(token).header("alg","test").subject(token.split("-",2)[1])
                    .claim("scope",token.startsWith("writer-")?"notifications.write":"profile")
                    .expiresAt(Instant.now().plusSeconds(token.startsWith("expired-")?-120:300)).build();
            };
        }
    }

    @Autowired GrpcServer server;
    @Autowired Inbox inbox;
    @LocalServerPort int httpPort;
    ManagedChannel channel;
    String user=UUID.randomUUID().toString();
    NotificationServiceGrpc.NotificationServiceBlockingStub writer;

    @BeforeEach void connect() {
        channel=ManagedChannelBuilder.forAddress("127.0.0.1",server.port()).usePlaintext().build();
        writer=stub("writer-"+user);
    }
    @AfterEach void close() throws Exception { channel.shutdownNow().awaitTermination(5,TimeUnit.SECONDS); }

    NotificationServiceGrpc.NotificationServiceBlockingStub stub(String token) {
        var client=NotificationServiceGrpc.newBlockingStub(channel).withDeadlineAfter(20,TimeUnit.SECONDS);
        if(token==null) return client;
        Metadata metadata=new Metadata();
        metadata.put(Metadata.Key.of("authorization",Metadata.ASCII_STRING_MARSHALLER),"Bearer "+token);
        return client.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
    }
    NotificationRequest item(String event) {
        return NotificationRequest.newBuilder().setRecipient(user).setEventId(event)
            .setCategory("CALL").setTitle("Call").setBody("Hello").build();
    }
    void check(Status.Code expected,Runnable action) {
        var error=assertThrows(StatusRuntimeException.class,action::run);
        assertEquals(expected,error.getStatus().getCode());
    }
    @Test void rejectBadCredentialsAndReadOnlyWrite() {
        for(String token:new String[]{null,"invalid","expired-"+user})
            check(Status.Code.UNAUTHENTICATED,()->stub(token).getUnreadCount(UnreadRequest.getDefaultInstance()));
        var reader=stub("reader-"+user);
        check(Status.Code.PERMISSION_DENIED,()->reader.sendNotification(item("a")));
        check(Status.Code.PERMISSION_DENIED,()->reader.sendBulkNotification(
            BatchRequest.newBuilder().addNotifications(item("b")).build()));
    }
    @Test void sendReplayAndReadOwnCount() {
        var result=writer.sendNotification(item("a"));
        assertEquals("CREATED",result.getStatus());
        var replay=writer.sendNotification(item("a"));
        assertEquals("DUPLICATE",replay.getStatus());
        assertEquals(result.getId(),replay.getId());
        var empty=UnreadRequest.getDefaultInstance();
        assertEquals(1,stub("reader-"+user).getUnreadCount(empty).getCount());
        assertEquals(0,stub("reader-"+UUID.randomUUID()).getUnreadCount(empty).getCount());
    }
    @Test void preferencesAndMute() {
        inbox.set(user,Category.CALL,new Preference(false,true,null));
        var pref=writer.getNotificationPreferences(PreferenceRequest.newBuilder().setCategory("CALL").build());
        assertFalse(pref.getActive());
        var muted=writer.sendNotification(item("muted"));
        assertEquals("MUTED",muted.getStatus());
        assertFalse(muted.hasId());
        assertEquals(0,inbox.unreadCount(user));
    }
    @Test void batchValidationAndRollback() {
        var batch=BatchRequest.newBuilder().addNotifications(item("first"));
        check(Status.Code.INVALID_ARGUMENT,()->writer.sendBulkNotification(BatchRequest.getDefaultInstance()));
        check(Status.Code.INVALID_ARGUMENT,()->writer.sendBulkNotification(batch.clone().addNotifications(item("")).build()));
        assertEquals(0,inbox.unreadCount(user));
        var many=BatchRequest.newBuilder().addAllNotifications(java.util.Collections.nCopies(101,item("x")));
        check(Status.Code.INVALID_ARGUMENT,()->writer.sendBulkNotification(many.build()));
        check(Status.Code.INVALID_ARGUMENT,()->writer.sendNotification(item("x").toBuilder().setCategory("BAD").build()));
        var result=writer.sendBulkNotification(batch.addNotifications(item("second")).addNotifications(item("first")).build());
        assertEquals(java.util.List.of("CREATED","CREATED","DUPLICATE"),
            result.getResultsList().stream().map(DeliveryReceipt::getStatus).toList());
        assertEquals(2,inbox.unreadCount(user));
    }
    @Test void websocketReceivesGrpcNotification() throws Exception {
        var received=new CompletableFuture<String>();
        try (var client=HttpClient.newHttpClient()) {
            var ws=client.newWebSocketBuilder().header("Authorization","Bearer reader-"+user)
                .buildAsync(URI.create("ws://127.0.0.1:"+httpPort+"/ws/notifications"),new WebSocket.Listener(){
                    public CompletionStage<?> onText(WebSocket s,CharSequence text,boolean last) {
                        received.complete(text.toString());
                        return null;
                    }
                }).join();
            try {
                var result=writer.sendNotification(item("live"));
                assertTrue(received.get(5,TimeUnit.SECONDS).contains(result.getId()));
            } finally { ws.abort(); }
        }
    }
}
