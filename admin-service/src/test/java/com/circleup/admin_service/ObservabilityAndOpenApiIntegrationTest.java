package com.circleup.admin_service;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
@Import({PostgresTestcontainersConfig.class, TestJwtSupportConfig.class})
@TestPropertySource(properties = {
        "circleup.security.jwt.roles-claim=roles",
        "circleup.security.jwt.role-prefix=ROLE_"
})
class ObservabilityAndOpenApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestJwtTokenFactory tokenFactory;

    @Test
    void exposesSanitizedHealthProbesPubliclyWithoutDatabaseOrSecretDetails() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist())
                .andExpect(content().string(not(containsString("jdbc:postgresql"))));

        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void restrictsActuatorInfoToAdminAndKeepsOtherActuatorEndpointsUnexposed() throws Exception {
        String userToken = tokenFactory.createToken("usr-1", Map.of("roles", List.of("USER")));
        String modToken = tokenFactory.createToken("mod-1", Map.of("roles", List.of("MODERATOR")));
        String adminToken = tokenFactory.createToken("adm-1", Map.of("roles", List.of("ADMIN")));

        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/actuator/info").header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/actuator/info").header("Authorization", "Bearer " + modToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/actuator/info").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.app.name").value("admin-service"))
                .andExpect(jsonPath("$.env").doesNotExist());

        mockMvc.perform(get("/actuator/env").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/actuator/beans").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void restrictsOpenApiAndSwaggerByDefaultAndGeneratesFullApiSpecForAdmins() throws Exception {
        String userToken = tokenFactory.createToken("usr-1", Map.of("roles", List.of("USER")));
        String adminToken = tokenFactory.createToken("adm-1", Map.of("roles", List.of("ADMIN")));

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("CircleUp Admin & Moderation Service API"))
                .andExpect(jsonPath("$.info.version").value("v1"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.type").value("http"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.paths['/api/v1/reports'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/reports'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/reports/pending'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/reports/{reportId}'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/reports/{reportId}/status'].patch").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/reports/{reportId}/decisions'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/reports/{reportId}/history'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/audit-logs'].get").exists());

        mockMvc.perform(get("/swagger-ui/index.html").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }
}
