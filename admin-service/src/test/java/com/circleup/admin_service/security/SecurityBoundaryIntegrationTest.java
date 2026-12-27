package com.circleup.admin_service.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.circleup.admin_service.PostgresTestcontainersConfig;
import com.circleup.admin_service.TestJwtSupportConfig;
import com.circleup.admin_service.TestJwtSupportConfig.TestJwtTokenFactory;
import com.circleup.admin_service.config.CorrelationIdSupport;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@Import({
        PostgresTestcontainersConfig.class,
        TestJwtSupportConfig.class,
        TestSecurityProbeController.class
})
class SecurityBoundaryIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestJwtTokenFactory tokenFactory;

    @Test
    void rejectsUnauthenticatedRequestWithSanitized401AndGeneratedCorrelationId() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/admin/probe"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists(CorrelationIdSupport.HEADER_NAME))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
                .andExpect(jsonPath("$.path").value("/api/v1/admin/probe"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty())
                .andReturn();

        String headerId = result.getResponse().getHeader(CorrelationIdSupport.HEADER_NAME);
        assertThat(UUID.fromString(headerId)).isNotNull();
    }

    @Test
    void rejectsSpoofedIdentityHeadersWhenNoValidJwtIsPresent() throws Exception {
        mockMvc.perform(get("/api/v1/admin/probe")
                        .header("X-User-Id", "admin-1")
                        .header("X-User-Roles", "ROLE_ADMIN"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void rejectsMalformedExpiredAndUntrustedJwtsWith401() throws Exception {
        String malformed = "not.a.valid.jwt";
        mockMvc.perform(get("/api/v1/reports/probe")
                        .header("Authorization", "Bearer " + malformed))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"))
                .andExpect(jsonPath("$.message", not(containsString(malformed))));

        String expired = tokenFactory.createExpiredToken("user-1", Map.of());
        mockMvc.perform(get("/api/v1/reports/probe")
                        .header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

        String untrusted = tokenFactory.createUntrustedToken("user-1", Map.of());
        mockMvc.perform(get("/api/v1/reports/probe")
                        .header("Authorization", "Bearer " + untrusted))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void deniesAdminAccessWhenRolesClaimMappingIsUnconfigured() throws Exception {
        String tokenWithUnmappedRoles = tokenFactory.createToken(
                "user-123",
                Map.of("roles", List.of("ADMIN", "MODERATOR"))
        );

        mockMvc.perform(get("/api/v1/reports/probe")
                        .header("Authorization", "Bearer " + tokenWithUnmappedRoles))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("user-123"))
                .andExpect(jsonPath("$.authorities").isEmpty());

        mockMvc.perform(get("/api/v1/admin/probe")
                        .header("Authorization", "Bearer " + tokenWithUnmappedRoles))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Forbidden"))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.path").value("/api/v1/admin/probe"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    void propagatesValidCorrelationIdAndReplacesUnsafeOrOversizedValues() throws Exception {
        String validToken = tokenFactory.createToken("user-9", Map.of());

        mockMvc.perform(get("/api/v1/reports/probe")
                        .header("Authorization", "Bearer " + validToken)
                        .header(CorrelationIdSupport.HEADER_NAME, "gw-trace_01.ok"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdSupport.HEADER_NAME, "gw-trace_01.ok"));

        String oversized = "a".repeat(80);
        MvcResult oversizedResult = mockMvc.perform(get("/api/v1/reports/probe")
                        .header("Authorization", "Bearer " + validToken)
                        .header(CorrelationIdSupport.HEADER_NAME, oversized))
                .andExpect(status().isOk())
                .andReturn();
        String regeneratedFromOversized = oversizedResult.getResponse().getHeader(CorrelationIdSupport.HEADER_NAME);
        assertThat(regeneratedFromOversized).isNotEqualTo(oversized);
        assertThat(UUID.fromString(regeneratedFromOversized)).isNotNull();

        String unsafe = "bad<script>\r\ninjection";
        MvcResult unsafeResult = mockMvc.perform(get("/api/v1/reports/probe")
                        .header("Authorization", "Bearer " + validToken)
                        .header(CorrelationIdSupport.HEADER_NAME, unsafe))
                .andExpect(status().isOk())
                .andReturn();
        String regeneratedFromUnsafe = unsafeResult.getResponse().getHeader(CorrelationIdSupport.HEADER_NAME);
        assertThat(regeneratedFromUnsafe).isNotEqualTo(unsafe);
        assertThat(UUID.fromString(regeneratedFromUnsafe)).isNotNull();
    }

    @Test
    void sanitizesUnexpectedInternalErrorsAndValidationFailuresWithoutLeakingSecrets() throws Exception {
        String validToken = tokenFactory.createToken("user-9", Map.of());

        mockMvc.perform(get("/api/v1/reports/probe-error")
                        .header("Authorization", "Bearer " + validToken)
                        .header(CorrelationIdSupport.HEADER_NAME, "err-trace-1"))
                .andExpect(status().isInternalServerError())
                .andExpect(header().string(CorrelationIdSupport.HEADER_NAME, "err-trace-1"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.correlationId").value("err-trace-1"))
                .andExpect(jsonPath("$.message", not(containsString("internal-secret-db-password-never-leak"))))
                .andExpect(jsonPath("$.message", not(containsString("IllegalStateException"))));

        mockMvc.perform(post("/api/v1/reports/probe-validation")
                        .header("Authorization", "Bearer " + validToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.value").value("value must not be blank"));
    }
}
