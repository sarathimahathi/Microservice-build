package com.circleup.admin_service.config;

import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.kafka.autoconfigure.DefaultKafkaProducerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Configures the disabled-by-default transactional outbox Kafka publisher for Admin Service.
 * When enabled, fails fast at startup unless {@code spring.kafka.bootstrap-servers},
 * {@code circleup.outbox.publisher.topic}, and lease-to-batch safety invariants are satisfied.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AdminOutboxPublisherProperties.class)
public class AdminOutboxPublisherConfig {

    public static final String OUTBOX_KAFKA_TASK_SCHEDULER = "adminOutboxKafkaTaskScheduler";

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    Clock adminOutboxClock() {
        return Clock.systemUTC();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "circleup.outbox.publisher.enabled", havingValue = "true")
    static class EnabledPublisherConfiguration {

        private static final Logger log = LoggerFactory.getLogger(EnabledPublisherConfiguration.class);
        private static final long DEFAULT_KAFKA_LINGER_MS = 5L;
        private static final long MIN_REQUEST_TIMEOUT_MS = 250L;

        private final Environment environment;
        private final AdminOutboxPublisherProperties properties;

        EnabledPublisherConfiguration(
                Environment environment,
                AdminOutboxPublisherProperties properties
        ) {
            this.environment = environment;
            this.properties = properties;
        }

        @PostConstruct
        void validateRequiredKafkaSettings() {
            String bootstrapServers = environment.getProperty("spring.kafka.bootstrap-servers");
            if (bootstrapServers == null || bootstrapServers.isBlank()) {
                throw new IllegalStateException(
                        "spring.kafka.bootstrap-servers must be explicitly configured when "
                                + "circleup.outbox.publisher.enabled=true"
                );
            }
            if (properties.getTopic() == null || properties.getTopic().isBlank()) {
                throw new IllegalStateException(
                        "circleup.outbox.publisher.topic must be explicitly configured when "
                                + "circleup.outbox.publisher.enabled=true"
                );
            }
            if (!properties.isLeaseDurationSafeForBatch()) {
                throw new IllegalStateException(
                        "circleup.outbox.publisher.claim-lease-seconds (" + properties.getClaimLeaseSeconds()
                                + "s) must be >= (batch-size * send-timeout-ms) + 10000 ms headroom"
                );
            }
        }

        @Bean(name = OUTBOX_KAFKA_TASK_SCHEDULER)
        ThreadPoolTaskScheduler adminOutboxKafkaTaskScheduler() {
            ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
            scheduler.setPoolSize(1);
            scheduler.setThreadNamePrefix("admin-outbox-kafka-");
            scheduler.setWaitForTasksToCompleteOnShutdown(true);
            scheduler.setAwaitTerminationSeconds(10);
            return scheduler;
        }

        @Bean
        DefaultKafkaProducerFactoryCustomizer adminOutboxKafkaProducerFactoryCustomizer() {
            return factory -> {
                Map<String, Object> existing = factory.getConfigurationProperties();
                Map<String, Object> defaults = new HashMap<>();
                long sendTimeoutMs = properties.getSendTimeoutMs();
                long lingerMs = parseLongOrDefault(
                        existing.get(ProducerConfig.LINGER_MS_CONFIG), DEFAULT_KAFKA_LINGER_MS);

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
