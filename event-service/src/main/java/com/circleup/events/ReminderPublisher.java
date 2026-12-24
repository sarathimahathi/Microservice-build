package com.circleup.events;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Each publish holds the event lock until the acknowledgement is recorded.
 * A crash between Kafka acknowledgement and commit can replay the same messageId.
 */
@Component
@ConditionalOnProperty(name="circle.kafka.enabled",havingValue="true")
class ReminderPublisher {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Delivery delivery;
    private static final Logger log=LoggerFactory.getLogger(ReminderPublisher.class);

    ReminderPublisher(JdbcTemplate db,TransactionTemplate tx,Delivery delivery) {
        this.db=db;
        this.tx=tx;
        this.delivery=delivery;
    }

    @Scheduled(fixedDelayString="${circle.publish-ms:2000}")
    public void dispatch() {
        for (int i=0;i<25 && !Thread.currentThread().isInterrupted();i++) {
            if (!Boolean.TRUE.equals(tx.execute(status -> publishOne(null)))) break;
        }
    }

    // A specific ID is useful for deterministic integration tests.
    boolean publishOne(UUID only) {
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Transaction required");
        var rows=db.queryForList("""
            SELECT b.id,b.event_id,b.payload::text AS body,b.attempts
            FROM event_outbox b JOIN events e ON e.id=b.event_id
            WHERE b.kind='ReminderDue' AND b.published_at IS NULL AND b.suppressed_at IS NULL
            AND b.next_attempt_at<=clock_timestamp() AND (?::uuid IS NULL OR b.id=?)
            ORDER BY b.next_attempt_at,b.created_at LIMIT 1 FOR UPDATE OF e,b SKIP LOCKED
            """,only,only);
        if(rows.isEmpty()) return false;
        var row=rows.getFirst();
        UUID id=(UUID)row.get("id");
        boolean active=Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT FROM event_outbox b JOIN events e ON e.id=b.event_id
              JOIN event_reminders r ON r.event_id=e.id AND r.due_at=b.due_at
              WHERE b.id=? AND NOT e.cancelled AND e.starts_at>clock_timestamp()
              AND e.starts_at=(b.payload->>'startsAt')::timestamptz AND r.queued_at IS NOT NULL)
            """,Boolean.class,id));
        if(!active) {
            db.update("UPDATE event_outbox SET suppressed_at=clock_timestamp(),suppression_reason='Expired or obsolete' WHERE id=?",id);
            return true;
        }
        Delivery.Ack ack;
        try {
            ack=delivery.send(row.get("event_id").toString(),(String)row.get("body"));
        } catch(Exception ex) {
            if(ex instanceof InterruptedException) Thread.currentThread().interrupt();
            int delay=Math.min(300,5 << Math.min(6,((Number)row.get("attempts")).intValue()));
            String reason=ex.getClass().getSimpleName();
            db.update("""
                UPDATE event_outbox SET attempts=attempts+1,last_error=?,
                    next_attempt_at=clock_timestamp()+? * interval '1 second'
                WHERE id=?
                """,reason,delay,id);
            log.warn("Reminder {} failed ({}), retry in {}s",id,reason,delay);
            return false;
        }
        db.update("""
            UPDATE event_outbox SET published_at=clock_timestamp(),attempts=attempts+1,last_error=NULL,
                kafka_topic=?,kafka_partition=?,kafka_offset=? WHERE id=?
            """,ack.topic(),ack.partition(),ack.offset(),id);
        return true;
    }
}
