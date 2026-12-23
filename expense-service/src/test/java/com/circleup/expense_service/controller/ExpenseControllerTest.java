package com.circleup.expense_service.controller;

import com.circleup.expense_service.dto.ExpenseAdjustmentResponse;
import com.circleup.expense_service.dto.ExpenseAdjustmentShareResponse;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.exception.GlobalExceptionHandler;
import com.circleup.expense_service.service.ExpenseService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ExpenseController.class)
@Import(GlobalExceptionHandler.class)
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

        mockMvc.perform(post("/api/v1/expenses/{expenseId}/cancel", expenseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(expenseId.toString()))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void shouldReturnConflictWhenExpenseAlreadyCancelled() throws Exception {
        UUID expenseId = UUID.randomUUID();
        when(expenseService.cancelExpense(expenseId))
                .thenThrow(new IllegalStateException("Expense is already cancelled"));

        mockMvc.perform(post("/api/v1/expenses/{expenseId}/cancel", expenseId))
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
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(adjustmentId.toString()))
                .andExpect(jsonPath("$.amountDeltaMinor").value(1000))
                .andExpect(jsonPath("$.shares.length()").value(2));

        mockMvc.perform(get("/api/v1/expenses/{expenseId}/adjustments", expenseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].reason").value("Tip added"));
    }

    @Test
    void shouldReturnBadRequestOnInvalidAdjustment() throws Exception {
        UUID expenseId = UUID.randomUUID();
        when(expenseService.createAdjustment(eq(expenseId), any()))
                .thenThrow(new IllegalArgumentException("Adjustment amount must be non-zero"));

        mockMvc.perform(post("/api/v1/expenses/{expenseId}/adjustments", expenseId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"No change\",\"createdBy\":\"user-1\",\"amountDeltaMinor\":0,\"shares\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Adjustment amount must be non-zero"));
    }

    @Test
    void shouldReturnNotFoundWhenExpenseDoesNotExist() throws Exception {
        UUID expenseId = UUID.randomUUID();
        when(expenseService.getAdjustmentsByExpense(expenseId))
                .thenThrow(new NoSuchElementException("Expense not found"));

        mockMvc.perform(get("/api/v1/expenses/{expenseId}/adjustments", expenseId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }
}
