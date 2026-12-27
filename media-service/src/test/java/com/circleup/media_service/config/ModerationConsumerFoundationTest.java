package com.circleup.media_service.config;

import com.circleup.media_service.exception.NonRetryableModerationEventException;
import com.circleup.media_service.service.AdminEnforcementEvent;
import com.circleup.media_service.service.AdminEnforcementEventParser;
import com.circleup.media_service.service.AdminEnforcementKafkaListener;
import com.circleup.media_service.service.ModerationEnforcementProcessor;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.annotation.UserConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.support.Acknowledgment;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class ModerationConsumerFoundationTest {

    private final AdminEnforcementEventParser eventParser = new AdminEnforcementEventParser(new ObjectMapper());

    @Test
    void consumerBeansAreDisabledByDefault() {
        new ApplicationContextRunner()
                .withConfiguration(UserConfigurations.of(ModerationConsumerConfig.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("moderationKafkaListenerContainerFactory");
                    assertThat(context).doesNotHaveBean(ModerationEnforcementProcessor.class);
                });
    }

    @Test
    void failsStartupWhenEnabledWithoutBrokerTopicOrValidDlqTopic() {
        new ApplicationContextRunner()
                .withConfiguration(UserConfigurations.of(ModerationConsumerConfig.class))
                .withPropertyValues("media.moderation.consumer.enabled=true")
                .run(context -> assertThat(context).hasFailed());

        new ApplicationContextRunner()
                .withConfiguration(UserConfigurations.of(ModerationConsumerConfig.class))
                .withPropertyValues(
                        "media.moderation.consumer.enabled=true",
                        "spring.kafka.bootstrap-servers=localhost:9092"
                )
                .run(context -> assertThat(context).hasFailed());

        new ApplicationContextRunner()
                .withConfiguration(UserConfigurations.of(ModerationConsumerConfig.class))
                .withPropertyValues(
                        "media.moderation.consumer.enabled=true",
                        "spring.kafka.bootstrap-servers=localhost:9092",
                        "media.moderation.consumer.topic=circleup.admin.enforcement",
                        "media.moderation.consumer.dlq-enabled=true",
                        "media.moderation.consumer.dlq-topic=circleup.admin.enforcement"
                )
                .run(context -> assertThat(context).hasFailed());

        new ApplicationContextRunner()
                .withConfiguration(UserConfigurations.of(ModerationConsumerConfig.class))
                .withPropertyValues(
                        "media.moderation.consumer.enabled=true",
                        "spring.kafka.bootstrap-servers=localhost:9092",
                        "media.moderation.consumer.topic=circleup.admin.enforcement"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasBean(ModerationConsumerConfig.MODERATION_KAFKA_LISTENER_CONTAINER_FACTORY);
                    assertThat(context).hasSingleBean(ModerationEnforcementProcessor.class);
                    AdminEnforcementKafkaListener step2Listener = new AdminEnforcementKafkaListener(
                            eventParser,
                            context.getBean(ModerationEnforcementProcessor.class)
                    );
                    Acknowledgment step2Ack = mock(Acknowledgment.class);
                    UUID reportId = UUID.randomUUID();
                    ConsumerRecord<String, String> record = new ConsumerRecord<>(
                            "circleup.admin.enforcement",
                            0,
                            0L,
                            reportId.toString(),
                            validMediaEnforcementJson(
                                    reportId, UUID.randomUUID(), "MEDIA", "CONTENT_REMOVAL_REQUESTED")
                    );
                    assertThatThrownBy(() -> step2Listener.onMessage(record, step2Ack))
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessageContaining("not yet implemented");
                    verify(step2Ack, never()).acknowledge();
                });
    }

    @Test
    void listenerIgnoresMessageKeyAndAcknowledgesOnlyAfterProcessorSucceeds() {
        ModerationEnforcementProcessor processor = mock(ModerationEnforcementProcessor.class);
        AdminEnforcementKafkaListener listener = new AdminEnforcementKafkaListener(eventParser, processor);
        Acknowledgment acknowledgment = mock(Acknowledgment.class);

        UUID payloadMediaId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        String json = validMediaEnforcementJson(reportId, payloadMediaId, "MEDIA", "CONTENT_REMOVAL_REQUESTED");
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                "circleup.admin.enforcement", 0, 1L, "untrusted-different-key", json);

        listener.onMessage(record, acknowledgment);

        verify(processor).process(any(AdminEnforcementEvent.class));
        verify(acknowledgment).acknowledge();
    }

    @Test
    void listenerDoesNotAcknowledgeWhenProcessorFailsOrIsUnimplemented() {
        ModerationEnforcementProcessor failingProcessor = mock(ModerationEnforcementProcessor.class);
        doThrow(new IllegalStateException("Enforcement processor not implemented"))
                .when(failingProcessor).process(any(AdminEnforcementEvent.class));
        AdminEnforcementKafkaListener listener = new AdminEnforcementKafkaListener(eventParser, failingProcessor);
        Acknowledgment acknowledgment = mock(Acknowledgment.class);

        UUID reportId = UUID.randomUUID();
        String json = validMediaEnforcementJson(
                reportId, UUID.randomUUID(), "MEDIA", "CONTENT_REMOVAL_REQUESTED");
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                "circleup.admin.enforcement", 0, 2L, reportId.toString(), json);

        assertThatThrownBy(() -> listener.onMessage(record, acknowledgment))
                .isInstanceOf(IllegalStateException.class);
        verify(acknowledgment, never()).acknowledge();
    }

    @Test
    void listenerAcknowledgesUnsupportedValidEventWithoutInvokingProcessorAndRejectsMalformedEvent() {
        ModerationEnforcementProcessor processor = mock(ModerationEnforcementProcessor.class);
        AdminEnforcementKafkaListener listener = new AdminEnforcementKafkaListener(eventParser, processor);
        Acknowledgment unsupportedAck = mock(Acknowledgment.class);
        Acknowledgment malformedAck = mock(Acknowledgment.class);

        UUID reportId = UUID.randomUUID();
        ConsumerRecord<String, String> unsupportedRecord = new ConsumerRecord<>(
                "circleup.admin.enforcement", 0, 3L, "exp-1",
                validMediaEnforcementJson(reportId, UUID.randomUUID(), "EXPENSE", "CONTENT_REMOVAL_REQUESTED"));
        listener.onMessage(unsupportedRecord, unsupportedAck);
        verify(processor, never()).process(any());
        verify(unsupportedAck).acknowledge();

        ConsumerRecord<String, String> malformedRecord = new ConsumerRecord<>(
                "circleup.admin.enforcement", 0, 4L, "bad", "{invalid-json");
        assertThatThrownBy(() -> listener.onMessage(malformedRecord, malformedAck))
                .isInstanceOf(NonRetryableModerationEventException.class);
        verify(malformedAck, never()).acknowledge();
    }

    private String validMediaEnforcementJson(
            UUID reportId,
            UUID mediaId,
            String targetType,
            String instruction
    ) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "ADMIN_ENFORCEMENT_REQUESTED",
                  "schemaVersion": 1,
                  "occurredAt": "2026-12-25T08:00:00Z",
                  "aggregateType": "REPORT",
                  "aggregateId": "%s",
                  "correlationId": "corr-listener-1",
                  "payload": {
                    "eventType": "ADMIN_ENFORCEMENT_REQUESTED",
                    "reportId": "%s",
                    "moderationActionId": "%s",
                    "targetType": "%s",
                    "targetMediaId": "%s",
                    "enforcementInstruction": "%s",
                    "actorId": "mod-user-1",
                    "reason": "Policy violation",
                    "occurredAt": "2026-12-25T08:00:00Z",
                    "correlationId": "corr-listener-1"
                  }
                }
                """.formatted(
                UUID.randomUUID(),
                reportId,
                reportId,
                UUID.randomUUID(),
                targetType,
                mediaId,
                instruction
        );
    }
}
