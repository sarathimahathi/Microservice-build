package com.circleup.media_service.controller;

import com.circleup.media_service.config.SecurityConfig;
import com.circleup.media_service.config.WebMvcConfig;
import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GlobalExceptionHandler;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.InvalidImageException;
import com.circleup.media_service.exception.InvalidImageException.ErrorCode;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.exception.StorageQuotaExceededException;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ServletActorAuthenticationResolver;
import com.circleup.media_service.service.UploadSessionService;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = MediaUploadController.class)
@Import({
    SecurityConfig.class,
    GlobalExceptionHandler.class,
    ServletActorAuthenticationResolver.class,
    ActorAuthenticationInterceptor.class,
    WebMvcConfig.class
})
class MediaUploadControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UploadSessionService uploadSessionService;

    @Test
    void createsPresignedPostUploadIntentForAuthenticatedAuthorizedActor() throws Exception {
        UUID sessionId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-12-24T08:00:00Z");
        Instant expiresAt = createdAt.plusSeconds(300);

        when(uploadSessionService.createUploadIntent(eq("group-1"), eq("user-99"), any(CreateUploadIntentRequest.class)))
                .thenReturn(new UploadIntentResponse(
                        sessionId,
                        mediaId,
                        "group-1",
                        UploadSessionStatus.INITIATED,
                        MediaStatus.PENDING_UPLOAD,
                        "image/png",
                        4096L,
                        "http://localhost:9000/circleup-media",
                        "POST",
                        Map.of(
                                "key", "groups/group-1/originals/" + mediaId,
                                "Content-Type", "image/png",
                                "policy", "encoded-policy",
                                "x-amz-signature", "sig"
                        ),
                        expiresAt,
                        createdAt
                ));

        mockMvc.perform(post("/api/v1/groups/group-1/media/uploads")
                        .with(jwt().jwt(token -> token.subject("user-99")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalFilename": "sunset.png",
                                  "contentType": "image/png",
                                  "expectedSizeBytes": 4096,
                                  "caption": "Lake sunset"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.uploadSessionId").value(sessionId.toString()))
                .andExpect(jsonPath("$.mediaAssetId").value(mediaId.toString()))
                .andExpect(jsonPath("$.status").value("INITIATED"))
                .andExpect(jsonPath("$.mediaStatus").value("PENDING_UPLOAD"))
                .andExpect(jsonPath("$.uploadMethod").value("POST"))
                .andExpect(jsonPath("$.uploadUrl").value("http://localhost:9000/circleup-media"))
                .andExpect(jsonPath("$.formFields['Content-Type']").value("image/png"))
                .andExpect(jsonPath("$.formFields.policy").value("encoded-policy"))
                .andExpect(jsonPath("$.objectKey").doesNotExist())
                .andExpect(jsonPath("$.bucketName").doesNotExist());

        verify(uploadSessionService).createUploadIntent(
                eq("group-1"),
                eq("user-99"),
                eq(new CreateUploadIntentRequest("sunset.png", "image/png", 4096L, "Lake sunset"))
        );
    }

    @Test
    void returnsUnauthorizedBeforeBodyValidationWhenAuthenticationIsMissing() throws Exception {
        mockMvc.perform(post("/api/v1/groups/group-1/media/uploads")
                        .header("X-User-Id", "spoofed-actor")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalFilename": "",
                                  "contentType": "",
                                  "expectedSizeBytes": -5,
                                  "userId": "spoofed-body-actor"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        verifyNoInteractions(uploadSessionService);
    }

    @Test
    void returnsForbiddenWhenActorIsNotAuthorizedGroupMember() throws Exception {
        when(uploadSessionService.createUploadIntent(eq("group-1"), eq("outsider"), any()))
                .thenThrow(new GroupAccessDeniedException("Actor is not an active member of group"));

        mockMvc.perform(post("/api/v1/groups/group-1/media/uploads")
                        .with(jwt().jwt(token -> token.subject("outsider")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalFilename": "sunset.png",
                                  "contentType": "image/png",
                                  "expectedSizeBytes": 4096
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void returnsBadRequestForEmptyFilenameAndZeroOrNegativeSize() throws Exception {
        mockMvc.perform(post("/api/v1/groups/group-1/media/uploads")
                        .with(jwt().jwt(token -> token.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalFilename": "   ",
                                  "contentType": "image/png",
                                  "expectedSizeBytes": 0
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.fieldErrors.originalFilename").exists())
                .andExpect(jsonPath("$.fieldErrors.expectedSizeBytes").exists());

        mockMvc.perform(post("/api/v1/groups/group-1/media/uploads")
                        .with(jwt().jwt(token -> token.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalFilename": "photo.png",
                                  "contentType": "image/png",
                                  "expectedSizeBytes": -100
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.expectedSizeBytes").exists());

        verifyNoInteractions(uploadSessionService);
    }

    @Test
    void returnsPayloadTooLargeWhenDeclaredSizeExceedsTenMegabytes() throws Exception {
        when(uploadSessionService.createUploadIntent(eq("group-1"), eq("user-1"), any()))
                .thenThrow(new InvalidImageException(ErrorCode.FILE_TOO_LARGE, "Image exceeds 10 MB limit"));

        mockMvc.perform(post("/api/v1/groups/group-1/media/uploads")
                        .with(jwt().jwt(token -> token.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalFilename": "huge.png",
                                  "contentType": "image/png",
                                  "expectedSizeBytes": 10485761
                                }
                                """))
                .andExpect(status().is(413))
                .andExpect(jsonPath("$.status").value(413));
    }

    @Test
    void returnsBadRequestForInvalidMimeTypeAndConflictForQuotaOrLockContention() throws Exception {
        when(uploadSessionService.createUploadIntent(eq("group-1"), eq("user-1"), any()))
                .thenThrow(new InvalidImageException(ErrorCode.INVALID_CONTENT_TYPE, "Unsupported MIME type"))
                .thenThrow(new StorageQuotaExceededException("Group quota exceeded"))
                .thenThrow(new PessimisticLockingFailureException("Lock timeout"));

        mockMvc.perform(post("/api/v1/groups/group-1/media/uploads")
                        .with(jwt().jwt(token -> token.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalFilename": "file.png",
                                  "contentType": "text/plain",
                                  "expectedSizeBytes": 512
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(post("/api/v1/groups/group-1/media/uploads")
                        .with(jwt().jwt(token -> token.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalFilename": "file.png",
                                  "contentType": "image/png",
                                  "expectedSizeBytes": 512
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        mockMvc.perform(post("/api/v1/groups/group-1/media/uploads")
                        .with(jwt().jwt(token -> token.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalFilename": "file.png",
                                  "contentType": "image/png",
                                  "expectedSizeBytes": 512
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void returnsServiceUnavailableWhenAuthorizationOrStorageFails() throws Exception {
        when(uploadSessionService.createUploadIntent(eq("group-1"), eq("user-1"), any()))
                .thenThrow(new AuthorizationServiceException("Group Service unavailable"))
                .thenThrow(new StorageException("MinIO failure for groups/group-1/originals/private-key"));

        mockMvc.perform(post("/api/v1/groups/group-1/media/uploads")
                        .with(jwt().jwt(token -> token.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalFilename": "file.png",
                                  "contentType": "image/png",
                                  "expectedSizeBytes": 512
                                }
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));

        mockMvc.perform(post("/api/v1/groups/group-1/media/uploads")
                        .with(jwt().jwt(token -> token.subject("user-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalFilename": "file.png",
                                  "contentType": "image/png",
                                  "expectedSizeBytes": 512
                                }
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.message").value("Unable to prepare media upload storage at this time"));
    }
}
