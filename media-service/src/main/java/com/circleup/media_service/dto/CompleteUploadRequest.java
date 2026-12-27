package com.circleup.media_service.dto;

import java.util.UUID;

/**
 * Optional request body for completing a media upload session.
 * Never accepts object keys, bucket names, or actor user IDs from the client.
 */
public record CompleteUploadRequest(
        UUID uploadSessionId
) {
}
