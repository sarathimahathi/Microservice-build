package com.circleup.media_service.controller;

import com.circleup.media_service.config.SecurityConfig;
import com.circleup.media_service.config.WebMvcConfig;
import com.circleup.media_service.dto.CompleteUploadResponse;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GlobalExceptionHandler;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.InvalidImageException;
import com.circleup.media_service.exception.InvalidImageException.ErrorCode;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.exception.UploadSessionExpiredException;
import com.circleup.media_service.exception.UploadVerificationException;
import com.circleup.media_service.exception.UploadedObjectNotFoundException;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ServletActorAuthenticationResolver;
import com.circleup.media_service.service.UploadCompletionService;
import java.time.Instant;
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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = MediaCompletionController.class)
@Import({
    SecurityConfig.class,
    GlobalExceptionHandler.class,
    ServletActorAuthenticationResolver.class,
    ActorAuthenticationInterceptor.class,
    WebMvcConfig.class
})
class MediaCompletionControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UploadCompletionService uploadCompletionService;

    @Test
    void completesUploadForAuthenticatedOwnerWithOrWithoutBody() throws Exception {
        UUID mediaId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-24T09:00:00Z");

        when(uploadCompletionService.completeUpload(eq(mediaId), eq("actor-1"), any()))
                .thenReturn(new CompleteUploadResponse(
                        mediaId,
                        sessionId,
                        "group-1",
                        MediaStatus.UPLOADED,
                        ScanStatus.PENDING,
                        UploadSessionStatus.COMPLETED,
                        "image/png",
                        4096L,
                        null,
                        now,
                        now
                ));

        mockMvc.perform(post("/api/v1/media/{mediaId}/complete", mediaId)
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.mediaAssetId").value(mediaId.toString()))
                .andExpect(jsonPath("$.uploadSessionId").value(sessionId.toString()))
                .andExpect(jsonPath("$.mediaStatus").value("UPLOADED"))
                .andExpect(jsonPath("$.scanStatus").value("PENDING"))
                .andExpect(jsonPath("$.uploadSessionStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.objectKey").doesNotExist())
                .andExpect(jsonPath("$.bucketName").doesNotExist());
    }

    @Test
    void rejectsMissingAuthenticationEvenWithSpoofedHeadersOrInvalidMediaId() throws Exception {
        mockMvc.perform(post("/api/v1/media/not-a-uuid/complete")
                        .header("X-User-Id", "spoofed-actor"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        verifyNoInteractions(uploadCompletionService);
    }

    @Test
    void mapsAuthorizationNotFoundExpiredVerificationStateAndStorageErrors() throws Exception {
        UUID mediaId = UUID.randomUUID();
        when(uploadCompletionService.completeUpload(eq(mediaId), eq("actor-1"), any()))
                .thenThrow(new GroupAccessDeniedException("Actor does not own upload"))
                .thenThrow(new ResourceNotFoundException("Media not found"))
                .thenThrow(new UploadedObjectNotFoundException("Object missing"))
                .thenThrow(new UploadSessionExpiredException("Session expired"))
                .thenThrow(new UploadVerificationException("Size mismatch"))
                .thenThrow(new InvalidImageException(ErrorCode.FILE_TOO_LARGE, "Too large"))
                .thenThrow(new InvalidUploadStateException("Already rejected"))
                .thenThrow(new AuthorizationServiceException("Group Service unavailable"))
                .thenThrow(new StorageException("MinIO down for private-key"));

        mockMvc.perform(post("/api/v1/media/{mediaId}/complete", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/media/{mediaId}/complete", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/media/{mediaId}/complete", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/media/{mediaId}/complete", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isGone());
        mockMvc.perform(post("/api/v1/media/{mediaId}/complete", mediaId)
                        .with(jwt().jwt(token -> token.subject("actor-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/media/{mediaId}/complete", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().is(413));
        mockMvc.perform(post("/api/v1/media/{mediaId}/complete", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/media/{mediaId}/complete", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isServiceUnavailable());
        mockMvc.perform(post("/api/v1/media/{mediaId}/complete", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("Unable to prepare media upload storage at this time"));
    }
}
