package com.circleup.expense_service.integration;

import com.circleup.expense_service.client.GroupMembershipClient;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.entity.ExpenseAuditLog;
import com.circleup.expense_service.entity.OutboxEvent;
import com.circleup.expense_service.filter.CorrelationIdFilter;
import com.circleup.expense_service.repository.ExpenseAuditLogRepository;
import com.circleup.expense_service.repository.ExpenseParticipantRepository;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.ExpenseShareRepository;
import com.circleup.expense_service.repository.IdempotencyRecordRepository;
import com.circleup.expense_service.repository.OutboxEventRepository;
import com.circleup.expense_service.repository.SettlementRepository;
import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.service.IdempotencyService;
import com.circleup.expense_service.service.OutboxPublisherService;
import com.circleup.expense_service.service.SettlementService;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "circleup.outbox.publisher.enabled=true",
        "circleup.outbox.publisher.delay-ms=600000",
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@EmbeddedKafka(
        partitions = 1,
        topics = {"circleup.expense.events.v1", "circleup.settlement.events.v1"}
)
@DirtiesContext
class KafkaOutboxPublishingIntegrationTest {

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private SettlementService settlementService;

    @Autowired
    private OutboxPublisherService outboxPublisherService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private ExpenseShareRepository shareRepository;

    @Autowired
    private ExpenseParticipantRepository participantRepository;

    @Autowired
    private SettlementRepository settlementRepository;

    @Autowired
    private ExpenseAuditLogRepository auditLogRepository;

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Autowired
    private EmbeddedKafkaBroker embeddedKafkaBroker;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private GroupMembershipClient groupMembershipClient;

    @Test
    void shouldPublishExpenseAndSettlementEventsToKafkaAndMarkOutboxPublished() {
        String groupId = "kafka-int-group-" + UUID.randomUUID();
        String correlationId = "corr-kafka-int-" + UUID.randomUUID();

        String expenseIdempotencyKey = "kafka-exp-" + UUID.randomUUID();
        String settlementIdempotencyKey = "kafka-set-" + UUID.randomUUID();
        UUID expenseId = null;
        UUID settlementId = null;

        Map<String, Object> consumerProps = KafkaTestUtils.consumerProps(
                embeddedKafkaBroker,
                "expense-service-test-consumer",
                true
        );
        consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        consumerProps.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumerProps.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);

