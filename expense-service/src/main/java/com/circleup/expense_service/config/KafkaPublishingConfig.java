package com.circleup.expense_service.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(
        name = "circleup.outbox.publisher.enabled",
        havingValue = "true"
)
public class KafkaPublishingConfig {

    @Bean
    public NewTopic expenseEventsTopic(
            @Value("${circleup.kafka.topics.expense-events:circleup.expense.events.v1}") String topicName,
            @Value("${circleup.kafka.topics.partitions:1}") int partitions,
            @Value("${circleup.kafka.topics.replicas:1}") short replicas) {
        return new NewTopic(topicName, partitions, replicas);
    }

    @Bean
    public NewTopic settlementEventsTopic(
            @Value("${circleup.kafka.topics.settlement-events:circleup.settlement.events.v1}") String topicName,
            @Value("${circleup.kafka.topics.partitions:1}") int partitions,
            @Value("${circleup.kafka.topics.replicas:1}") short replicas) {
        return new NewTopic(topicName, partitions, replicas);
    }
}
