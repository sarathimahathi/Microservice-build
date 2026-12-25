package com.circleup.media_service.service;

import com.circleup.media_service.entity.ThumbnailVariant;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import net.coobird.thumbnailator.Thumbnails;
import org.springframework.stereotype.Service;

/**
 * Generates aspect-ratio-preserving {@code SMALL}, {@code MEDIUM}, and {@code LARGE} thumbnails
 * using Thumbnailator without upscaling images smaller than the target bounding box.
 */
@Service
public class ThumbnailGenerationService {

    public static final int SMALL_MAX_DIMENSION = 200;
    public static final int MEDIUM_MAX_DIMENSION = 600;
    public static final int LARGE_MAX_DIMENSION = 1200;

    private static final double JPEG_QUALITY = 0.85d;

    /**
     * Generates all configured thumbnail variants from already-validated image bytes.
     */
    public List<GeneratedThumbnail> generateThumbnails(byte[] validatedImageBytes, SupportedImageFormat sourceFormat) {
        if (validatedImageBytes == null || validatedImageBytes.length == 0) {
            throw new IllegalArgumentException("Validated image bytes must not be empty");
        }
        if (sourceFormat == null) {
            throw new IllegalArgumentException("Source image format must not be null");
        }

        BufferedImage sourceImage = null;
        try {
            sourceImage = ImageIO.read(new ByteArrayInputStream(validatedImageBytes));
            if (sourceImage == null || sourceImage.getWidth() <= 0 || sourceImage.getHeight() <= 0) {
                throw new ThumbnailGenerationException("Unable to decode validated image for thumbnail generation");
            }

            String outputFormat = resolveOutputFormat(sourceFormat);
            String outputMime = resolveOutputMimeType(sourceFormat);

            List<GeneratedThumbnail> results = new ArrayList<>(3);
            results.add(createVariant(sourceImage, ThumbnailVariant.SMALL, SMALL_MAX_DIMENSION, outputFormat, outputMime));
            results.add(createVariant(sourceImage, ThumbnailVariant.MEDIUM, MEDIUM_MAX_DIMENSION, outputFormat, outputMime));
            results.add(createVariant(sourceImage, ThumbnailVariant.LARGE, LARGE_MAX_DIMENSION, outputFormat, outputMime));
            return List.copyOf(results);
        } catch (IOException | RuntimeException ex) {
            if (ex instanceof ThumbnailGenerationException tge) {
                throw tge;
            }
            throw new ThumbnailGenerationException("Thumbnail generation failed", ex);
        } finally {
            if (sourceImage != null) {
                sourceImage.flush();
            }
        }
    }

    private GeneratedThumbnail createVariant(
            BufferedImage sourceImage,
            ThumbnailVariant variant,
            int maxDimension,
            String outputFormat,
            String outputMime
    ) throws IOException {
        int sourceWidth = sourceImage.getWidth();
        int sourceHeight = sourceImage.getHeight();
        int boundWidth = Math.min(sourceWidth, maxDimension);
        int boundHeight = Math.min(sourceHeight, maxDimension);

        BufferedImage thumbnailImage = null;
        try {
            Thumbnails.Builder<BufferedImage> builder = Thumbnails.of(sourceImage)
                    .size(boundWidth, boundHeight)
                    .keepAspectRatio(true);
            if ("jpg".equals(outputFormat)) {
                builder.outputQuality(JPEG_QUALITY);
            }
            thumbnailImage = builder.asBufferedImage();

            ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
            boolean written = ImageIO.write(thumbnailImage, outputFormat, out);
            byte[] bytes = out.toByteArray();
            if (!written || bytes.length == 0 || thumbnailImage.getWidth() <= 0 || thumbnailImage.getHeight() <= 0) {
                throw new ThumbnailGenerationException("Failed to encode thumbnail variant " + variant);
            }

            return new GeneratedThumbnail(
                    variant,
                    outputMime,
                    thumbnailImage.getWidth(),
                    thumbnailImage.getHeight(),
                    bytes
            );
        } finally {
            if (thumbnailImage != null) {
                thumbnailImage.flush();
            }
        }
    }

    private String resolveOutputFormat(SupportedImageFormat sourceFormat) {
        return sourceFormat == SupportedImageFormat.JPEG ? "jpg" : "png";
    }

    private String resolveOutputMimeType(SupportedImageFormat sourceFormat) {
        return sourceFormat == SupportedImageFormat.JPEG
                ? SupportedImageFormat.JPEG.getMimeType()
                : SupportedImageFormat.PNG.getMimeType();
    }

    /**
     * Encoded thumbnail image output with exact pixel dimensions and byte length.
     */
    public record GeneratedThumbnail(
            ThumbnailVariant variant,
            String contentType,
            int width,
            int height,
            byte[] bytes
    ) {
    }

    /**
     * Unchecked exception indicating thumbnail encoding/scaling failure.
     */
    public static class ThumbnailGenerationException extends RuntimeException {
        public ThumbnailGenerationException(String message) {
            super(message);
        }

        public ThumbnailGenerationException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
