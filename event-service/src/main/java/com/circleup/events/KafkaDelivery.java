package com.circleup.events;

import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

@FunctionalInterface
interface Delivery {
    record Ack(String topic, int partition, long offset) {}
    Ack send(String key, String payload) throws Exception;
}

@Configuration
@ConditionalOnProperty(name="circle.kafka.enabled",havingValue="true")
class KafkaDelivery {
    @Bean(destroyMethod="close")
    KafkaProducer<String,String> reminderProducer(@Value("${circle.kafka.servers}") String servers) {
        return producer(servers);
    }

    static KafkaProducer<String,String> producer(String servers) {
        Map<String,Object> settings = Map.of(
            "bootstrap.servers",servers,
            "client.id","circleup-event-reminders",
            "acks","all",
            "enable.idempotence",true,
            "max.in.flight.requests.per.connection",5,
            "max.block.ms",3000,
            "request.timeout.ms",3000,
            "delivery.timeout.ms",6000);
        return new KafkaProducer<>(settings,new StringSerializer(),new StringSerializer());
    }

    @Bean
    Delivery reminderDelivery(KafkaProducer<String,String> producer,@Value("${circle.kafka.topic}") String topic) {
        return sender(producer,topic);
    }

    static Delivery sender(KafkaProducer<String,String> producer,String topic) {
        return (key,payload) -> {
            var result=producer.send(new ProducerRecord<>(topic,key,payload)).get(7,TimeUnit.SECONDS);
            return new Delivery.Ack(result.topic(),result.partition(),result.offset());
        };
    }
}
