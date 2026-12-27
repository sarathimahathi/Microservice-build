package com.circleup.expense_service.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SecurityAndGroupIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldFailClosedWhenUnauthenticatedInvalidTokenOrSwaggerDisabled() throws Exception {
        // Health endpoints remain accessible without authentication.
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        // Actuator info endpoint is not permitted unauthenticated.
        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isUnauthorized());

        // Non-admin authenticated callers cannot access /actuator/info (403 Forbidden).
        mockMvc.perform(get("/actuator/info")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1").claim("scope", "expense.read"))))
                .andExpect(status().isForbidden());

        // API endpoints reject unauthenticated calls with 401.
        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Authentication is required"));

        // Arbitrary bearer tokens are rejected by fail-closed JwtDecoder.
        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1")
                        .header("Authorization", "Bearer forged.jwt.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Swagger docs fail closed by default when circleup.security.permit-swagger=false.
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldFailClosedWith503WhenGroupServiceIsUnconfiguredEvenWithValidPrincipal() throws Exception {
        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.message").value("Group validation service is unavailable"));

        String payload = """
                {
                  "payerUserId": "user-1",
                  "description": "Dinner",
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
                        .header("Idempotency-Key", "sec-fail-closed-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));
    }
}
