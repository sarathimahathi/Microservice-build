package com.circleup.expense_service.controller;

import com.circleup.expense_service.config.SecurityConfig;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.exception.GlobalExceptionHandler;
import com.circleup.expense_service.exception.IdempotencyConflictException;
import com.circleup.expense_service.service.IdempotencyService;
import com.circleup.expense_service.service.SettlementService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SettlementController.class)
@Import({GlobalExceptionHandler.class, SecurityConfig.class})
class SettlementControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SettlementService settlementService;

    @Test
    void shouldCreateSettlementAndRejectInvalidSettlementDto() throws Exception {
        UUID settlementId = UUID.randomUUID();
        SettlementResponse response = new SettlementResponse(
                settlementId,
                "group-1",
                "user-2",
                "user-1",
                5000L,
                "INR",
                "RECORDED",
                Instant.now()
        );

        when(settlementService.createSettlementWithStatus(eq("group-1"), any(), eq("idem-settle-1")))
                .thenReturn(new IdempotencyService.IdempotencyResult<>(201, response));

        String validPayload = """
                {
                  "fromUserId": "user-2",
                  "toUserId": "user-1",
                  "amountMinor": 5000,
                  "currency": "INR"
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-2")))
                        .header("Idempotency-Key", "idem-settle-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(settlementId.toString()));

        String invalidPayload = """
                {
                  "fromUserId": "",
                  "toUserId": "user-1",
                  "amountMinor": 0,
                  "currency": "12A"
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-2")))
                        .header("Idempotency-Key", "idem-settle-invalid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.fieldErrors.fromUserId").exists());
    }

    @Test
    void shouldReturnUnauthorizedWhenSettlementUnauthenticatedAndForbiddenWhenDenied() throws Exception {
        String payload = """
                {
                  "fromUserId": "user-2",
                  "toUserId": "user-1",
                  "amountMinor": 5000,
                  "currency": "INR"
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements", "group-1")
                        .header("Idempotency-Key", "idem-unauth")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        when(settlementService.createSettlementWithStatus(eq("group-1"), any(), eq("idem-forbidden")))
                .thenThrow(new AccessDeniedException("Authenticated user must match settlement sender"));

        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-3")))
                        .header("Idempotency-Key", "idem-forbidden")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void shouldReturnBadRequestWhenSettlementIdempotencyKeyMissing() throws Exception {
        String payload = """
                {
                  "fromUserId": "user-2",
                  "toUserId": "user-1",
                  "amountMinor": 5000,
                  "currency": "INR"
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-2")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Required request header 'Idempotency-Key' is missing"));
    }

    @Test
    void shouldReturnConflictWhenSettlementIdempotencyKeyConflicts() throws Exception {
        when(settlementService.createSettlementWithStatus(eq("group-1"), any(), eq("idem-settle-conflict")))
                .thenThrow(new IdempotencyConflictException(
                        "Idempotency-Key was already used with a different request payload"));

        String payload = """
                {
                  "fromUserId": "user-2",
                  "toUserId": "user-1",
                  "amountMinor": 5000,
                  "currency": "INR"
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-2")))
                        .header("Idempotency-Key", "idem-settle-conflict")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void shouldCancelSettlement() throws Exception {
        UUID settlementId = UUID.randomUUID();
        SettlementResponse response = new SettlementResponse(
                settlementId,
                "group-1",
                "user-2",
                "user-1",
                5000L,
                "INR",
                "CANCELLED",
                Instant.now()
        );

        when(settlementService.cancelSettlement(settlementId)).thenReturn(response);

        mockMvc.perform(post("/api/v1/settlements/{settlementId}/cancel", settlementId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-2"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(settlementId.toString()))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void shouldReturnConflictOnRepeatedSettlementCancellation() throws Exception {
        UUID settlementId = UUID.randomUUID();
        when(settlementService.cancelSettlement(settlementId))
                .thenThrow(new IllegalStateException("Settlement is already cancelled"));

        mockMvc.perform(post("/api/v1/settlements/{settlementId}/cancel", settlementId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-2"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("Settlement is already cancelled"));
    }

    @Test
    void shouldReturnNotFoundWhenSettlementMissing() throws Exception {
        UUID settlementId = UUID.randomUUID();
        when(settlementService.cancelSettlement(settlementId))
                .thenThrow(new NoSuchElementException("Settlement not found"));

        mockMvc.perform(post("/api/v1/settlements/{settlementId}/cancel", settlementId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-2"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }
}
