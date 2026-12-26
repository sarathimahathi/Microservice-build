package com.circleup.admin_service.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.circleup.admin_service.PostgresTestcontainersConfig;
import com.circleup.admin_service.TestJwtSupportConfig;
import com.circleup.admin_service.dto.ModerationDecisionRequest;
import com.circleup.admin_service.dto.ModerationDecisionType;
import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.OutboxEvent;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.repository.OutboxEventRepository;
import com.circleup.admin_service.repository.ReportRepository;
import com.circleup.admin_service.service.AdminOutboxKafkaPublisher;
import com.circleup.admin_service.service.AdminOutboxKafkaPublisherScheduler;
import com.circleup.admin_service.service.AdminOutboxPublishStateService;
import com.circleup.admin_service.service.AdminOutboxPublishStateService.ClaimedOutboxEvent;
import com.circleup.admin_service.service.AdminOutboxPublishStateService.PublishFailureOutcome;
import com.circleup.admin_service.service.ModerationDecisionService;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.annotation.DirtiesContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
        "circleup.outbox.publisher.enabled=true",
        "circleup.outbox.publisher.topic=" + AdminOutboxKafkaIntegrationTest.TOPIC,
        "circleup.outbox.publisher.batch-size=5",
        "circleup.outbox.publisher.initial-delay-ms=600000",
        "circleup.outbox.publisher.send-timeout-ms=5000",
        "circleup.outbox.publisher.max-retries=3",
        "circleup.outbox.publisher.initial-backoff-ms=500",
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@EmbeddedKafka(
        partitions = 1,
        topics = { AdminOutboxKafkaIntegrationTest.TOPIC }
)
@Import({PostgresTestcontainersConfig.class, TestJwtSupportConfig.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AdminOutboxKafkaIntegrationTest {

    static final String TOPIC = "circleup.admin.enforcement.test";

    @Autowired
    private EmbeddedKafkaBroker embeddedKafkaBroker;

    @Autowired
    private ModerationDecisionService moderationDecisionService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private AdminOutboxPublishStateService publishStateService;

    @Autowired
    private AdminOutboxKafkaPublisher publisher;

    @Autowired
    private AdminOutboxKafkaPublisherScheduler scheduler;

    @Autowired
    private ProducerFactory<Object, Object> kafkaProducerFactory;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("DELETE FROM outbox_events");
        jdbcTemplate.execute("DELETE FROM admin_audit_logs");
        jdbcTemplate.execute("DELETE FROM moderation_actions");
        jdbcTemplate.execute("DELETE FROM reports");
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void publishesApprovedMediaRemovalEventToEmbeddedKafkaAndMarksPublishedInPostgres() throws Exception {
        Map<String, Object> producerProps = kafkaProducerFactory.getConfigurationProperties();
        assertThat(producerProps.get(ProducerConfig.ACKS_CONFIG)).isEqualTo("all");
        assertThat(producerProps.get(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG)).isEqualTo(true);

        UUID targetMediaId = UUID.randomUUID();
        Report report = reportRepository.saveAndFlush(new Report(
                "rep-kafka-1", TargetType.MEDIA, targetMediaId.toString(), "owner-kafka-1",
                ReportCategory.INAPPROPRIATE_CONTENT, "Reported photo for removal.", null, ReportPriority.URGENT));

        authenticateAsModerator("mod-kafka-1");
        moderationDecisionService.recordDecision(
                report.getId(),
                new ModerationDecisionRequest(
                        ModerationDecisionType.APPROVE,
                        "Confirmed inappropriate content",
                        "Enforcement via Kafka outbox",
                        EnforcementInstruction.CONTENT_REMOVAL_REQUESTED,
                        0L
                )
        );

        try (Consumer<String, String> consumer = createConsumer("admin-kafka-grp-" + UUID.randomUUID())) {
            embeddedKafkaBroker.consumeFromAnEmbeddedTopic(consumer, TOPIC);
            Set<TopicPartition> assigned = consumer.assignment();
            consumer.seekToEnd(assigned);
            for (TopicPartition tp : assigned) {
                consumer.position(tp);
            }

            scheduler.pollAndPublish();

            ConsumerRecord<String, String> record = KafkaTestUtils.getSingleRecord(consumer, TOPIC, Duration.ofSeconds(10));
            assertThat(record.key()).isEqualTo(targetMediaId.toString());
            assertThat(record.value())
                    .doesNotContain("objectKey")
                    .doesNotContain("bucketName")
                    .doesNotContain("presigned")
                    .doesNotContain("Bearer");

            JsonNode envelope = objectMapper.readTree(record.value());
            assertThat(UUID.fromString(envelope.get("eventId").asString())).isNotNull();
            assertThat(envelope.get("eventType").asString()).isEqualTo("ADMIN_ENFORCEMENT_REQUESTED");
            assertThat(envelope.get("schemaVersion").asInt()).isEqualTo(1);
            assertThat(Instant.parse(envelope.get("occurredAt").asString())).isNotNull();
            assertThat(envelope.get("aggregateType").asString()).isEqualTo("REPORT");
            assertThat(UUID.fromString(envelope.get("aggregateId").asString())).isEqualTo(report.getId());
            assertThat(envelope.get("correlationId").asString()).isNotBlank();

            JsonNode payload = envelope.get("payload");
            assertThat(payload.get("eventType").asString()).isEqualTo("ADMIN_ENFORCEMENT_REQUESTED");
            assertThat(UUID.fromString(payload.get("reportId").asString())).isEqualTo(report.getId());
            assertThat(UUID.fromString(payload.get("moderationActionId").asString())).isNotNull();
            assertThat(payload.get("targetType").asString()).isEqualTo("MEDIA");
            assertThat(UUID.fromString(payload.get("targetMediaId").asString())).isEqualTo(targetMediaId);
            assertThat(payload.get("targetMediaId").asString()).isEqualTo(record.key());
            assertThat(payload.get("enforcementInstruction").asString()).isEqualTo("CONTENT_REMOVAL_REQUESTED");
            assertThat(payload.get("actorId").asString()).isEqualTo("mod-kafka-1");
            assertThat(payload.get("reason").asString()).isEqualTo("Confirmed inappropriate content");
            assertThat(Instant.parse(payload.get("occurredAt").asString())).isNotNull();
            assertThat(payload.get("correlationId").asString()).isEqualTo(envelope.get("correlationId").asString());

            assertThat(publisher.publishPendingBatch()).isZero();
        }

        List<OutboxEvent> events = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("REPORT", report.getId());
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().getPublishedAt()).isNotNull();
        assertThat(events.getFirst().getClaimToken()).isNull();
        assertThat(events.getFirst().getLockedUntil()).isNull();
    }

    @Test
    void retainsEventWithBackoffWhenPublishFailsAndAllowsRetryAfterBackoff() {
        UUID targetMediaId = UUID.randomUUID();
        Report report = reportRepository.saveAndFlush(new Report(
                "rep-retry-1", TargetType.MEDIA, targetMediaId.toString(), "owner-retry-1",
                ReportCategory.SPAM, "Retry test report.", null, ReportPriority.HIGH));

        authenticateAsModerator("mod-retry-1");
        moderationDecisionService.recordDecision(
                report.getId(),
                new ModerationDecisionRequest(
                        ModerationDecisionType.APPROVE,
                        "Needs removal retry test",
                        null,
                        EnforcementInstruction.CONTENT_REMOVAL_REQUESTED,
                        0L
                )
        );

        List<ClaimedOutboxEvent> claimed = publishStateService.claimPublishBatch();
        assertThat(claimed).hasSize(1);
        ClaimedOutboxEvent event = claimed.getFirst();

        PublishFailureOutcome failOutcome = publishStateService.markPublishFailed(
                event.eventId(), event.claimToken(), "Kafka broker timeout");
        assertThat(failOutcome).isEqualTo(PublishFailureOutcome.RETRY_SCHEDULED);

        OutboxEvent persisted = outboxEventRepository.findById(event.eventId()).orElseThrow();
        assertThat(persisted.getPublishedAt()).isNull();
        assertThat(persisted.getRetryCount()).isEqualTo(1);
        assertThat(persisted.getClaimToken()).isNull();
        assertThat(persisted.getNextAttemptAt()).isAfter(persisted.getCreatedAt());

        // Before backoff elapses, claimPublishBatch returns empty
        assertThat(publishStateService.claimPublishBatch()).isEmpty();

        // Advance nextAttemptAt to past and publish succeeds
        persisted.setNextAttemptAt(persisted.getCreatedAt().minusSeconds(1));
        outboxEventRepository.saveAndFlush(persisted);

        assertThat(publisher.publishPendingBatch()).isEqualTo(1);
        OutboxEvent published = outboxEventRepository.findById(event.eventId()).orElseThrow();
        assertThat(published.getPublishedAt()).isNotNull();
        assertThat(published.getLastError()).isNull();
    }

    private Consumer<String, String> createConsumer(String groupId) {
        Map<String, Object> props = new HashMap<>(KafkaTestUtils.consumerProps(embeddedKafkaBroker, groupId, false));
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        return new DefaultKafkaConsumerFactory<>(
                props,
                new StringDeserializer(),
                new StringDeserializer()
        ).createConsumer();
    }

    private void authenticateAsModerator(String userId) {
        Jwt jwt = Jwt.withTokenValue("tok-" + userId)
                .header("alg", "RS256")
                .subject(userId)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("ROLE_MODERATOR"), userId)
        );
    }
}
