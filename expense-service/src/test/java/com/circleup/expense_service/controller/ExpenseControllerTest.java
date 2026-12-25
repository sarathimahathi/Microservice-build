package com.circleup.expense_service.controller;

import com.circleup.expense_service.config.SecurityConfig;
import com.circleup.expense_service.dto.ExpenseAdjustmentResponse;
import com.circleup.expense_service.dto.ExpenseAdjustmentShareResponse;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.exception.GlobalExceptionHandler;
import com.circleup.expense_service.exception.IdempotencyConflictException;
import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.service.IdempotencyService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ExpenseController.class)
@Import({GlobalExceptionHandler.class, SecurityConfig.class})
class ExpenseControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ExpenseService expenseService;

    @Test
    void shouldCancelExpenseAndReturnUpdatedStatus() throws Exception {
        UUID expenseId = UUID.randomUUID();
        ExpenseResponse response = new ExpenseResponse(
                expenseId,
                "group-1",
                "user-1",
                "Dinner",
                10000L,
                10000L,
                "INR",
                "CANCELLED",
                Instant.now()
        );

        when(expenseService.cancelExpense(expenseId)).thenReturn(response);

        mockMvc.perform(post("/api/v1/expenses/{expenseId}/cancel", expenseId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(expenseId.toString()))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void shouldReturnUnauthorizedWhenExpenseRequestHasNoAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/groups/{groupId}/expenses", "group-1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Authentication is required"));
    }

    @Test
    void shouldReturnConflictWhenExpenseAlreadyCancelled() throws Exception {
        UUID expenseId = UUID.randomUUID();
        when(expenseService.cancelExpense(expenseId))
                .thenThrow(new IllegalStateException("Expense is already cancelled"));

        mockMvc.perform(post("/api/v1/expenses/{expenseId}/cancel", expenseId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-1"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("Expense is already cancelled"));
    }

    @Test
    void shouldCreateAndGetExpenseAdjustments() throws Exception {
        UUID expenseId = UUID.randomUUID();
        UUID adjustmentId = UUID.randomUUID();

        ExpenseAdjustmentResponse response = new ExpenseAdjustmentResponse(
                adjustmentId,
                expenseId,
                "Tip added",
                1000L,
                "user-1",
                Instant.now(),
                List.of(
                        new ExpenseAdjustmentShareResponse("user-1", 500L),
                        new ExpenseAdjustmentShareResponse("user-2", 500L)
                )
        );

        when(expenseService.createAdjustment(eq(expenseId), any())).thenReturn(response);
        when(expenseService.getAdjustmentsByExpense(expenseId)).thenReturn(List.of(response));

        String payload = """
                {
                  "reason": "Tip added",
                  "createdBy": "user-1",
                  "amountDeltaMinor": 1000,
                  "shares": [
                    { "userId": "user-1", "shareDeltaMinor": 500 },
                    { "userId": "user-2", "shareDeltaMinor": 500 }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/expenses/{expenseId}/adjustments", expenseId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(adjustmentId.toString()))
                .andExpect(jsonPath("$.amountDeltaMinor").value(1000))
                .andExpect(jsonPath("$.shares.length()").value(2));

        mockMvc.perform(get("/api/v1/expenses/{expenseId}/adjustments", expenseId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].reason").value("Tip added"));
    }

    @Test
    void shouldCreateEqualAndPercentageExpensesWithoutShareMinor() throws Exception {
        UUID expenseId = UUID.randomUUID();
        ExpenseResponse response = new ExpenseResponse(
                expenseId,
                "group-1",
                "user-1",
                "Lunch",
                1000L,
                1000L,
                "INR",
                "ACTIVE",
                Instant.now()
        );

        when(expenseService.createExpenseWithStatus(eq("group-1"), any(), eq("idem-equal-1")))
                .thenReturn(new IdempotencyService.IdempotencyResult<>(201, response));
        when(expenseService.createExpenseWithStatus(eq("group-1"), any(), eq("idem-pct-1")))
                .thenReturn(new IdempotencyService.IdempotencyResult<>(201, response));

        String equalPayload = """
                {
                  "payerUserId": "user-1",
                  "description": "Lunch",
                  "amountMinor": 1000,
                  "currency": "INR",
                  "splitType": "EQUAL",
                  "shares": [
                    { "userId": "user-1" },
                    { "userId": "user-2" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .header("Idempotency-Key", "idem-equal-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(equalPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(expenseId.toString()));

        String percentagePayload = """
                {
                  "payerUserId": "user-1",
                  "description": "Lunch",
                  "amountMinor": 1000,
                  "currency": "INR",
                  "splitType": "PERCENTAGE",
                  "shares": [
                    { "userId": "user-1", "percentageBasisPoints": 5000 },
                    { "userId": "user-2", "percentageBasisPoints": 5000 }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .header("Idempotency-Key", "idem-pct-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(percentagePayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(expenseId.toString()));
    }

    @Test
    void shouldRejectInvalidCreateExpenseDtoViaBeanValidation() throws Exception {
        String invalidPayload = """
                {
                  "payerUserId": "user-1",
                  "description": "",
                  "amountMinor": -10,
                  "currency": "IN",
                  "splitType": "PERCENTAGE",
                  "shares": [
                    { "userId": "user-1", "percentageBasisPoints": 15000 }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .header("Idempotency-Key", "idem-invalid-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Request validation failed"))
                .andExpect(jsonPath("$.fieldErrors.description").exists());
    }

    @Test
    void shouldReturnBadRequestWhenIdempotencyKeyHeaderIsMissing() throws Exception {
        String payload = """
                {
                  "payerUserId": "user-1",
                  "description": "Lunch",
                  "amountMinor": 1000,
                  "currency": "INR",
                  "splitType": "EQUAL",
                  "shares": [
                    { "userId": "user-1" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Required request header 'Idempotency-Key' is missing"));
    }

    @Test
    void shouldReturnConflictOnIdempotencyConflictException() throws Exception {
        when(expenseService.createExpenseWithStatus(eq("group-1"), any(), eq("idem-conflict-1")))
                .thenThrow(new IdempotencyConflictException(
                        "Idempotency-Key was already used with a different request payload"));

        String payload = """
                {
                  "payerUserId": "user-1",
                  "description": "Lunch",
                  "amountMinor": 1000,
                  "currency": "INR",
                  "splitType": "EQUAL",
                  "shares": [
                    { "userId": "user-1" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .header("Idempotency-Key", "idem-conflict-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("Idempotency-Key was already used with a different request payload"));
    }

    @Test
    void shouldHonorPersistedStatusCodeWhenReplayingStoredResponse() throws Exception {
        UUID expenseId = UUID.randomUUID();
        ExpenseResponse response = new ExpenseResponse(
                expenseId,
                "group-1",
                "user-1",
                "Lunch",
                1000L,
                1000L,
                "INR",
                "ACTIVE",
                Instant.now()
        );

        when(expenseService.createExpenseWithStatus(eq("group-1"), any(), eq("idem-replay-status")))
                .thenReturn(new IdempotencyService.IdempotencyResult<>(200, response));

        String payload = """
                {
                  "payerUserId": "user-1",
                  "description": "Lunch",
                  "amountMinor": 1000,
                  "currency": "INR",
                  "splitType": "EQUAL",
                  "shares": [
                    { "userId": "user-1" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .header("Idempotency-Key", "idem-replay-status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(expenseId.toString()));
    }

    @Test
    void shouldReturnSafeErrorResponsesForMalformedJsonInvalidUuidAndUnexpectedError() throws Exception {
        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .header("Idempotency-Key", "idem-malformed-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Malformed JSON request body"));

        mockMvc.perform(get("/api/v1/expenses/{expenseId}", "not-a-uuid")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Invalid value for parameter 'expenseId'"));

        when(expenseService.getExpensesByGroup("group-err"))
                .thenThrow(new RuntimeException("SELECT * FROM secret_table failed"));

        mockMvc.perform(get("/api/v1/groups/{groupId}/expenses", "group-err")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1"))))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.message").value("An unexpected internal error occurred"));
    }

    @Test
    void shouldReturnBadRequestOnInvalidAdjustment() throws Exception {
        UUID expenseId = UUID.randomUUID();
        when(expenseService.createAdjustment(eq(expenseId), any()))
                .thenThrow(new IllegalArgumentException("Adjustment amount must be non-zero"));

        mockMvc.perform(post("/api/v1/expenses/{expenseId}/adjustments", expenseId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"No change\",\"createdBy\":\"user-1\",\"amountDeltaMinor\":0,\"shares\":[{\"userId\":\"user-1\",\"shareDeltaMinor\":0}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Adjustment amount must be non-zero"));
    }

    @Test
    void shouldRejectEmptySharesOnCreateAdjustmentViaBeanValidation() throws Exception {
        UUID expenseId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/expenses/{expenseId}/adjustments", expenseId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"No change\",\"createdBy\":\"user-1\",\"amountDeltaMinor\":100,\"shares\":[]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldReturnNotFoundWhenExpenseDoesNotExist() throws Exception {
        UUID expenseId = UUID.randomUUID();
        when(expenseService.getAdjustmentsByExpense(expenseId))
                .thenThrow(new NoSuchElementException("Expense not found"));

        mockMvc.perform(get("/api/v1/expenses/{expenseId}/adjustments", expenseId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-1"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }
}
