package com.circleup.expense_service.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "management.endpoint.health.show-details=always",
        "circleup.security.permit-swagger=true"
})
@AutoConfigureMockMvc
class OpenApiAndActuatorIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void shouldExposeOpenApiSpecWithAll11EndpointsHeadersAndErrorSchema() throws Exception {
        MvcResult result = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode spec = objectMapper.readTree(result.getResponse().getContentAsString());

        assertEquals("CircleUp Expense Service API", spec.path("info").path("title").asText());
        assertEquals("v1", spec.path("info").path("version").asText());

        JsonNode paths = spec.path("paths");
        List<String> expectedPaths = List.of(
                "/api/v1/groups/{groupId}/expenses",
                "/api/v1/expenses/{expenseId}",
                "/api/v1/expenses/{expenseId}/cancel",
                "/api/v1/expenses/{expenseId}/adjustments",
                "/api/v1/groups/{groupId}/settlements",
                "/api/v1/settlements/{settlementId}/cancel",
                "/api/v1/groups/{groupId}/balances",
                "/api/v1/groups/{groupId}/settlement-suggestions"
        );

        for (String expectedPath : expectedPaths) {
            assertTrue(paths.has(expectedPath), "Missing OpenAPI path: " + expectedPath);
        }

        // Verify all 11 HTTP operations exist.
        assertTrue(paths.path("/api/v1/groups/{groupId}/expenses").has("post"));
        assertTrue(paths.path("/api/v1/groups/{groupId}/expenses").has("get"));
        assertTrue(paths.path("/api/v1/expenses/{expenseId}").has("get"));
        assertTrue(paths.path("/api/v1/expenses/{expenseId}/cancel").has("post"));
        assertTrue(paths.path("/api/v1/expenses/{expenseId}/adjustments").has("post"));
        assertTrue(paths.path("/api/v1/expenses/{expenseId}/adjustments").has("get"));
        assertTrue(paths.path("/api/v1/groups/{groupId}/settlements").has("post"));
        assertTrue(paths.path("/api/v1/groups/{groupId}/settlements").has("get"));
        assertTrue(paths.path("/api/v1/settlements/{settlementId}/cancel").has("post"));
        assertTrue(paths.path("/api/v1/groups/{groupId}/balances").has("get"));
        assertTrue(paths.path("/api/v1/groups/{groupId}/settlement-suggestions").has("get"));

        assertHasHeaderParameter(
                paths.path("/api/v1/groups/{groupId}/expenses").path("post").path("parameters"),
                "Idempotency-Key",
                true
        );
        assertHasHeaderParameter(
                paths.path("/api/v1/groups/{groupId}/settlements").path("post").path("parameters"),
                "Idempotency-Key",
                true
        );
        assertHasHeaderParameter(
                paths.path("/api/v1/groups/{groupId}/expenses").path("post").path("parameters"),
                "X-Correlation-Id",
                false
        );

        JsonNode schemas = spec.path("components").path("schemas");
        assertTrue(schemas.has("ApiErrorResponse"));
        assertTrue(schemas.has("CreateExpenseRequest"));
        assertTrue(schemas.has("ExpenseResponse"));
        assertTrue(schemas.has("CreateExpenseAdjustmentRequest"));
        assertTrue(schemas.has("ExpenseAdjustmentResponse"));
        assertTrue(schemas.has("SettlementRequest"));
        assertTrue(schemas.has("SettlementResponse"));
        assertTrue(schemas.has("BalanceResponse"));
        assertTrue(schemas.has("SettlementSuggestionResponse"));
    }

    @Test
    void shouldExposeSwaggerUiEndpoints() throws Exception {
        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void shouldExposeIndependentLivenessAndDatabaseAwareReadinessProbes() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        MvcResult livenessResult = mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andReturn();

        JsonNode liveness = objectMapper.readTree(livenessResult.getResponse().getContentAsString());
        assertTrue(liveness.path("components").has("livenessState"));
        assertFalse(liveness.path("components").has("db"),
                "Liveness probe must not depend on PostgreSQL");
        assertFalse(liveness.path("components").has("kafka"),
                "Liveness probe must not depend on Kafka");

        MvcResult readinessResult = mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andReturn();

        JsonNode readiness = objectMapper.readTree(readinessResult.getResponse().getContentAsString());
        assertTrue(readiness.path("components").has("readinessState"));
        assertTrue(readiness.path("components").has("db"),
                "Readiness probe must check PostgreSQL database connectivity");
        assertEquals("UP", readiness.path("components").path("db").path("status").asText());
        assertFalse(readiness.path("components").has("kafka"),
                "Readiness probe must not require Kafka when publisher is disabled");
    }

    private void assertHasHeaderParameter(
            JsonNode parameters,
            String name,
            boolean expectedRequired) {

        boolean found = false;
        for (JsonNode param : parameters) {
            if ("header".equals(param.path("in").asText())
                    && name.equals(param.path("name").asText())) {
                assertEquals(expectedRequired, param.path("required").asBoolean());
                found = true;
                break;
            }
        }
        assertTrue(found, "Expected header parameter: " + name);
    }
}
