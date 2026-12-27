package com.circleup.media_service.config;

import jakarta.annotation.PostConstruct;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.kafka.autoconfigure.DefaultKafkaProducerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Configures the disabled-by-default transactional outbox Kafka publisher.
 * When enabled, fails fast at startup unless {@code spring.kafka.bootstrap-servers},
 * {@code media.outbox.publisher.topic}, and lease-to-batch safety invariants are satisfied.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OutboxPublisherProperties.class)
public class OutboxPublisherConfig {

    public static final String OUTBOX_KAFKA_TASK_SCHEDULER = "outboxKafkaTaskScheduler";

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "media.outbox.publisher.enabled", havingValue = "true")
    static class EnabledPublisherConfiguration {

        private static final Logger log = LoggerFactory.getLogger(EnabledPublisherConfiguration.class);
        private static final long DEFAULT_KAFKA_LINGER_MS = 5L;
        private static final long MIN_REQUEST_TIMEOUT_MS = 250L;

        private final Environment environment;
        private final OutboxPublisherProperties properties;

        EnabledPublisherConfiguration(Environment environment, OutboxPublisherProperties properties) {
            this.environment = environment;
            this.properties = properties;
        }

        @PostConstruct
        void validateRequiredKafkaSettings() {
            String bootstrapServers = environment.getProperty("spring.kafka.bootstrap-servers");
            if (bootstrapServers == null || bootstrapServers.isBlank()) {
                throw new IllegalStateException(
                        "spring.kafka.bootstrap-servers must be explicitly configured when "
                                + "media.outbox.publisher.enabled=true"
                );
            }
            if (properties.getTopic() == null || properties.getTopic().isBlank()) {
                throw new IllegalStateException(
                        "media.outbox.publisher.topic must be explicitly configured when "
                                + "media.outbox.publisher.enabled=true"
                );
            }
            if (properties.isDlqEnabled()) {
                if (properties.getDlqTopic() == null || properties.getDlqTopic().isBlank()) {
                    throw new IllegalStateException(
                            "media.outbox.publisher.dlq-topic must be explicitly configured when "
                                    + "media.outbox.publisher.dlq-enabled=true"
                    );
                }
                if (properties.getDlqTopic().trim().equals(properties.getTopic().trim())) {
                    throw new IllegalStateException(
                            "media.outbox.publisher.dlq-topic must differ from media.outbox.publisher.topic"
                    );
                }
            }
            if (!properties.isLeaseDurationSafeForBatch()) {
                throw new IllegalStateException(
                        "media.outbox.publisher.claim-lease-seconds (" + properties.getClaimLeaseSeconds()
                                + "s) must be >= (batch-size * send-timeout-ms) + 10000 ms headroom"
                );
            }
        }

        /**
         * Isolates outbox Kafka polling onto its own single-thread executor so Kafka broker outages
         * cannot starve {@code MediaProcessingScheduler} or {@code UploadCleanupScheduler}.
         */
        @Bean(name = OUTBOX_KAFKA_TASK_SCHEDULER)
        ThreadPoolTaskScheduler outboxKafkaTaskScheduler() {
            ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
            scheduler.setPoolSize(1);
            scheduler.setThreadNamePrefix("outbox-kafka-scheduler-");
            scheduler.setWaitForTasksToCompleteOnShutdown(true);
            scheduler.setAwaitTerminationSeconds(10);
            return scheduler;
        }

        @Bean
        DefaultKafkaProducerFactoryCustomizer outboxKafkaProducerFactoryCustomizer() {
            return factory -> {
                Map<String, Object> existing = factory.getConfigurationProperties();
                Map<String, Object> defaults = new HashMap<>();
                long sendTimeoutMs = properties.getSendTimeoutMs();
                long lingerMs = parseLongOrDefault(existing.get(ProducerConfig.LINGER_MS_CONFIG), DEFAULT_KAFKA_LINGER_MS);

                if (!existing.containsKey(ProducerConfig.MAX_BLOCK_MS_CONFIG)) {
                    defaults.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, sendTimeoutMs);
                }

                long effectiveRequestTimeoutMs;
                if (existing.containsKey(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG)) {
                    effectiveRequestTimeoutMs = parseLongOrDefault(
                            existing.get(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG), sendTimeoutMs);
                } else {
                    effectiveRequestTimeoutMs = computeAlignedRequestTimeoutMs(sendTimeoutMs, lingerMs);
                    defaults.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, (int) effectiveRequestTimeoutMs);
                }

                long effectiveDeliveryTimeoutMs;
                if (existing.containsKey(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG)) {
                    effectiveDeliveryTimeoutMs = parseLongOrDefault(
                            existing.get(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG), sendTimeoutMs);
                } else {
                    // Enforce Kafka invariant: delivery.timeout.ms >= linger.ms + request.timeout.ms
                    effectiveDeliveryTimeoutMs = Math.max(sendTimeoutMs, lingerMs + effectiveRequestTimeoutMs);
                    defaults.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, (int) effectiveDeliveryTimeoutMs);
                }

                long leaseMs = Math.multiplyExact(properties.getClaimLeaseSeconds(), 1000L);
                if (effectiveDeliveryTimeoutMs >= leaseMs) {
                    log.warn("Configured Kafka producer delivery.timeout.ms ({} ms) reaches or exceeds "
                                    + "claim-lease-seconds ({} ms); duplicate delivery risk increases on slow brokers",
                            effectiveDeliveryTimeoutMs, leaseMs);
                }

                if (!existing.containsKey(ProducerConfig.ACKS_CONFIG)) {
                    defaults.put(ProducerConfig.ACKS_CONFIG, "all");
                }
                if (!existing.containsKey(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG)) {
                    defaults.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
                }
                if (!defaults.isEmpty()) {
                    factory.updateConfigs(defaults);
                }
            };
        }

        private long computeAlignedRequestTimeoutMs(long sendTimeoutMs, long lingerMs) {
            long maxAllowed = Math.max(MIN_REQUEST_TIMEOUT_MS, sendTimeoutMs - lingerMs);
            long halfBudget = Math.max(MIN_REQUEST_TIMEOUT_MS, sendTimeoutMs / 2L);
            return Math.min(maxAllowed, halfBudget);
        }

        private long parseLongOrDefault(Object raw, long fallback) {
            if (raw instanceof Number number) {
                return number.longValue();
            }
            if (raw instanceof String text && !text.isBlank()) {
                try {
                    return Long.parseLong(text.trim());
                } catch (NumberFormatException ignored) {
                    return fallback;
                }
            }
            return fallback;
        }
    }
}
