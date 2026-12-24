package com.circleup.media_service.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Request payload to associate an existing eligible media asset with an album.
 */
public record AddAlbumItemRequest(
        @NotNull(message = "mediaAssetId is required")
        UUID mediaAssetId
) {
}
