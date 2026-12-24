package com.circleup.admin_service;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
        "circleup.security.openapi.public-access=true",
        "circleup.security.jwt.roles-claim=roles",
        "circleup.security.jwt.role-prefix=ROLE_"
})
class OpenApiDevAccessIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestJwtTokenFactory tokenFactory;

    @Test
    void allowsDocsWhenExplicitlyEnabledWithoutWeakeningAdminOrActuatorSecurity() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("CircleUp Admin & Moderation Service API"));

        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/admin/reports"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isUnauthorized());

        String userToken = tokenFactory.createToken("usr-1", Map.of("roles", List.of("USER")));
        mockMvc.perform(get("/api/v1/admin/reports").header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());
    }
}
