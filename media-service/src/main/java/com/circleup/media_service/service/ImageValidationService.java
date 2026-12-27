package com.circleup.media_service.service;

import com.circleup.media_service.exception.InvalidImageException;
import com.circleup.media_service.exception.InvalidImageException.ErrorCode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Validates uploaded images across file size, extension, declared MIME type,
 * magic-byte signature, dimensions, GIF frame count, and full pixel decoding.
 */
@Service
public class ImageValidationService {

    public static final long MAX_FILE_SIZE_BYTES = 10L * 1024L * 1024L; // 10 MB
    public static final int MIN_DIMENSION_PX = 1;
    public static final int MAX_WIDTH_PX = 4096;
    public static final int MAX_HEIGHT_PX = 4096;
    public static final long MAX_PIXEL_COUNT = 16_777_216L; // 4096 x 4096 (~16.7 MP)
    public static final int MAX_GIF_FRAMES = 1;
    public static final int MAX_CONCURRENT_DECODES = 2;
    public static final int MAX_CONSECUTIVE_ZERO_READS = 5;

    private static final int MAGIC_HEADER_READ_BYTES = 12;

    private final Semaphore decodeSemaphore;

    @Autowired
    public ImageValidationService() {
        this(new Semaphore(MAX_CONCURRENT_DECODES, true));
    }

    ImageValidationService(Semaphore decodeSemaphore) {
        this.decodeSemaphore = decodeSemaphore;
    }

    /**
     * Validates a Spring {@link MultipartFile} upload and manages closing its stream.
     * Oversized or empty files are rejected before opening {@code file.getInputStream()}.
     */
    public ValidatedImageMetadata validate(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() <= 0) {
            throw new InvalidImageException(ErrorCode.EMPTY_FILE, "Uploaded image file must not be empty");
        }
        validateDeclaredSize(file.getSize());

