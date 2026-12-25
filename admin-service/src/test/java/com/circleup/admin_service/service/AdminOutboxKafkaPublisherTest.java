package com.circleup.admin_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.circleup.admin_service.config.AdminOutboxPublisherProperties;
import com.circleup.admin_service.service.AdminOutboxPublishStateService.ClaimedOutboxEvent;
import com.circleup.admin_service.service.AdminOutboxPublishStateService.MarkPublishedOutcome;
import com.circleup.admin_service.service.AdminOutboxPublishStateService.PublishFailureOutcome;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.context.annotation.UserConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.circleup.admin_service.config.AdminOutboxPublisherConfig;

@ExtendWith(MockitoExtension.class)
class AdminOutboxKafkaPublisherTest {

    private static final Instant NOW = Instant.parse("2026-12-25T08:00:00Z");

    @Mock
    private AdminOutboxPublishStateService stateService;

    @Mock
    private KafkaTemplate<Object, Object> kafkaTemplate;

    private AdminOutboxPublisherProperties properties;
    private AdminOutboxKafkaMessageMapper messageMapper;
    private AdminOutboxKafkaPublisher publisher;

    @BeforeEach
    void setUp() {
        properties = new AdminOutboxPublisherProperties();
        properties.setEnabled(true);
        properties.setTopic("circleup.admin.enforcement");
        properties.setSendTimeoutMs(500);
        properties.setClaimLeaseSeconds(30);
        properties.setBatchSize(5);
        properties.setMaxRetries(3);
        messageMapper = new AdminOutboxKafkaMessageMapper(new ObjectMapper());
        publisher = new AdminOutboxKafkaPublisher(stateService, messageMapper, kafkaTemplate, properties);
    }

    @Test
    void publishesClaimedEventAndMarksPublishedOnKafkaAcknowledgement() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();
        String payloadJson = """
                {
                  "eventType": "ADMIN_ENFORCEMENT_REQUESTED",
                  "reportId": "%s",
                  "moderationActionId": "%s",
                  "targetType": "MEDIA",
                  "targetMediaId": "%s",
                  "enforcementInstruction": "CONTENT_REMOVAL_REQUESTED",
                  "actorId": "mod-1",
                  "reason": "Policy violation",
                  "occurredAt": "2026-12-25T08:00:00Z",
                  "correlationId": "corr-1"
                }
                """.formatted(reportId, UUID.randomUUID(), mediaId);

        ClaimedOutboxEvent claimed = new ClaimedOutboxEvent(
                eventId, claimToken, "ADMIN_ENFORCEMENT_REQUESTED", "REPORT", reportId, 1,
                payloadJson, "corr-1", NOW
        );
        when(stateService.claimPublishBatch()).thenReturn(List.of(claimed));
        when(kafkaTemplate.send(eq("circleup.admin.enforcement"), eq(mediaId.toString()), anyString()))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
        when(stateService.markPublished(eventId, claimToken)).thenReturn(MarkPublishedOutcome.PUBLISHED);

        int attempted = publisher.publishPendingBatch();

        assertThat(attempted).isEqualTo(1);
        verify(stateService).markPublished(eventId, claimToken);
        verify(stateService, never()).markPublishFailed(any(), any(), any());

        var serialized = messageMapper.toKafkaMessage(claimed);
        JsonNode envelope = new ObjectMapper().readTree(serialized.valueJson());
        assertThat(envelope.get("eventId").asString()).isEqualTo(eventId.toString());
        assertThat(envelope.get("eventType").asString()).isEqualTo("ADMIN_ENFORCEMENT_REQUESTED");
        assertThat(envelope.get("correlationId").asString()).isEqualTo("corr-1");
        assertThat(envelope.get("payload").get("targetMediaId").asString()).isEqualTo(mediaId.toString());
    }

    @Test
    void recordsFailureAndReleasesRemainingClaimsWhenKafkaFailsOrTimesOut() {
        UUID e1 = UUID.randomUUID();
        UUID e2 = UUID.randomUUID();
        UUID t1 = UUID.randomUUID();
        UUID t2 = UUID.randomUUID();

        ClaimedOutboxEvent c1 = new ClaimedOutboxEvent(
                e1, t1, "ADMIN_ENFORCEMENT_REQUESTED", "REPORT", UUID.randomUUID(), 1,
                "{\"targetMediaId\":\"m-1\"}", "corr-1", NOW);
        ClaimedOutboxEvent c2 = new ClaimedOutboxEvent(
                e2, t2, "ADMIN_ENFORCEMENT_REQUESTED", "REPORT", UUID.randomUUID(), 1,
                "{\"targetMediaId\":\"m-2\"}", "corr-2", NOW);

        when(stateService.claimPublishBatch()).thenReturn(List.of(c1, c2));
        CompletableFuture<SendResult<Object, Object>> failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new TimeoutException("Broker down"));
        when(kafkaTemplate.send(eq("circleup.admin.enforcement"), eq("m-1"), anyString()))
                .thenReturn(failedFuture);
        when(stateService.markPublishFailed(eq(e1), eq(t1), anyString()))
                .thenReturn(PublishFailureOutcome.RETRY_SCHEDULED);

        int attempted = publisher.publishPendingBatch();

        assertThat(attempted).isEqualTo(1);
        verify(stateService, never()).markPublished(any(), any());
        verify(stateService).markPublishFailed(eq(e1), eq(t1), anyString());
        verify(stateService).releaseClaim(e2, t2);
    }

    @Test
    void failsStartupWhenEnabledWithoutBrokerOrTopic() {
        new ApplicationContextRunner()
                .withConfiguration(UserConfigurations.of(AdminOutboxPublisherConfig.class))
                .withPropertyValues("circleup.outbox.publisher.enabled=true")
                .run(context -> assertThat(context).hasFailed());

        new ApplicationContextRunner()
                .withConfiguration(UserConfigurations.of(AdminOutboxPublisherConfig.class))
                .withPropertyValues(
                        "circleup.outbox.publisher.enabled=true",
                        "spring.kafka.bootstrap-servers=localhost:9092"
                )
                .run(context -> assertThat(context).hasFailed());
    }
}
