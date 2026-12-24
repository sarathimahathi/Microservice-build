package com.circleup.media_service.service;

/**
 * Verified metadata extracted from a validated image.
 */
public record ValidatedImageMetadata(
        SupportedImageFormat format,
        String contentType,
        long sizeBytes,
        int width,
        int height
) {
}