        try (InputStream inputStream = file.getInputStream()) {
            return validate(
                    file.getOriginalFilename(),
                    file.getContentType(),
                    file.getSize(),
                    inputStream
            );
        } catch (IOException ex) {
            throw new InvalidImageException(ErrorCode.CORRUPTED_IMAGE, "Unable to read uploaded image stream", ex);
        }
    }

    /**
     * Validates declared upload metadata (filename extension, MIME type, and expected byte size)
     * for upload-intent creation before bytes are uploaded.
     */
    public SupportedImageFormat validateUploadMetadata(
            String originalFilename,
            String declaredContentType,
            long expectedSizeBytes
    ) {
        return validateUploadMetadata(originalFilename, declaredContentType, expectedSizeBytes, MAX_FILE_SIZE_BYTES);
    }

    /**
     * Validates declared upload metadata against an explicit maximum byte limit (bounded by {@link #MAX_FILE_SIZE_BYTES}).
     */
    public SupportedImageFormat validateUploadMetadata(
            String originalFilename,
            String declaredContentType,
            long expectedSizeBytes,
            long maxAllowedBytes
    ) {
        validateDeclaredSize(expectedSizeBytes, maxAllowedBytes);

        SupportedImageFormat extensionFormat = validateExtension(originalFilename);
        SupportedImageFormat mimeFormat = validateMimeType(declaredContentType);
        if (extensionFormat != mimeFormat) {
            throw new InvalidImageException(
                    ErrorCode.INVALID_CONTENT_TYPE,
                    "Declared content type '" + declaredContentType
                            + "' does not match file extension for format " + extensionFormat
            );
        }
        return mimeFormat;
    }

    /**
     * Validates an image stream along with its declared filename, MIME type, and exact size.
     *
     * <p>Stream ownership: the caller remains responsible for closing {@code inputStream}.
     * Metadata, magic bytes, and size bounds are checked without acquiring a decode permit,
     * and image dimensions/GIF frame counts are verified before full pixel decoding.
     */
    public ValidatedImageMetadata validate(
            String originalFilename,
            String declaredContentType,
            long declaredSizeBytes,
            InputStream inputStream
    ) {
        if (inputStream == null) {
            throw new InvalidImageException(ErrorCode.EMPTY_FILE, "Image stream must not be null");
        }
        SupportedImageFormat expectedFormat = validateUploadMetadata(
                originalFilename,
                declaredContentType,
                declaredSizeBytes
        );

        byte[] header = new byte[MAGIC_HEADER_READ_BYTES];
        int headerBytesRead = readUpTo(inputStream, header, MAGIC_HEADER_READ_BYTES);
        if (headerBytesRead <= 0) {
            throw new InvalidImageException(ErrorCode.EMPTY_FILE, "Image stream contains no bytes");
        }
        if (headerBytesRead > declaredSizeBytes) {
            throw new InvalidImageException(
                    ErrorCode.SIZE_MISMATCH,
                    "Actual image stream exceeds declared size of " + declaredSizeBytes + " bytes"
            );
        }

        SupportedImageFormat detectedFormat = SupportedImageFormat.detectFromMagicBytes(header, headerBytesRead)
                .orElseThrow(() -> new InvalidImageException(
                        ErrorCode.MAGIC_BYTES_MISMATCH,
                        "File signature does not match a supported image format (JPEG, PNG, GIF)"
                ));

        if (detectedFormat != expectedFormat) {
            throw new InvalidImageException(
                    ErrorCode.MAGIC_BYTES_MISMATCH,
                    "Actual file signature (" + detectedFormat + ") does not match declared "
                            + expectedFormat + " metadata"
            );
        }

        byte[] exactBytes = readExactDeclaredBytes(header, headerBytesRead, (int) declaredSizeBytes, inputStream);
        if (detectedFormat == SupportedImageFormat.JPEG && !hasJpegEoiMarker(exactBytes)) {
            throw new InvalidImageException(
                    ErrorCode.CORRUPTED_IMAGE,
                    "JPEG file is truncated or missing its End-Of-Image (EOI) marker"
            );
        }

        return decodeWithConcurrencyLimit(exactBytes, detectedFormat);
    }

    int availableDecodePermits() {
        return decodeSemaphore.availablePermits();
    }

    private void validateDeclaredSize(long declaredSizeBytes) {
        validateDeclaredSize(declaredSizeBytes, MAX_FILE_SIZE_BYTES);
    }

    private void validateDeclaredSize(long declaredSizeBytes, long maxAllowedBytes) {
        long effectiveMax = Math.min(MAX_FILE_SIZE_BYTES, maxAllowedBytes);
        if (declaredSizeBytes <= 0) {
            throw new InvalidImageException(ErrorCode.EMPTY_FILE, "Image file must not be empty");
        }
        if (effectiveMax <= 0 || declaredSizeBytes > effectiveMax) {
            throw new InvalidImageException(
                    ErrorCode.FILE_TOO_LARGE,
                    "Image size exceeds maximum allowed limit of " + effectiveMax + " bytes"
            );
        }
    }

    private SupportedImageFormat validateExtension(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new InvalidImageException(ErrorCode.UNSUPPORTED_EXTENSION, "Filename must include a valid image extension");
        }
        int lastDot = originalFilename.lastIndexOf('.');
        if (lastDot < 0 || lastDot == originalFilename.length() - 1) {
            throw new InvalidImageException(ErrorCode.UNSUPPORTED_EXTENSION, "Filename must include an image extension");
        }
        String extension = originalFilename.substring(lastDot + 1).trim();
        return SupportedImageFormat.fromExtension(extension)
                .orElseThrow(() -> new InvalidImageException(
                        ErrorCode.UNSUPPORTED_EXTENSION,
                        "Unsupported image extension '." + extension + "'. Allowed extensions: jpg, jpeg, png, gif"
                ));
    }

    private SupportedImageFormat validateMimeType(String declaredContentType) {
        if (declaredContentType == null || declaredContentType.isBlank()) {
            throw new InvalidImageException(ErrorCode.INVALID_CONTENT_TYPE, "Content type must be provided");
        }
        return SupportedImageFormat.fromMimeType(declaredContentType)
                .orElseThrow(() -> new InvalidImageException(
                        ErrorCode.INVALID_CONTENT_TYPE,
                        "Unsupported content type '" + declaredContentType + "'. Allowed: image/jpeg, image/png, image/gif"
                ));
    }

    private int readUpTo(InputStream inputStream, byte[] buffer, int maxBytes) {
        int totalRead = 0;
        try {
            while (totalRead < maxBytes) {
                int read = readNextChunk(inputStream, buffer, totalRead, maxBytes - totalRead);
                if (read == -1) {
                    break;
                }
                totalRead += read;
            }
            return totalRead;
        } catch (IOException ex) {
            throw new InvalidImageException(ErrorCode.CORRUPTED_IMAGE, "Failed to read image header", ex);
        }
    }

    private byte[] readExactDeclaredBytes(
            byte[] header,
            int headerLength,
            int declaredSizeBytes,
            InputStream inputStream
    ) {
        byte[] exactBytes = new byte[declaredSizeBytes];
        System.arraycopy(header, 0, exactBytes, 0, headerLength);
        int offset = headerLength;

        try {
            while (offset < declaredSizeBytes) {
                int read = readNextChunk(inputStream, exactBytes, offset, declaredSizeBytes - offset);
                if (read == -1) {
                    throw new InvalidImageException(
                            ErrorCode.SIZE_MISMATCH,
                            "Actual image stream (" + offset + " bytes) is smaller than declared size ("
                                    + declaredSizeBytes + " bytes)"
                    );
                }
                offset += read;
            }

            if (inputStream.read() != -1) {
                if (declaredSizeBytes >= MAX_FILE_SIZE_BYTES) {
                    throw new InvalidImageException(
                            ErrorCode.FILE_TOO_LARGE,
                            "Image stream exceeds maximum allowed size of " + MAX_FILE_SIZE_BYTES + " bytes (10 MB)"
                    );
                }
                throw new InvalidImageException(
                        ErrorCode.SIZE_MISMATCH,
                        "Actual image stream exceeds declared size of " + declaredSizeBytes + " bytes"
                );
            }
            return exactBytes;
        } catch (IOException ex) {
            throw new InvalidImageException(ErrorCode.CORRUPTED_IMAGE, "Failed to read image stream", ex);
        }
    }

    private int readNextChunk(InputStream inputStream, byte[] buffer, int offset, int remaining) throws IOException {
        int consecutiveZeroReads = 0;
        while (true) {
            int read = inputStream.read(buffer, offset, remaining);
            if (read > 0) {
                return read;
            }
            if (read == -1) {
                return -1;
            }
            if (read < -1) {
                throw new InvalidImageException(
                        ErrorCode.CORRUPTED_IMAGE,
                        "Image stream returned invalid read length: " + read
                );
            }
            consecutiveZeroReads++;
            if (consecutiveZeroReads > MAX_CONSECUTIVE_ZERO_READS) {
                throw new InvalidImageException(
                        ErrorCode.CORRUPTED_IMAGE,
                        "Image stream failed to make read progress after "
                                + MAX_CONSECUTIVE_ZERO_READS + " consecutive zero-byte reads"
                );
            }
            Thread.onSpinWait();
        }
    }

    private boolean hasJpegEoiMarker(byte[] bytes) {
        if (bytes.length < 4) {
            return false;
        }
        int end = bytes.length - 1;
        while (end >= 1 && bytes[end] == 0x00) {
            end--;
        }
        return end >= 1 && (bytes[end - 1] & 0xFF) == 0xFF && (bytes[end] & 0xFF) == 0xD9;
    }

    private ValidatedImageMetadata decodeWithConcurrencyLimit(byte[] imageBytes, SupportedImageFormat expectedFormat) {
        try {
            decodeSemaphore.acquire();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new InvalidImageException(
                    ErrorCode.CORRUPTED_IMAGE,
                    "Image validation was interrupted while waiting for a decode slot",
                    ex
            );
        }

        try {
            return decodeAndValidateDimensions(imageBytes, expectedFormat);
        } finally {
            decodeSemaphore.release();
        }
    }

    private ValidatedImageMetadata decodeAndValidateDimensions(byte[] imageBytes, SupportedImageFormat expectedFormat) {
        try (ImageInputStream imageInput = new MemoryCacheImageInputStream(new ByteArrayInputStream(imageBytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(expectedFormat.getImageIoFormatName());
            if (!readers.hasNext()) {
                throw new InvalidImageException(
                        ErrorCode.CORRUPTED_IMAGE,
                        "No image decoder available for format " + expectedFormat
                );
            }

            ImageReader reader = readers.next();
            List<String> decodeWarnings = new ArrayList<>();
            reader.addIIOReadWarningListener((source, warning) -> decodeWarnings.add(warning));
            BufferedImage decoded = null;
            try {
                boolean seekForwardOnly = expectedFormat != SupportedImageFormat.GIF;
                reader.setInput(imageInput, seekForwardOnly, true);

                if (expectedFormat == SupportedImageFormat.GIF) {
                    int frameCount = reader.getNumImages(true);
                    if (frameCount < 1) {
                        throw new InvalidImageException(
                                ErrorCode.CORRUPTED_IMAGE,
                                "GIF image contains no readable frames"
                        );
                    }
                    if (frameCount > MAX_GIF_FRAMES) {
                        throw new InvalidImageException(
                                ErrorCode.ANIMATED_IMAGE_NOT_SUPPORTED,
                                "Animated GIF images are not supported (found " + frameCount + " frames)"
                        );
                    }
                }

                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                validateDimensions(width, height);

                decoded = reader.read(0);
                if (!decodeWarnings.isEmpty()) {
                    throw new InvalidImageException(
                            ErrorCode.CORRUPTED_IMAGE,
                            "Image decoding reported corruption warnings: " + String.join("; ", decodeWarnings)
                    );
                }
                if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) {
                    throw new InvalidImageException(ErrorCode.CORRUPTED_IMAGE, "Image decoded to an empty raster");
                }
                if (decoded.getWidth() != width || decoded.getHeight() != height) {
                    throw new InvalidImageException(ErrorCode.CORRUPTED_IMAGE, "Decoded image dimensions do not match header");
                }

                return new ValidatedImageMetadata(
                        expectedFormat,
                        expectedFormat.getMimeType(),
                        imageBytes.length,
                        width,
                        height
                );
            } finally {
                if (decoded != null) {
                    decoded.flush();
                }
                reader.dispose();
            }
        } catch (InvalidImageException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new InvalidImageException(
                    ErrorCode.CORRUPTED_IMAGE,
                    "Image data is corrupted or cannot be decoded as " + expectedFormat,
                    ex
            );
        }
    }

    private void validateDimensions(int width, int height) {
        if (width < MIN_DIMENSION_PX || height < MIN_DIMENSION_PX) {
            throw new InvalidImageException(
                    ErrorCode.INVALID_DIMENSIONS,
                    "Image dimensions must be positive (got " + width + "x" + height + ")"
            );
        }
        if (width > MAX_WIDTH_PX || height > MAX_HEIGHT_PX) {
            throw new InvalidImageException(
                    ErrorCode.INVALID_DIMENSIONS,
                    "Image dimensions " + width + "x" + height
                            + " exceed maximum allowed " + MAX_WIDTH_PX + "x" + MAX_HEIGHT_PX
            );
        }
        long pixels;
        try {
            pixels = Math.multiplyExact((long) width, (long) height);
        } catch (ArithmeticException ex) {
            throw new InvalidImageException(
                    ErrorCode.INVALID_DIMENSIONS,
                    "Image dimensions overflow maximum pixel limit",
                    ex
            );
        }
        if (pixels > MAX_PIXEL_COUNT) {
            throw new InvalidImageException(
                    ErrorCode.INVALID_DIMENSIONS,
                    "Image pixel count (" + pixels + ") exceeds maximum allowed (" + MAX_PIXEL_COUNT + ")"
            );
        }
    }
}
