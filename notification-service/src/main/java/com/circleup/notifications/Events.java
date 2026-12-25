package com.circleup.notifications;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.*;
import org.springframework.util.backoff.FixedBackOff;
import org.apache.kafka.common.TopicPartition;

@Configuration
@ConditionalOnProperty(name="app.kafka",havingValue="true")
class Events {
    private final Inbox inbox;
    private final ObjectMapper mapper;
    Events(Inbox inbox,ObjectMapper mapper) { this.inbox=inbox; this.mapper=mapper; }

    @KafkaListener(topics="${NOTIFICATION_TOPIC:circleup.notifications.v1}",groupId="circleup-notifications-v1")
    public void receive(String value) throws Exception {
        inbox.accept(mapper.readValue(value,Message.class));
    }

    @Bean
    CommonErrorHandler errors(KafkaTemplate<Object,Object> kafka) {
        var dead=new DeadLetterPublishingRecoverer(kafka,(record,error)->new TopicPartition(record.topic()+".DLT",-1));
        dead.setFailIfSendResultIsError(true);
        return new DefaultErrorHandler(dead,new FixedBackOff(2000,3));
    }
}
