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
            @Value("${circleup.kafka.topics.expense-events:circleup.expense.events.v1}") String topicName) {
        return new NewTopic(topicName, 1, (short) 1);
    }

    @Bean
    public NewTopic settlementEventsTopic(
            @Value("${circleup.kafka.topics.settlement-events:circleup.settlement.events.v1}") String topicName) {
        return new NewTopic(topicName, 1, (short) 1);
    }
}
