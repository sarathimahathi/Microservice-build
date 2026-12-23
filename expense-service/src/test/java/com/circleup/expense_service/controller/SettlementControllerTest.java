package com.circleup.expense_service.controller;

import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.exception.GlobalExceptionHandler;
import com.circleup.expense_service.service.SettlementService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SettlementController.class)
@Import(GlobalExceptionHandler.class)
class SettlementControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SettlementService settlementService;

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

        mockMvc.perform(post("/api/v1/settlements/{settlementId}/cancel", settlementId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(settlementId.toString()))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void shouldReturnConflictOnRepeatedSettlementCancellation() throws Exception {
        UUID settlementId = UUID.randomUUID();
        when(settlementService.cancelSettlement(settlementId))
                .thenThrow(new IllegalStateException("Settlement is already cancelled"));

        mockMvc.perform(post("/api/v1/settlements/{settlementId}/cancel", settlementId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("Settlement is already cancelled"));
    }

    @Test
    void shouldReturnNotFoundWhenSettlementMissing() throws Exception {
        UUID settlementId = UUID.randomUUID();
        when(settlementService.cancelSettlement(settlementId))
                .thenThrow(new NoSuchElementException("Settlement not found"));

        mockMvc.perform(post("/api/v1/settlements/{settlementId}/cancel", settlementId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }
}
