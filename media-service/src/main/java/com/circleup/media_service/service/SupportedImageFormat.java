package com.circleup.media_service.service;

import java.util.Optional;
import java.util.Set;

/**
 * Image formats natively supported by Java 21 ImageIO and CircleUp Media Service.
 */
public enum SupportedImageFormat {

    JPEG("jpeg", "image/jpeg", Set.of("jpg", "jpeg")),
    PNG("png", "image/png", Set.of("png")),
    GIF("gif", "image/gif", Set.of("gif"));

    private final String imageIoFormatName;
    private final String mimeType;
    private final Set<String> extensions;

    SupportedImageFormat(String imageIoFormatName, String mimeType, Set<String> extensions) {
        this.imageIoFormatName = imageIoFormatName;
        this.mimeType = mimeType;
        this.extensions = extensions;
    }

    public String getImageIoFormatName() {
        return imageIoFormatName;
    }

    public String getMimeType() {
        return mimeType;
    }

    public Set<String> getExtensions() {
        return extensions;
    }

    public static Optional<SupportedImageFormat> fromExtension(String extension) {
        if (extension == null || extension.isBlank()) {
            return Optional.empty();
        }
        String normalized = extension.toLowerCase();
        for (SupportedImageFormat format : values()) {
            if (format.extensions.contains(normalized)) {
                return Optional.of(format);
            }
        }
        return Optional.empty();
    }

    public static Optional<SupportedImageFormat> fromMimeType(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return Optional.empty();
        }
        String baseMime = mimeType.split(";", 2)[0].trim().toLowerCase();
        for (SupportedImageFormat format : values()) {
            if (format.mimeType.equals(baseMime)) {
                return Optional.of(format);
            }
        }
        return Optional.empty();
    }

    /**
     * Detects an image format strictly from leading magic bytes.
     */
    public static Optional<SupportedImageFormat> detectFromMagicBytes(byte[] header, int length) {
        if (header == null || length < 3) {
            return Optional.empty();
        }
        // JPEG: FF D8 FF
        if ((header[0] & 0xFF) == 0xFF
                && (header[1] & 0xFF) == 0xD8
                && (header[2] & 0xFF) == 0xFF) {
            return Optional.of(JPEG);
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (length >= 8
                && (header[0] & 0xFF) == 0x89
                && header[1] == 0x50
                && header[2] == 0x4E
                && header[3] == 0x47
                && header[4] == 0x0D
                && header[5] == 0x0A
                && header[6] == 0x1A
                && header[7] == 0x0A) {
            return Optional.of(PNG);
        }
        // GIF: "GIF87a" or "GIF89a"
        if (length >= 6
                && header[0] == 'G'
                && header[1] == 'I'
                && header[2] == 'F'
                && header[3] == '8'
                && (header[4] == '7' || header[4] == '9')
                && header[5] == 'a') {
            return Optional.of(GIF);
        }
        return Optional.empty();
    }
}
