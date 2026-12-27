package com.circleup.media_service.config;

import com.circleup.media_service.exception.NonRetryableModerationEventException;
import com.circleup.media_service.service.ModerationEnforcementProcessor;
import jakarta.annotation.PostConstruct;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Configures the disabled-by-default Kafka consumer infrastructure for Admin moderation enforcement.
 * Fails fast on startup if enabled without required broker, topic, consumer group, or DLQ settings.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ModerationConsumerProperties.class)
public class ModerationConsumerConfig {

    public static final String MODERATION_KAFKA_LISTENER_CONTAINER_FACTORY =
            "moderationKafkaListenerContainerFactory";

    @Configuration(proxyBeanMethods = false)
    @EnableKafka
    @ConditionalOnProperty(name = "media.moderation.consumer.enabled", havingValue = "true")
    static class EnabledModerationConsumerConfiguration {

        private final Environment environment;
        private final ModerationConsumerProperties properties;

        EnabledModerationConsumerConfiguration(
                Environment environment,
                ModerationConsumerProperties properties
        ) {
            this.environment = environment;
            this.properties = properties;
        }

        @PostConstruct
        void validateRequiredConsumerSettings() {
            String bootstrapServers = environment.getProperty("spring.kafka.bootstrap-servers");
            if (bootstrapServers == null || bootstrapServers.isBlank()) {
                throw new IllegalStateException(
                        "spring.kafka.bootstrap-servers must be explicitly configured when "
                                + "media.moderation.consumer.enabled=true"
                );
            }
            if (properties.getTopic() == null || properties.getTopic().isBlank()) {
                throw new IllegalStateException(
                        "media.moderation.consumer.topic must be explicitly configured when "
                                + "media.moderation.consumer.enabled=true"
                );
            }
            if (properties.getGroupId() == null || properties.getGroupId().isBlank()) {
                throw new IllegalStateException(
                        "media.moderation.consumer.group-id must not be blank when "
                                + "media.moderation.consumer.enabled=true"
                );
            }
            if (properties.isDlqEnabled()) {
                if (properties.getDlqTopic() == null || properties.getDlqTopic().isBlank()) {
                    throw new IllegalStateException(
                            "media.moderation.consumer.dlq-topic must be explicitly configured when "
                                    + "media.moderation.consumer.dlq-enabled=true"
                    );
                }
                if (properties.getDlqTopic().trim().equals(properties.getTopic().trim())) {
                    throw new IllegalStateException(
                            "media.moderation.consumer.dlq-topic must differ from media.moderation.consumer.topic"
                    );
                }
            }
        }

        @Bean
        ConsumerFactory<String, String> moderationConsumerFactory() {
            Map<String, Object> config = new HashMap<>();
            config.put(
                    ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                    environment.getRequiredProperty("spring.kafka.bootstrap-servers").trim()
            );
            config.put(ConsumerConfig.GROUP_ID_CONFIG, properties.getGroupId().trim());
            config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
            config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
            config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
            config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
            return new DefaultKafkaConsumerFactory<>(config);
        }

        @Bean
        DefaultErrorHandler moderationConsumerErrorHandler(
                ObjectProvider<KafkaTemplate<Object, Object>> kafkaTemplateProvider
        ) {
            FixedBackOff backOff = new FixedBackOff(
                    properties.getRetryBackoffMs(), properties.getMaxRetryAttempts());

            DefaultErrorHandler errorHandler;
            if (properties.isDlqEnabled()) {
                KafkaTemplate<Object, Object> kafkaTemplate = kafkaTemplateProvider.getIfAvailable();
                if (kafkaTemplate == null) {
                    throw new IllegalStateException(
                            "KafkaTemplate bean is required when media.moderation.consumer.dlq-enabled=true"
                    );
                }
                String dlqTopic = properties.getDlqTopic().trim();
                DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                        kafkaTemplate,
                        (record, ex) -> new TopicPartition(dlqTopic, -1)
                );
                errorHandler = new DefaultErrorHandler(recoverer, backOff);
            } else {
                errorHandler = new DefaultErrorHandler(backOff);
            }

            errorHandler.addNotRetryableExceptions(NonRetryableModerationEventException.class);
            return errorHandler;
        }

        @Bean(name = MODERATION_KAFKA_LISTENER_CONTAINER_FACTORY)
        ConcurrentKafkaListenerContainerFactory<String, String> moderationKafkaListenerContainerFactory(
                ConsumerFactory<String, String> moderationConsumerFactory,
                DefaultErrorHandler moderationConsumerErrorHandler
        ) {
            ConcurrentKafkaListenerContainerFactory<String, String> factory =
                    new ConcurrentKafkaListenerContainerFactory<>();
            factory.setConsumerFactory(moderationConsumerFactory);
            factory.setConcurrency(properties.getConcurrency());
            factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);
            factory.setCommonErrorHandler(moderationConsumerErrorHandler);
            return factory;
        }

        /**
         * Step 2 fail-closed boundary bean: prevents silent acknowledgement of valid enforcement
         * events until Step 3 supplies the persistent enforcement processor implementation.
         */
        @Bean
        @ConditionalOnMissingBean(ModerationEnforcementProcessor.class)
        ModerationEnforcementProcessor unimplementedModerationEnforcementProcessor() {
            return event -> {
                throw new IllegalStateException(
                        "Moderation enforcement processor is not yet implemented for action "
                                + event.moderationActionId()
                );
            };
        }
    }
}
