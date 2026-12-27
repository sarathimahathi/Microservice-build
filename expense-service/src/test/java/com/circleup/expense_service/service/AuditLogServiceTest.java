package com.circleup.expense_service.service;

import com.circleup.expense_service.entity.ExpenseAuditLog;
import com.circleup.expense_service.repository.ExpenseAuditLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditLogServiceTest {

    @Mock
    private ExpenseAuditLogRepository auditLogRepository;

    private AuditLogService auditLogService;

    @BeforeEach
    void setUp() {
        auditLogService = new AuditLogService(auditLogRepository, new ObjectMapper());
    }

    @Test
    void shouldSaveAuditLogWithSerializedMetadata() {
        UUID targetId = UUID.randomUUID();
        when(auditLogRepository.save(any(ExpenseAuditLog.class))).thenAnswer(inv -> inv.getArgument(0));

        ExpenseAuditLog saved = auditLogService.record(
                "user-1",
                "EXPENSE_CREATED",
                targetId,
                "Expense created",
                Map.of("groupId", "group-1", "amountMinor", 5000L)
        );

        ArgumentCaptor<ExpenseAuditLog> captor = ArgumentCaptor.forClass(ExpenseAuditLog.class);
        verify(auditLogRepository).save(captor.capture());

        assertEquals("user-1", saved.getActorUserId());
        assertEquals("EXPENSE_CREATED", saved.getAction());
        assertEquals(targetId, saved.getTargetId());
        assertEquals("Expense created", saved.getReason());
        assertNotNull(saved.getMetadata());
        assertTrue(saved.getMetadata().contains("\"groupId\":\"group-1\""));
        assertTrue(saved.getMetadata().contains("\"amountMinor\":5000"));
        assertEquals(saved, captor.getValue());
    }
}
