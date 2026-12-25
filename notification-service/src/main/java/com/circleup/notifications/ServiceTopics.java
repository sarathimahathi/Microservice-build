package com.circleup.notifications;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// Topic names are versioned contracts. Only the producer on each topic selects recipients.
@Component
class ServiceTopics {
    private final DomainEvents events;
    private final ObjectMapper mapper;
    ServiceTopics(DomainEvents events,ObjectMapper mapper) { this.events=events; this.mapper=mapper; }

    static final String GROUP="circleup.group.v1", CALL="circleup.call.v1", CHAT="circleup.chat.v1",
        EXPENSE="circleup.expense.v1", MEDIA="circleup.media.v1", EVENT="circleup.event.v1",
        REMINDER="circleup.events.reminder-due.v1";
    private static final Map<String,Category> ROUTES=Map.of(GROUP,Category.GROUP,CALL,Category.CALL,
        CHAT,Category.CHAT,EXPENSE,Category.EXPENSE,MEDIA,Category.MEDIA,EVENT,Category.EVENT);

    record Reminder(String messageId,String type,int version,String title,String startsAt,List<String> attendeeIds) {}

    @Transactional(rollbackFor=Exception.class)
    public void route(String topic,String json) throws Exception {
        if(REMINDER.equals(topic)) {
            Reminder r=mapper.readValue(json,Reminder.class);
            if(r==null || !"ReminderDue".equals(r.type()) || r.version()!=1 || r.attendeeIds()==null
                    || r.title()==null || r.title().isBlank() || r.startsAt()==null || r.startsAt().isBlank()
                    || r.messageId()==null || r.messageId().isBlank())
                throw new IllegalArgumentException("Invalid ReminderDue v1");
            // The Event Service assigns a different messageId to each scheduled reminder.
            for(String user:new TreeSet<>(r.attendeeIds()))
                events.accept(new DomainEvent(r.messageId(),user,EventKind.EVENT_REMINDER,
                    r.title()+" starts at "+r.startsAt(),null,null));
            return;
        }
        DomainEvent event=mapper.readValue(json,DomainEvent.class);
        if(event==null || event.type()==null || event.type().category!=ROUTES.get(topic))
            throw new IllegalArgumentException("Event does not match its source topic");
        events.accept(event);
    }
}

@Component
@ConditionalOnProperty(name="app.kafka",havingValue="true")
class SourceConsumer {
    private final ServiceTopics topics;
    SourceConsumer(ServiceTopics topics) { this.topics=topics; }
    @KafkaListener(topics={ServiceTopics.GROUP,ServiceTopics.CALL,ServiceTopics.CHAT,ServiceTopics.EXPENSE,
        ServiceTopics.MEDIA,ServiceTopics.EVENT,ServiceTopics.REMINDER},groupId="circleup-notification-sources-v1")
    public void consume(ConsumerRecord<String,String> record) throws Exception {
        topics.route(record.topic(),record.value());
    }
}