        try (Consumer<String, String> consumer =
                     new DefaultKafkaConsumerFactory<String, String>(consumerProps).createConsumer()) {

            embeddedKafkaBroker.consumeFromEmbeddedTopics(
                    consumer,
                    "circleup.expense.events.v1",
                    "circleup.settlement.events.v1"
            );

            MDC.put(CorrelationIdFilter.MDC_KEY, correlationId);
            try {
                SecurityContextHolder.getContext().setAuthentication(
                        new TestingAuthenticationToken("user-A", "n/a", "ROLE_USER")
                );
                CreateExpenseRequest expenseRequest = new CreateExpenseRequest();
                expenseRequest.setPayerUserId("user-A");
                expenseRequest.setDescription("Hostel electricity");
                expenseRequest.setAmountMinor(8000L);
                expenseRequest.setCurrency("INR");
                expenseRequest.setSplitType("EQUAL");
                expenseRequest.setShares(List.of(share("user-A"), share("user-B")));

                ExpenseResponse createdExpense =
                        expenseService.createExpense(groupId, expenseRequest, expenseIdempotencyKey);
                expenseId = createdExpense.getId();

                SecurityContextHolder.getContext().setAuthentication(
                        new TestingAuthenticationToken("user-B", "n/a", "ROLE_USER")
                );
                SettlementRequest settlementRequest = new SettlementRequest();
                settlementRequest.setFromUserId("user-B");
                settlementRequest.setToUserId("user-A");
                settlementRequest.setAmountMinor(4000L);
                settlementRequest.setCurrency("INR");

                SettlementResponse createdSettlement =
                        settlementService.createSettlement(groupId, settlementRequest, settlementIdempotencyKey);
                settlementId = createdSettlement.getId();
            } finally {
                SecurityContextHolder.clearContext();
                MDC.clear();
            }

            outboxPublisherService.publishPendingEvents();

            List<ConsumerRecord<String, String>> collected = new ArrayList<>();
            long deadline = System.currentTimeMillis() + 10_000L;
            while (collected.size() < 2 && System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> records =
                        KafkaTestUtils.getRecords(consumer, Duration.ofSeconds(2));
                records.forEach(collected::add);
            }

            assertEquals(2, collected.size());

            UUID finalExpenseId = expenseId;
            ConsumerRecord<String, String> expenseRecord = collected.stream()
                    .filter(r -> "circleup.expense.events.v1".equals(r.topic())
                            && finalExpenseId.toString().equals(r.key()))
                    .findFirst()
                    .orElseThrow();

            UUID finalSettlementId = settlementId;
            ConsumerRecord<String, String> settlementRecord = collected.stream()
                    .filter(r -> "circleup.settlement.events.v1".equals(r.topic())
                            && finalSettlementId.toString().equals(r.key()))
                    .findFirst()
                    .orElseThrow();

            JsonNode expenseEnvelope = objectMapper.readTree(expenseRecord.value());
            assertEquals("EXPENSE_CREATED", expenseEnvelope.get("eventType").asText());
            assertEquals(1, expenseEnvelope.get("schemaVersion").asInt());
            assertEquals("expense-service", expenseEnvelope.get("producer").asText());
            assertEquals(expenseId.toString(), expenseEnvelope.get("aggregateId").asText());
            assertEquals(correlationId, expenseEnvelope.get("correlationId").asText());
            assertNotNull(expenseEnvelope.get("eventId").asText());
            assertNotNull(expenseEnvelope.get("occurredAt").asText());
            assertTrue(expenseEnvelope.get("payload").isObject());
            assertEquals(8000L, expenseEnvelope.get("payload").get("amountMinor").asLong());

            JsonNode settlementEnvelope = objectMapper.readTree(settlementRecord.value());
            assertEquals("SETTLEMENT_RECORDED", settlementEnvelope.get("eventType").asText());
            assertEquals(1, settlementEnvelope.get("schemaVersion").asInt());
            assertEquals("expense-service", settlementEnvelope.get("producer").asText());
            assertEquals(settlementId.toString(), settlementEnvelope.get("aggregateId").asText());
            assertEquals(correlationId, settlementEnvelope.get("correlationId").asText());
            assertTrue(settlementEnvelope.get("payload").isObject());
            assertEquals(4000L, settlementEnvelope.get("payload").get("amountMinor").asLong());

            // Verify outbox rows are marked published and unlocked in PostgreSQL.
            List<OutboxEvent> allOutbox = outboxEventRepository.findAll();
            OutboxEvent expenseOutbox = allOutbox.stream()
                    .filter(e -> finalExpenseId.equals(e.getAggregateId()))
                    .findFirst()
                    .orElseThrow();
            OutboxEvent settlementOutbox = allOutbox.stream()
                    .filter(e -> finalSettlementId.equals(e.getAggregateId()))
                    .findFirst()
                    .orElseThrow();

            assertNotNull(expenseOutbox.getPublishedAt());
            assertNull(expenseOutbox.getLockedUntil());
            assertEquals(correlationId, expenseOutbox.getCorrelationId());

            assertNotNull(settlementOutbox.getPublishedAt());
            assertNull(settlementOutbox.getLockedUntil());
            assertEquals(correlationId, settlementOutbox.getCorrelationId());
        } finally {
            if (expenseId != null) {
                UUID cleanupExpenseId = expenseId;
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findAll().stream()
                                .filter(e -> e.getAggregateId().equals(cleanupExpenseId))
                                .toList()
                );
                List<ExpenseAuditLog> logs = auditLogRepository.findByTargetIdOrderByCreatedAtDesc(expenseId);
                auditLogRepository.deleteAll(logs);
                participantRepository.deleteAll(participantRepository.findByExpenseId(expenseId));
                shareRepository.deleteAll(shareRepository.findByExpenseId(expenseId));
                idempotencyRecordRepository
                        .findByIdempotencyKeyAndEndpoint(expenseIdempotencyKey, IdempotencyService.expenseScope(groupId))
                        .ifPresent(idempotencyRecordRepository::delete);
                expenseRepository.deleteById(expenseId);
            }
            if (settlementId != null) {
                UUID cleanupSettlementId = settlementId;
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findAll().stream()
                                .filter(e -> e.getAggregateId().equals(cleanupSettlementId))
                                .toList()
                );
                List<ExpenseAuditLog> logs = auditLogRepository.findByTargetIdOrderByCreatedAtDesc(settlementId);
                auditLogRepository.deleteAll(logs);
                idempotencyRecordRepository
                        .findByIdempotencyKeyAndEndpoint(settlementIdempotencyKey, IdempotencyService.settlementScope(groupId))
                        .ifPresent(idempotencyRecordRepository::delete);
                settlementRepository.deleteById(settlementId);
            }
        }
    }

    private ExpenseShareRequest share(String userId) {
        ExpenseShareRequest request = new ExpenseShareRequest();
        request.setUserId(userId);
        return request;
    }
}
