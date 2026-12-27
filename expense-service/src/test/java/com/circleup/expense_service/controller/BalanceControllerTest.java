package com.circleup.expense_service.controller;

import com.circleup.expense_service.config.SecurityConfig;
import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.SettlementSuggestionResponse;
import com.circleup.expense_service.exception.ExternalServiceUnavailableException;
import com.circleup.expense_service.exception.GlobalExceptionHandler;
import com.circleup.expense_service.service.BalanceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(BalanceController.class)
@Import({GlobalExceptionHandler.class, SecurityConfig.class})
class BalanceControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private BalanceService balanceService;

    @Test
    void shouldReturnUnauthorizedWhenMissingJwtAndReturnBalancesWhenAuthorized() throws Exception {
        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        when(balanceService.calculateGroupBalances("group-1"))
                .thenReturn(List.of(new BalanceResponse("user-1", "INR", 5000L)));
        when(balanceService.simplifyGroupDebts("group-1"))
                .thenReturn(List.of(new SettlementSuggestionResponse("user-2", "user-1", "INR", 5000L)));

        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].userId").value("user-1"))
                .andExpect(jsonPath("$[0].netBalanceMinor").value(5000));

        mockMvc.perform(get("/api/v1/groups/{groupId}/settlement-suggestions", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fromUserId").value("user-2"))
                .andExpect(jsonPath("$[0].amountMinor").value(5000));
    }

    @Test
    void shouldReturnForbiddenAndServiceUnavailableFromGroupBoundary() throws Exception {
        when(balanceService.calculateGroupBalances("group-other"))
                .thenThrow(new AccessDeniedException("User is not a member of this group"));

        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-other")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));

        when(balanceService.simplifyGroupDebts("group-down"))
                .thenThrow(new ExternalServiceUnavailableException("Group validation service is unavailable"));

        mockMvc.perform(get("/api/v1/groups/{groupId}/settlement-suggestions", "group-down")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.message").value("Group validation service is unavailable"));
    }
}
