package com.circleup.media_service.service;

import com.circleup.media_service.config.CorrelationIdSupport;
import com.circleup.media_service.config.ModerationConsumerConfig;
import com.circleup.media_service.service.AdminEnforcementEventParser.ParseResult;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Kafka listener for Admin moderation enforcement events. Uses manual acknowledgement so valid
 * enforcement records are committed only after the underlying {@link ModerationEnforcementProcessor}
 * succeeds.
 */
@Component
@ConditionalOnProperty(name = "media.moderation.consumer.enabled", havingValue = "true")
public class AdminEnforcementKafkaListener {

    private static final Logger log = LoggerFactory.getLogger(AdminEnforcementKafkaListener.class);

    private final AdminEnforcementEventParser eventParser;
    private final ModerationEnforcementProcessor processor;

    public AdminEnforcementKafkaListener(
            AdminEnforcementEventParser eventParser,
            ModerationEnforcementProcessor processor
    ) {
        this.eventParser = eventParser;
        this.processor = processor;
    }

    @KafkaListener(
            topics = "${media.moderation.consumer.topic}",
            groupId = "${media.moderation.consumer.group-id:media-service-moderation-enforcement}",
            containerFactory = ModerationConsumerConfig.MODERATION_KAFKA_LISTENER_CONTAINER_FACTORY
    )
    public void onMessage(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
        if (acknowledgment == null) {
            throw new IllegalStateException("Manual Kafka Acknowledgment is required");
        }
        String rawPayload = record != null ? record.value() : null;
        ParseResult parseResult = eventParser.parse(rawPayload);

        switch (parseResult) {
            case ParseResult.Unsupported unsupported -> {
                try (CorrelationIdSupport.Scope ignored =
                        CorrelationIdSupport.openMdcScope(unsupported.correlationId())) {
                    log.info("Skipping unsupported Admin event {} ({}): {}",
                            unsupported.eventId(), unsupported.reason(), unsupported.detail());
                }
                acknowledgment.acknowledge();
            }
            case ParseResult.Supported supported -> {
                AdminEnforcementEvent event = supported.event();
                try (CorrelationIdSupport.Scope ignored =
                        CorrelationIdSupport.openMdcScope(event.correlationId())) {
                    processor.process(event);
                    acknowledgment.acknowledge();
                    log.info("Processed Admin enforcement event {} actionId={} targetMediaId={}",
                            event.eventId(), event.moderationActionId(), event.targetMediaId());
                }
            }
        }
    }
}
