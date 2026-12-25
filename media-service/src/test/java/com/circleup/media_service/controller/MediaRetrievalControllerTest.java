package com.circleup.media_service.controller;

import com.circleup.media_service.config.SecurityConfig;
import com.circleup.media_service.config.WebMvcConfig;
import com.circleup.media_service.dto.MediaDetailResponse;
import com.circleup.media_service.dto.MediaDownloadResponse;
import com.circleup.media_service.dto.MediaGalleryItemResponse;
import com.circleup.media_service.dto.MediaGalleryResponse;
import com.circleup.media_service.dto.MediaThumbnailItemResponse;
import com.circleup.media_service.dto.MediaThumbnailsResponse;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GlobalExceptionHandler;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ServletActorAuthenticationResolver;
import com.circleup.media_service.service.MediaRetrievalService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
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

@WebMvcTest(controllers = MediaRetrievalController.class)
@Import({
    SecurityConfig.class,
    GlobalExceptionHandler.class,
    ServletActorAuthenticationResolver.class,
    ActorAuthenticationInterceptor.class,
    WebMvcConfig.class
})
class MediaRetrievalControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MediaRetrievalService retrievalService;

    @Test
    void returnsGroupGalleryWithoutObjectKeyLeakage() throws Exception {
        UUID mediaId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-24T10:00:00Z");

        when(retrievalService.getGroupGallery("group-1", "actor-1", 0, 20))
                .thenReturn(new MediaGalleryResponse(
                        "group-1", 0, 20, 1L, 1, false,
                        List.of(new MediaGalleryItemResponse(
                                mediaId, "group-1", "actor-1", "photo.png", "image/png",
                                4096L, 800, 600, "Caption", now, List.of(ThumbnailVariant.SMALL)
                        ))
                ));

        mockMvc.perform(get("/api/v1/groups/group-1/media")
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.items[0].mediaAssetId").value(mediaId.toString()))
                .andExpect(jsonPath("$.items[0].objectKey").doesNotExist())
                .andExpect(jsonPath("$.items[0].bucketName").doesNotExist());
    }

    @Test
    void returnsMediaDetailsThumbnailsAndDownloadUrlsSafely() throws Exception {
        UUID mediaId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-24T10:00:00Z");
        Instant exp = now.plusSeconds(300);

        when(retrievalService.getMediaDetails(mediaId, "actor-1"))
                .thenReturn(new MediaDetailResponse(
                        mediaId, "group-1", "actor-1", "photo.png", "image/png", 4096L, 800, 600,
                        "Caption", "a".repeat(64), MediaStatus.READY, ScanStatus.CLEAN, now, now,
                        List.of(ThumbnailVariant.SMALL, ThumbnailVariant.MEDIUM)
                ));
        when(retrievalService.getThumbnailUrls(mediaId, "actor-1"))
                .thenReturn(new MediaThumbnailsResponse(
                        mediaId, "group-1", 300L, exp,
                        List.of(new MediaThumbnailItemResponse(
                                ThumbnailVariant.SMALL, "image/png", 200, 150, 1024L,
                                "http://localhost:9000/signed-thumb", exp
                        ))
                ));
        when(retrievalService.getOriginalDownloadUrl(mediaId, "actor-1"))
                .thenReturn(new MediaDownloadResponse(
                        mediaId, "group-1", "photo.png", "image/png", 4096L,
                        "http://localhost:9000/signed-orig", 300L, exp
                ));

        mockMvc.perform(get("/api/v1/media/{mediaId}", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.scanStatus").value("CLEAN"))
                .andExpect(jsonPath("$.objectKey").doesNotExist())
                .andExpect(jsonPath("$.processingError").doesNotExist());

        mockMvc.perform(get("/api/v1/media/{mediaId}/thumbnails", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(jsonPath("$.thumbnails[0].url").value("http://localhost:9000/signed-thumb"))
                .andExpect(jsonPath("$.thumbnails[0].objectKey").doesNotExist());

        mockMvc.perform(get("/api/v1/media/{mediaId}/download", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(jsonPath("$.downloadUrl").value("http://localhost:9000/signed-orig"))
                .andExpect(jsonPath("$.objectKey").doesNotExist());
    }

    @Test
    void rejectsUnauthenticatedRequestsBeforeHandlerOrValidation() throws Exception {
        UUID mediaId = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/groups/group-1/media").header("X-User-Id", "spoofed"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/media/not-a-uuid").header("X-User-Id", "spoofed"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/media/{mediaId}/thumbnails", mediaId))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/media/{mediaId}/download", mediaId))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(retrievalService);
    }

    @Test
    void mapsAccessDeniedNotFoundInvalidUuidPaginationAndStorageErrors() throws Exception {
        UUID mediaId = UUID.randomUUID();
        when(retrievalService.getGroupGallery("group-1", "outsider", 0, 20))
                .thenThrow(new GroupAccessDeniedException("Not a member"));
        when(retrievalService.getGroupGallery("group-1", "actor-1", -1, 20))
                .thenThrow(new IllegalArgumentException("page must be zero or positive"));
        when(retrievalService.getMediaDetails(mediaId, "actor-1"))
                .thenThrow(new ResourceNotFoundException("Media asset was not found"));
        when(retrievalService.getThumbnailUrls(mediaId, "actor-1"))
                .thenThrow(new AuthorizationServiceException("Group Service unavailable"));
        when(retrievalService.getOriginalDownloadUrl(mediaId, "actor-1"))
                .thenThrow(new StorageException("MinIO down for secret-object-key"));

        mockMvc.perform(get("/api/v1/groups/group-1/media").with(jwt().jwt(token -> token.subject("outsider"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/groups/group-1/media?page=-1").with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/media/not-a-uuid").with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/media/{mediaId}", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/media/{mediaId}/thumbnails", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isServiceUnavailable());
        mockMvc.perform(get("/api/v1/media/{mediaId}/download", mediaId).with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("Unable to prepare media upload storage at this time"));
    }
}
