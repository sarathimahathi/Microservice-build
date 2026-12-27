package com.circleup.media_service.controller;

import com.circleup.media_service.config.SecurityConfig;
import com.circleup.media_service.config.WebMvcConfig;
import com.circleup.media_service.dto.AddAlbumItemRequest;
import com.circleup.media_service.dto.AlbumDetailResponse;
import com.circleup.media_service.dto.AlbumItemResponse;
import com.circleup.media_service.dto.AlbumListResponse;
import com.circleup.media_service.dto.AlbumResponse;
import com.circleup.media_service.dto.CreateAlbumRequest;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.DuplicateResourceException;
import com.circleup.media_service.exception.GlobalExceptionHandler;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ServletActorAuthenticationResolver;
import com.circleup.media_service.service.AlbumService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AlbumController.class)
@Import({
    SecurityConfig.class,
    GlobalExceptionHandler.class,
    ServletActorAuthenticationResolver.class,
    ActorAuthenticationInterceptor.class,
    WebMvcConfig.class
})
class AlbumControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AlbumService albumService;

    @Test
    void createsListsInspectsCuratesAndDeletesAlbumsSafely() throws Exception {
        UUID albumId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-24T12:00:00Z");

        AlbumResponse created = new AlbumResponse(
                albumId, "group-1", "Trip", "Coastline", "actor-1", 0L, now, now
        );
        AlbumListResponse list = new AlbumListResponse(
                "group-1", 0, 20, 1L, 1, false,
                List.of(new AlbumResponse(albumId, "group-1", "Trip", "Coastline", "actor-1", 1L, now, now))
        );
        AlbumItemResponse item = new AlbumItemResponse(
                mediaId, "uploader-1", "beach.png", "image/png", 4096L, 800, 600,
                "Sunset", 0, "actor-1", now, now, List.of(ThumbnailVariant.SMALL)
        );
        AlbumDetailResponse detail = new AlbumDetailResponse(
                albumId, "group-1", "Trip", "Coastline", "actor-1", now, now,
                0, 20, 1L, 1, false, List.of(item)
        );

        when(albumService.createAlbum(eq("group-1"), eq("actor-1"), any(CreateAlbumRequest.class)))
                .thenReturn(created);
        when(albumService.listGroupAlbums("group-1", "actor-1", 0, 20))
                .thenReturn(list);
        when(albumService.getAlbumDetails(albumId, "actor-1", 0, 20))
                .thenReturn(detail);
        when(albumService.addMediaToAlbum(eq(albumId), eq("actor-1"), any(AddAlbumItemRequest.class)))
                .thenReturn(item);
        doNothing().when(albumService).removeMediaFromAlbum(albumId, mediaId, "actor-1");
        doNothing().when(albumService).deleteAlbum(albumId, "actor-1");

        mockMvc.perform(post("/api/v1/groups/group-1/albums")
                        .with(jwt().jwt(token -> token.subject("actor-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Trip\",\"description\":\"Coastline\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.albumId").value(albumId.toString()))
                .andExpect(jsonPath("$.createdBy").value("actor-1"))
                .andExpect(jsonPath("$.objectKey").doesNotExist())
                .andExpect(jsonPath("$.bucketName").doesNotExist());

        mockMvc.perform(get("/api/v1/groups/group-1/albums")
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.albums[0].mediaCount").value(1));

        mockMvc.perform(get("/api/v1/albums/" + albumId)
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].mediaAssetId").value(mediaId.toString()))
                .andExpect(jsonPath("$.items[0].objectKey").doesNotExist())
                .andExpect(jsonPath("$.items[0].bucketName").doesNotExist());

        mockMvc.perform(post("/api/v1/albums/" + albumId + "/items")
                        .with(jwt().jwt(token -> token.subject("actor-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mediaAssetId\":\"" + mediaId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mediaAssetId").value(mediaId.toString()));

        mockMvc.perform(delete("/api/v1/albums/" + albumId + "/items/" + mediaId)
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isNoContent());

        mockMvc.perform(delete("/api/v1/albums/" + albumId)
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isNoContent());

        verify(albumService).removeMediaFromAlbum(albumId, mediaId, "actor-1");
        verify(albumService).deleteAlbum(albumId, "actor-1");
    }

    @Test
    void enforcesAuthenticationBeforeValidationAndRejectsInvalidPayloads() throws Exception {
        mockMvc.perform(post("/api/v1/groups/group-1/albums")
                        .header("X-User-Id", "spoofed-actor")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/albums/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(albumService);

        mockMvc.perform(post("/api/v1/groups/group-1/albums")
                        .with(jwt().jwt(token -> token.subject("actor-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/albums/" + UUID.randomUUID() + "/items")
                        .with(jwt().jwt(token -> token.subject("actor-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void mapsAuthorizationConflictNotFoundAndServiceUnavailableCorrectly() throws Exception {
        UUID albumId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();

        when(albumService.createAlbum(eq("group-1"), eq("outsider"), any(CreateAlbumRequest.class)))
                .thenThrow(new GroupAccessDeniedException("Forbidden"));
        mockMvc.perform(post("/api/v1/groups/group-1/albums")
                        .with(jwt().jwt(token -> token.subject("outsider")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Trip\"}"))
                .andExpect(status().isForbidden());

        when(albumService.listGroupAlbums("group-1", "actor-1", 0, 20))
                .thenThrow(new AuthorizationServiceException("Unavailable"));
        mockMvc.perform(get("/api/v1/groups/group-1/albums")
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isServiceUnavailable());

        when(albumService.getAlbumDetails(albumId, "actor-1", 0, 20))
                .thenThrow(new ResourceNotFoundException("Album was not found"));
        mockMvc.perform(get("/api/v1/albums/" + albumId)
                        .with(jwt().jwt(token -> token.subject("actor-1"))))
                .andExpect(status().isNotFound());

        when(albumService.addMediaToAlbum(eq(albumId), eq("actor-1"), any(AddAlbumItemRequest.class)))
                .thenThrow(new DuplicateResourceException("Media asset is already in this album"));
        mockMvc.perform(post("/api/v1/albums/" + albumId + "/items")
                        .with(jwt().jwt(token -> token.subject("actor-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mediaAssetId\":\"" + mediaId + "\"}"))
                .andExpect(status().isConflict());

        doThrow(new InvalidUploadStateException("Media asset is not eligible"))
                .when(albumService).addMediaToAlbum(eq(albumId), eq("actor-2"), any(AddAlbumItemRequest.class));
        mockMvc.perform(post("/api/v1/albums/" + albumId + "/items")
                        .with(jwt().jwt(token -> token.subject("actor-2")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mediaAssetId\":\"" + mediaId + "\"}"))
                .andExpect(status().isConflict());
    }
}
