package com.circleup.media_service.service;

import com.circleup.media_service.exception.InvalidImageException;
import com.circleup.media_service.exception.InvalidImageException.ErrorCode;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ImageValidationServiceTest {

    private ImageValidationService validationService;

    @BeforeEach
    void setUp() {
        validationService = new ImageValidationService();
    }

    @Test
    void acceptsValidJpegImage() throws Exception {
        byte[] jpegBytes = createImageBytes("jpg", 320, 240);
        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", jpegBytes);

        ValidatedImageMetadata metadata = validationService.validate(file);

        assertThat(metadata.format()).isEqualTo(SupportedImageFormat.JPEG);
        assertThat(metadata.contentType()).isEqualTo("image/jpeg");
        assertThat(metadata.sizeBytes()).isEqualTo(jpegBytes.length);
        assertThat(metadata.width()).isEqualTo(320);
        assertThat(metadata.height()).isEqualTo(240);
    }

    @Test
    void acceptsValidPngImage() throws Exception {
        byte[] pngBytes = createImageBytes("png", 128, 64);
        MockMultipartFile file = new MockMultipartFile("file", "diagram.PNG", "image/png", pngBytes);

        ValidatedImageMetadata metadata = validationService.validate(file);

        assertThat(metadata.format()).isEqualTo(SupportedImageFormat.PNG);
        assertThat(metadata.contentType()).isEqualTo("image/png");
        assertThat(metadata.sizeBytes()).isEqualTo(pngBytes.length);
        assertThat(metadata.width()).isEqualTo(128);
        assertThat(metadata.height()).isEqualTo(64);
    }

    @Test
    void acceptsValidSingleFrameGifImage() throws Exception {
        byte[] gifBytes = createImageBytes("gif", 96, 48);
        MockMultipartFile file = new MockMultipartFile("file", "static.gif", "image/gif", gifBytes);

        ValidatedImageMetadata metadata = validationService.validate(file);

        assertThat(metadata.format()).isEqualTo(SupportedImageFormat.GIF);
        assertThat(metadata.contentType()).isEqualTo("image/gif");
        assertThat(metadata.sizeBytes()).isEqualTo(gifBytes.length);
        assertThat(metadata.width()).isEqualTo(96);
        assertThat(metadata.height()).isEqualTo(48);
    }

    @Test
    void rejectsAnimatedMultiFrameGif() throws Exception {
        byte[] animatedGif = createAnimatedGifBytes(64, 64, 2);
        MockMultipartFile file = new MockMultipartFile("file", "animated.gif", "image/gif", animatedGif);

        assertThatThrownBy(() -> validationService.validate(file))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.ANIMATED_IMAGE_NOT_SUPPORTED);
    }

    @Test
    void rejectsEmptyFile() {
        MockMultipartFile emptyFile = new MockMultipartFile("file", "empty.jpg", "image/jpeg", new byte[0]);

        assertThatThrownBy(() -> validationService.validate(emptyFile))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.EMPTY_FILE);
    }

    @Test
    void rejectsOversizedFileBeforeReadingAllBytes() {
        long overLimit = ImageValidationService.MAX_FILE_SIZE_BYTES + 1;
        InputStream failingIfRead = new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("Stream should not be read when declared size exceeds 10 MB");
            }
        };

        assertThatThrownBy(() -> validationService.validate("huge.jpg", "image/jpeg", overLimit, failingIfRead))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FILE_TOO_LARGE);
    }

    @Test
    void rejectsOversizedMultipartFileWithoutOpeningStream() throws Exception {
        MultipartFile oversizedMultipart = mock(MultipartFile.class);
        when(oversizedMultipart.isEmpty()).thenReturn(false);
        when(oversizedMultipart.getSize()).thenReturn(ImageValidationService.MAX_FILE_SIZE_BYTES + 1);

        assertThatThrownBy(() -> validationService.validate(oversizedMultipart))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FILE_TOO_LARGE);

        verify(oversizedMultipart, never()).getInputStream();
    }

    @Test
    void rejectsDeclaredSizeSmallerThanActualStream() throws Exception {
        byte[] validPng = createImageBytes("png", 64, 64);
        long smallerDeclaredSize = validPng.length - 10L;

        assertThatThrownBy(() -> validationService.validate(
                "photo.png",
                "image/png",
                smallerDeclaredSize,
                new ByteArrayInputStream(validPng)))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.SIZE_MISMATCH);
    }

    @Test
    void rejectsDeclaredSizeLargerThanActualStream() throws Exception {
        byte[] validPng = createImageBytes("png", 64, 64);
        long largerDeclaredSize = validPng.length + 50L;

        assertThatThrownBy(() -> validationService.validate(
                "photo.png",
                "image/png",
                largerDeclaredSize,
                new ByteArrayInputStream(validPng)))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.SIZE_MISMATCH);
    }

    @Test
    void rejectsStreamExceedingHardMaxLimitEvenWhenDeclaredAtMax() throws Exception {
        byte[] pngHeader = createImageBytes("png", 16, 16);
        byte[] overTenMbStream = new byte[(int) ImageValidationService.MAX_FILE_SIZE_BYTES + 1];
        System.arraycopy(pngHeader, 0, overTenMbStream, 0, pngHeader.length);

        assertThatThrownBy(() -> validationService.validate(
                "max-plus-one.png",
                "image/png",
                ImageValidationService.MAX_FILE_SIZE_BYTES,
                new ByteArrayInputStream(overTenMbStream)))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FILE_TOO_LARGE);
    }

    @Test
    void rejectsUnsupportedExtension() throws Exception {
        byte[] jpegBytes = createImageBytes("jpg", 64, 64);
        MockMultipartFile exeFile = new MockMultipartFile("file", "payload.exe", "image/jpeg", jpegBytes);
        MockMultipartFile webpFile = new MockMultipartFile("file", "photo.webp", "image/webp", jpegBytes);

        assertThatThrownBy(() -> validationService.validate(exeFile))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.UNSUPPORTED_EXTENSION);

        assertThatThrownBy(() -> validationService.validate(webpFile))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.UNSUPPORTED_EXTENSION);
    }

    @Test
    void rejectsMimeMismatch() throws Exception {
        byte[] pngBytes = createImageBytes("png", 64, 64);
        MockMultipartFile mismatched = new MockMultipartFile("file", "photo.png", "image/jpeg", pngBytes);

        assertThatThrownBy(() -> validationService.validate(mismatched))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CONTENT_TYPE);
    }

    @Test
    void rejectsIncorrectMagicBytes() {
        byte[] fakeExecutable = "MZ\u0090\u0000not-really-a-jpeg-file".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile fakeJpg = new MockMultipartFile("file", "fake.jpg", "image/jpeg", fakeExecutable);

        assertThatThrownBy(() -> validationService.validate(fakeJpg))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MAGIC_BYTES_MISMATCH);
    }

    @Test
    void rejectsPngRenamedAsJpgWithMatchingMime() throws Exception {
        byte[] pngBytes = createImageBytes("png", 32, 32);
        MockMultipartFile disguisedPng = new MockMultipartFile("file", "disguised.jpg", "image/jpeg", pngBytes);

        assertThatThrownBy(() -> validationService.validate(disguisedPng))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MAGIC_BYTES_MISMATCH);
    }

    @Test
    void rejectsTruncatedJpegMissingEoiAndScanData() throws Exception {
        byte[] validJpg = createImageBytes("jpg", 200, 200);
        byte[] halfTruncated = Arrays.copyOf(validJpg, validJpg.length / 2);
        byte[] missingEoiByte = Arrays.copyOf(validJpg, validJpg.length - 1);

        MockMultipartFile truncatedHalfFile = new MockMultipartFile("file", "half.jpg", "image/jpeg", halfTruncated);
        MockMultipartFile missingEoiFile = new MockMultipartFile("file", "no-eoi.jpg", "image/jpeg", missingEoiByte);

        assertThatThrownBy(() -> validationService.validate(truncatedHalfFile))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CORRUPTED_IMAGE);

        assertThatThrownBy(() -> validationService.validate(missingEoiFile))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CORRUPTED_IMAGE);
    }

    @Test
    void rejectsTruncatedPng() throws Exception {
        byte[] validPng = createImageBytes("png", 120, 120);
        byte[] truncatedPng = Arrays.copyOf(validPng, 28);
        MockMultipartFile corrupted = new MockMultipartFile("file", "broken.png", "image/png", truncatedPng);

        assertThatThrownBy(() -> validationService.validate(corrupted))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CORRUPTED_IMAGE);
    }

    @Test
    void acceptsExactSixteenMegapixelBoundaryImage() throws Exception {
        byte[] boundaryPng = createImageBytes("png", 4096, 4096);
        MockMultipartFile boundaryFile = new MockMultipartFile("file", "boundary.png", "image/png", boundaryPng);

        ValidatedImageMetadata metadata = validationService.validate(boundaryFile);

        assertThat(metadata.width()).isEqualTo(4096);
        assertThat(metadata.height()).isEqualTo(4096);
    }

    @Test
    void rejectsWidthHeightAndSixteenMegapixelViolationsBeforeDecoding() {
        byte[] widePng = createFakePngWithDimensions(4097, 100);
        byte[] tallPng = createFakePngWithDimensions(100, 4097);
        byte[] overSixteenMpPng = createFakePngWithDimensions(5000, 5000);
        byte[] zeroWidthPng = createFakePngWithDimensions(0, 100);

        for (byte[] invalid : List.of(widePng, tallPng, overSixteenMpPng)) {
            MockMultipartFile file = new MockMultipartFile("file", "invalid-dim.png", "image/png", invalid);
            assertThatThrownBy(() -> validationService.validate(file))
                    .isInstanceOf(InvalidImageException.class)
                    .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_DIMENSIONS);
        }

        MockMultipartFile zeroDimFile = new MockMultipartFile("file", "zero.png", "image/png", zeroWidthPng);
        assertThatThrownBy(() -> validationService.validate(zeroDimFile))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isIn(ErrorCode.INVALID_DIMENSIONS, ErrorCode.CORRUPTED_IMAGE);
    }

    @Test
    void limitsConcurrentDecodesToTwoSimultaneousOperations() throws Exception {
        byte[] pngBytes = createImageBytes("png", 64, 64);
        CountDownLatch twoEntered = new CountDownLatch(2);
        CountDownLatch releaseGate = new CountDownLatch(1);
        AtomicInteger activeDecodes = new AtomicInteger();
        AtomicInteger maxConcurrentDecodes = new AtomicInteger();

        Semaphore trackingSemaphore = new Semaphore(ImageValidationService.MAX_CONCURRENT_DECODES, true) {
            @Override
            public void acquire() throws InterruptedException {
                super.acquire();
                int current = activeDecodes.incrementAndGet();
                maxConcurrentDecodes.accumulateAndGet(current, Math::max);
                twoEntered.countDown();
                if (!releaseGate.await(5, TimeUnit.SECONDS)) {
                    throw new AssertionError("Timed out waiting on decode gate");
                }
            }

            @Override
            public void release() {
                activeDecodes.decrementAndGet();
                super.release();
            }
        };

        ImageValidationService boundedService = new ImageValidationService(trackingSemaphore);
        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            List<Callable<ValidatedImageMetadata>> tasks = List.of(
                    () -> boundedService.validate(new MockMultipartFile("file", "1.png", "image/png", pngBytes)),
                    () -> boundedService.validate(new MockMultipartFile("file", "2.png", "image/png", pngBytes)),
                    () -> boundedService.validate(new MockMultipartFile("file", "3.png", "image/png", pngBytes)),
                    () -> boundedService.validate(new MockMultipartFile("file", "4.png", "image/png", pngBytes))
            );

            List<Future<ValidatedImageMetadata>> futures = new ArrayList<>();
            for (Callable<ValidatedImageMetadata> task : tasks) {
                futures.add(executor.submit(task));
            }

            assertThat(twoEntered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(maxConcurrentDecodes.get()).isEqualTo(2);
            assertThat(boundedService.availableDecodePermits()).isZero();

            releaseGate.countDown();
            for (Future<ValidatedImageMetadata> future : futures) {
                assertThat(future.get(5, TimeUnit.SECONDS).width()).isEqualTo(64);
            }
        }

        assertThat(maxConcurrentDecodes.get()).isEqualTo(2);
        assertThat(boundedService.availableDecodePermits()).isEqualTo(2);
    }

    @Test
    void releasesDecodePermitAfterDecodingFailure() throws Exception {
        byte[] validPng = createImageBytes("png", 64, 64);
        byte[] corruptedPng = Arrays.copyOf(validPng, 28);
        MockMultipartFile corrupted = new MockMultipartFile("file", "broken.png", "image/png", corruptedPng);

        assertThat(validationService.availableDecodePermits()).isEqualTo(2);

        assertThatThrownBy(() -> validationService.validate(corrupted))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CORRUPTED_IMAGE);

        assertThat(validationService.availableDecodePermits()).isEqualTo(2);
    }

    @Test
    void acceptsStreamReturningZeroBytesBeforeProvidingActualBytes() throws Exception {
        byte[] pngBytes = createImageBytes("png", 80, 60);
        InputStream zeroThenDataStream = new InputStream() {
            private int index = 0;
            private int headerZeroesRemaining = 2;
            private int bodyZeroesRemaining = 2;

            @Override
            public int read() {
                if (index >= pngBytes.length) {
                    return -1;
                }
                return pngBytes[index++] & 0xFF;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (len == 0) {
                    return 0;
                }
                if (index >= pngBytes.length) {
                    return -1;
                }
                if (index == 0 && headerZeroesRemaining > 0) {
                    headerZeroesRemaining--;
                    return 0;
                }
                if (index >= 12 && bodyZeroesRemaining > 0) {
                    bodyZeroesRemaining--;
                    return 0;
                }
                int toCopy = Math.min(Math.min(len, 7), pngBytes.length - index);
                System.arraycopy(pngBytes, index, b, off, toCopy);
                index += toCopy;
                return toCopy;
            }
        };

        ValidatedImageMetadata metadata = validationService.validate(
                "chunked.png",
                "image/png",
                pngBytes.length,
                zeroThenDataStream
        );

        assertThat(metadata.format()).isEqualTo(SupportedImageFormat.PNG);
        assertThat(metadata.sizeBytes()).isEqualTo(pngBytes.length);
        assertThat(metadata.width()).isEqualTo(80);
        assertThat(metadata.height()).isEqualTo(60);
    }

    @Test
    void terminatesSafelyWhenHeaderReadRepeatedlyReturnsZero() {
        AtomicInteger readCalls = new AtomicInteger();
        InputStream endlessZeroStream = new InputStream() {
            @Override
            public int read() {
                return 0;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                readCalls.incrementAndGet();
                return 0;
            }
        };

        assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                assertThatThrownBy(() -> validationService.validate(
                        "stalled-header.png",
                        "image/png",
                        128L,
                        endlessZeroStream))
                        .isInstanceOf(InvalidImageException.class)
                        .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.CORRUPTED_IMAGE)
        );
        assertThat(readCalls.get()).isEqualTo(ImageValidationService.MAX_CONSECUTIVE_ZERO_READS + 1);
    }

    @Test
    void terminatesSafelyWhenBodyReadRepeatedlyReturnsZero() throws Exception {
        byte[] validPng = createImageBytes("png", 64, 64);
        AtomicInteger bodyZeroCalls = new AtomicInteger();
        InputStream stalledBodyStream = new InputStream() {
            private int index = 0;

            @Override
            public int read() {
                return 0;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (index < 12) {
                    int toCopy = Math.min(len, 12 - index);
                    System.arraycopy(validPng, index, b, off, toCopy);
                    index += toCopy;
                    return toCopy;
                }
                bodyZeroCalls.incrementAndGet();
                return 0;
            }
        };

        assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                assertThatThrownBy(() -> validationService.validate(
                        "stalled-body.png",
                        "image/png",
                        validPng.length,
                        stalledBodyStream))
                        .isInstanceOf(InvalidImageException.class)
                        .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.CORRUPTED_IMAGE)
        );
        assertThat(bodyZeroCalls.get()).isEqualTo(ImageValidationService.MAX_CONSECUTIVE_ZERO_READS + 1);
    }

    @Test
    void validatesUploadIntentMetadataAndRejectsMismatchesOrOversizedMetadata() {
        SupportedImageFormat format = validationService.validateUploadMetadata("photo.JPG", "image/jpeg", 2048L);
        assertThat(format).isEqualTo(SupportedImageFormat.JPEG);

        assertThatThrownBy(() -> validationService.validateUploadMetadata("photo.png", "image/jpeg", 2048L))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CONTENT_TYPE);

        assertThatThrownBy(() -> validationService.validateUploadMetadata("doc.pdf", "application/pdf", 2048L))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.UNSUPPORTED_EXTENSION);

        assertThatThrownBy(() -> validationService.validateUploadMetadata(
                "huge.png", "image/png", ImageValidationService.MAX_FILE_SIZE_BYTES + 1))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FILE_TOO_LARGE);
    }

    private byte[] createImageBytes(String formatName, int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.BLUE);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, formatName, out);
        return out.toByteArray();
    }

    private byte[] createAnimatedGifBytes(int width, int height, int frameCount) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            writer.prepareWriteSequence(null);
            for (int i = 0; i < frameCount; i++) {
                BufferedImage frame = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                Graphics2D graphics = frame.createGraphics();
                graphics.setColor(i % 2 == 0 ? Color.BLUE : Color.GREEN);
                graphics.fillRect(0, 0, width, height);
                graphics.dispose();
                writer.writeToSequence(new IIOImage(frame, null, null), null);
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    private byte[] createFakePngWithDimensions(int width, int height) {
        ByteBuffer buf = ByteBuffer.allocate(33);
        buf.put(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        buf.putInt(13);
        buf.put("IHDR".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(width);
        buf.putInt(height);
        buf.put((byte) 8);
        buf.put((byte) 2);
        buf.put((byte) 0);
        buf.put((byte) 0);
        buf.put((byte) 0);
        buf.putInt(0);
        return buf.array();
    }
}
