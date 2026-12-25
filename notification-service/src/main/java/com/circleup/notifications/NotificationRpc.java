package com.circleup.notifications;

import com.circleup.notifications.rpc.*;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnProperty(name="app.grpc.enabled",havingValue="true")
final class NotificationRpc extends NotificationServiceGrpc.NotificationServiceImplBase {
    private final Inbox inbox;
    private final TransactionTemplate transactions;

    NotificationRpc(Inbox inbox, TransactionTemplate transactions) {
        this.inbox = inbox;
        this.transactions = transactions;
    }

    private DeliveryReceipt submit(NotificationRequest r) {
        Receipt receipt = inbox.accept(new Message(r.getEventId(),r.getRecipient(),
            Category.valueOf(r.getCategory()),r.getTitle(),r.getBody()));
        var response = DeliveryReceipt.newBuilder().setStatus(receipt.status());
        if (receipt.id()!=null) response.setId(receipt.id().toString());
        return response.build();
    }

    @Override public void sendNotification(NotificationRequest r, StreamObserver<DeliveryReceipt> out) {
        respond(out, () -> submit(r));
    }

    @Override public void sendBulkNotification(BatchRequest batch, StreamObserver<BatchResponse> out) {
        respond(out, () -> {
            int size=batch.getNotificationsCount();
            if (size<1 || size>100) throw new IllegalArgumentException();
            // Any invalid item rolls back all inserts. WebSockets run after commit only.
            return transactions.execute(tx -> {
                var response=BatchResponse.newBuilder();
                for (var request : batch.getNotificationsList()) response.addResults(submit(request));
                return response.build();
            });
        });
    }

    @Override public void getNotificationPreferences(PreferenceRequest request,
                                                      StreamObserver<PreferenceResponse> out) {
        respond(out, () -> {
            Preference pref=inbox.preference(GrpcServer.SUBJECT.get(),Category.valueOf(request.getCategory()));
            var result=PreferenceResponse.newBuilder().setEnabled(pref.enabled())
                .setPushEnabled(pref.pushEnabled()).setActive(pref.active());
            if (pref.mutedUntil()!=null) result.setMutedUntil(pref.mutedUntil().toString());
            return result.build();
        });
    }

    @Override public void getUnreadCount(UnreadRequest request, StreamObserver<UnreadResponse> out) {
        respond(out, () -> UnreadResponse.newBuilder()
            .setCount(inbox.unreadCount(GrpcServer.SUBJECT.get())).build());
    }

    private static <T> void respond(StreamObserver<T> out, Supplier<T> action) {
        T result;
        try {
            result = action.get();
        } catch (IllegalArgumentException ex) {
            out.onError(Status.INVALID_ARGUMENT.withDescription(
                "Check required fields, lengths, uppercase category and batch size (1-100)").asRuntimeException());
            return;
        } catch (RuntimeException ex) {
            LoggerFactory.getLogger(NotificationRpc.class).error("Notification request failed: {}",ex.getClass().getName());
            out.onError(Status.INTERNAL.withDescription("Notification operation failed").asRuntimeException());
            return;
        }
        out.onNext(result);
        out.onCompleted();
    }
}
