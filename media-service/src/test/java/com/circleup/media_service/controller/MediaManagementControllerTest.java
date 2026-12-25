package com.circleup.media_service.controller;

import com.circleup.media_service.config.SecurityConfig;
import com.circleup.media_service.config.WebMvcConfig;
import com.circleup.media_service.dto.MediaDetailResponse;
import com.circleup.media_service.dto.UpdateMediaMetadataRequest;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GlobalExceptionHandler;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ServletActorAuthenticationResolver;
import com.circleup.media_service.service.MediaManagementService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = MediaManagementController.class)
@Import({
    SecurityConfig.class,
    GlobalExceptionHandler.class,
    ServletActorAuthenticationResolver.class,
    ActorAuthenticationInterceptor.class,
    WebMvcConfig.class
})
class MediaManagementControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MediaManagementService mediaManagementService;

    @Test
    void updatesMediaCaptionForAuthenticatedOwner() throws Exception {
        UUID mediaId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-24T12:00:00Z");

        when(mediaManagementService.updateMetadata(
                eq(mediaId),
                eq("actor-1"),
                eq(new UpdateMediaMetadataRequest("Updated caption"))
        )).thenReturn(new MediaDetailResponse(
                mediaId, "group-1", "actor-1", "photo.png", "image/png", 2048L, 800, 600,
                "Updated caption", "a".repeat(64), MediaStatus.READY, ScanStatus.CLEAN, now, now,
                List.of(ThumbnailVariant.SMALL)
        ));

        mockMvc.perform(patch("/api/v1/media/{mediaId}", mediaId)
                        .with(jwt().jwt(token -> token.subject("actor-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\":\"Updated caption\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.mediaAssetId").value(mediaId.toString()))
                .andExpect(jsonPath("$.caption").value("Updated caption"))
                .andExpect(jsonPath("$.objectKey").doesNotExist())
                .andExpect(jsonPath("$.bucketName").doesNotExist());
    }

    @Test
    void deletesMediaForAuthenticatedOwner() throws Exception {
        UUID mediaId = UUID.randomUUID();
        doNothing().when(mediaManagementService).deleteMedia(mediaId, "actor-1");

        mockMvc.perform(delete("/api/v1/media/{mediaId}", mediaId)
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", containsString("no-store")));

        verify(mediaManagementService).deleteMedia(mediaId, "actor-1");
    }

    @Test
    void rejectsUnauthenticatedPatchAndDeleteBeforeValidation() throws Exception {
        UUID mediaId = UUID.randomUUID();

        mockMvc.perform(patch("/api/v1/media/{mediaId}", mediaId)
                        .header("X-User-Id", "spoofed")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\":\"" + "x".repeat(501) + "\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(delete("/api/v1/media/{mediaId}", mediaId)
                        .header("X-User-Id", "spoofed"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(mediaManagementService);
    }

    @Test
    void validatesCaptionLengthAndMapsAuthorizationStateAndNotFoundErrors() throws Exception {
        UUID mediaId = UUID.randomUUID();

        mockMvc.perform(patch("/api/v1/media/{mediaId}", mediaId)
                        .with(jwt().jwt(token -> token.subject("actor-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\":\"" + "a".repeat(501) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.caption").exists());

        when(mediaManagementService.updateMetadata(eq(mediaId), eq("non-owner"), any()))
                .thenThrow(new GroupAccessDeniedException("Only the uploader may update this media asset"));
        mockMvc.perform(patch("/api/v1/media/{mediaId}", mediaId)
                        .with(jwt().jwt(token -> token.subject("non-owner")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\":\"hi\"}"))
                .andExpect(status().isForbidden());

        when(mediaManagementService.updateMetadata(eq(mediaId), eq("actor-1"), any()))
                .thenThrow(new InvalidUploadStateException("Media asset metadata cannot be updated in state PROCESSING"));
        mockMvc.perform(patch("/api/v1/media/{mediaId}", mediaId)
                        .with(jwt().jwt(token -> token.subject("actor-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\":\"hi\"}"))
                .andExpect(status().isConflict());

        doThrow(new ResourceNotFoundException("Media asset was not found"))
                .when(mediaManagementService).deleteMedia(mediaId, "actor-1");
        mockMvc.perform(delete("/api/v1/media/{mediaId}", mediaId)
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isNotFound());

        doThrow(new AuthorizationServiceException("Group Service unavailable"))
                .when(mediaManagementService).deleteMedia(mediaId, "actor-2");
        mockMvc.perform(delete("/api/v1/media/{mediaId}", mediaId)
                        .with(jwt().jwt(token -> token.subject("actor-2"))))
                .andExpect(status().isServiceUnavailable());
    }
}
