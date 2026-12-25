package com.circleup.media_service.controller;

import com.circleup.media_service.config.SecurityConfig;
import com.circleup.media_service.config.WebMvcConfig;
import com.circleup.media_service.dto.StorageUsageResponse;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GlobalExceptionHandler;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ServletActorAuthenticationResolver;
import com.circleup.media_service.service.StorageQuotaService;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = StorageUsageController.class)
@Import({
    SecurityConfig.class,
    GlobalExceptionHandler.class,
    ServletActorAuthenticationResolver.class,
    ActorAuthenticationInterceptor.class,
    WebMvcConfig.class
})
class StorageUsageControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private StorageQuotaService storageQuotaService;

    @Test
    void returnsStorageUsageForAuthorizedReader() throws Exception {
        Instant now = Instant.parse("2026-12-24T13:00:00Z");
        when(storageQuotaService.getGroupStorageUsage("group-1", "actor-1"))
                .thenReturn(new StorageUsageResponse(
                        "group-1", 10_000L, 2_000L, 1_000L, 7_000L, 20.0, 3, now
                ));

        mockMvc.perform(get("/api/v1/groups/group-1/storage-usage")
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.groupId").value("group-1"))
                .andExpect(jsonPath("$.quotaLimitBytes").value(10000))
                .andExpect(jsonPath("$.usedBytes").value(2000))
                .andExpect(jsonPath("$.reservedBytes").value(1000))
                .andExpect(jsonPath("$.availableBytes").value(7000))
                .andExpect(jsonPath("$.usedPercentage").value(20.0))
                .andExpect(jsonPath("$.assetCount").value(3))
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.version").doesNotExist());
    }

    @Test
    void rejectsUnauthenticatedForbiddenAndUnavailableAuthorization() throws Exception {
        mockMvc.perform(get("/api/v1/groups/group-1/storage-usage")
                        .header("X-User-Id", "spoofed"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(storageQuotaService);

        when(storageQuotaService.getGroupStorageUsage("group-1", "outsider"))
                .thenThrow(new GroupAccessDeniedException("Forbidden"));
        mockMvc.perform(get("/api/v1/groups/group-1/storage-usage")
                        .with(jwt().jwt(token -> token.subject("outsider"))))
                .andExpect(status().isForbidden());

        when(storageQuotaService.getGroupStorageUsage("group-1", "actor-1"))
                .thenThrow(new AuthorizationServiceException("Unavailable"));
        mockMvc.perform(get("/api/v1/groups/group-1/storage-usage")
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isServiceUnavailable());
    }
}
