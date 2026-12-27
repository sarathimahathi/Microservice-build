package com.circleup.admin_service.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.circleup.admin_service.PostgresTestcontainersConfig;
import com.circleup.admin_service.TestJwtSupportConfig;
import com.circleup.admin_service.TestJwtSupportConfig.TestJwtTokenFactory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import({
        PostgresTestcontainersConfig.class,
        TestJwtSupportConfig.class,
        TestSecurityProbeController.class
})
@TestPropertySource(properties = {
        "circleup.security.jwt.user-id-claim=user_id",
        "circleup.security.jwt.roles-claim=roles",
        "circleup.security.jwt.role-prefix=ROLE_",
        "circleup.security.jwt.expected-audience=circleup-admin"
})
class SecurityClaimMappingIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestJwtTokenFactory tokenFactory;

    @Test
    void enforcesRoleBoundariesForUserModeratorAndAdmin() throws Exception {
        String userToken = tokenFactory.createTokenWithAudience(
                "sub-ignored",
                List.of("circleup-admin"),
                Map.of("user_id", "usr-1", "roles", List.of("USER"))
        );

        mockMvc.perform(get("/api/v1/reports/probe")
                        .header("Authorization", "Bearer " + userToken)
                        .header("X-User-Id", "spoofed-admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("usr-1"));

        mockMvc.perform(get("/api/v1/admin/probe")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        String moderatorToken = tokenFactory.createTokenWithAudience(
                "sub-mod",
                List.of("circleup-admin"),
                Map.of("user_id", "mod-7", "roles", "MODERATOR")
        );

        mockMvc.perform(get("/api/v1/admin/probe")
                        .header("Authorization", "Bearer " + moderatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("mod-7"));

        mockMvc.perform(get("/api/v1/admin/audit-logs/probe")
                        .header("Authorization", "Bearer " + moderatorToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        String adminToken = tokenFactory.createTokenWithAudience(
                "sub-admin",
                List.of("circleup-admin"),
                Map.of("user_id", "adm-1", "roles", List.of("ROLE_ADMIN"))
        );

        mockMvc.perform(get("/api/v1/admin/probe")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("adm-1"));

        mockMvc.perform(get("/api/v1/admin/audit-logs/probe")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("adm-1"));

        String circleMemberToken = tokenFactory.createTokenWithAudience(
                "sub-member",
                List.of("circleup-admin"),
                Map.of("user_id", "mem-1", "roles", List.of("circle-member"))
        );

        mockMvc.perform(get("/api/v1/admin/probe")
                        .header("Authorization", "Bearer " + circleMemberToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        String circleAdminToken = tokenFactory.createTokenWithAudience(
                "sub-circle-admin",
                List.of("circleup-admin"),
                Map.of("user_id", "cadm-1", "roles", List.of("circle-member", "circle-admin"))
        );

        mockMvc.perform(get("/api/v1/admin/probe")
                        .header("Authorization", "Bearer " + circleAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("cadm-1"));

        mockMvc.perform(get("/api/v1/admin/audit-logs/probe")
                        .header("Authorization", "Bearer " + circleAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("cadm-1"));
    }

    @Test
    void rejectsTokensWithWrongAudienceOrMissingConfiguredUserIdClaim() throws Exception {
        String wrongAudience = tokenFactory.createTokenWithAudience(
                "sub-1",
                List.of("other-service"),
                Map.of("user_id", "adm-1", "roles", List.of("ADMIN"))
        );

        mockMvc.perform(get("/api/v1/admin/probe")
                        .header("Authorization", "Bearer " + wrongAudience))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

        String missingUserId = tokenFactory.createTokenWithAudience(
                "sub-1",
                List.of("circleup-admin"),
                Map.of("roles", List.of("ADMIN"))
        );

        mockMvc.perform(get("/api/v1/admin/probe")
                        .header("Authorization", "Bearer " + missingUserId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }
}
