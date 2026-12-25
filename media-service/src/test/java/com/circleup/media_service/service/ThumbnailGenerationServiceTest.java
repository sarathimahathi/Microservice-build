package com.circleup.media_service.service;

import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.service.ThumbnailGenerationService.GeneratedThumbnail;
import com.circleup.media_service.service.ThumbnailGenerationService.ThumbnailGenerationException;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ThumbnailGenerationServiceTest {

    private final ThumbnailGenerationService service = new ThumbnailGenerationService();

    @Test
    void generatesAspectPreservingThumbnailsForLargeLandscapeJpeg() throws Exception {
        byte[] jpegBytes = createImageBytes("jpg", 1600, 800);

        List<GeneratedThumbnail> thumbnails = service.generateThumbnails(jpegBytes, SupportedImageFormat.JPEG);

        assertThat(thumbnails).hasSize(3);
        assertVariant(thumbnails.get(0), ThumbnailVariant.SMALL, "image/jpeg", 200, 100);
        assertVariant(thumbnails.get(1), ThumbnailVariant.MEDIUM, "image/jpeg", 600, 300);
        assertVariant(thumbnails.get(2), ThumbnailVariant.LARGE, "image/jpeg", 1200, 600);
    }

    @Test
    void avoidsUpscalingSmallPngAndConvertsStaticGifToPng() throws Exception {
        byte[] smallPng = createImageBytes("png", 120, 80);
        List<GeneratedThumbnail> pngThumbs = service.generateThumbnails(smallPng, SupportedImageFormat.PNG);

        for (GeneratedThumbnail thumb : pngThumbs) {
            assertThat(thumb.contentType()).isEqualTo("image/png");
            assertThat(thumb.width()).isEqualTo(120);
            assertThat(thumb.height()).isEqualTo(80);
            assertThat(thumb.bytes()).isNotEmpty();
        }

        byte[] staticGif = createImageBytes("gif", 400, 200);
        List<GeneratedThumbnail> gifThumbs = service.generateThumbnails(staticGif, SupportedImageFormat.GIF);
        assertVariant(gifThumbs.get(0), ThumbnailVariant.SMALL, "image/png", 200, 100);
        assertVariant(gifThumbs.get(1), ThumbnailVariant.MEDIUM, "image/png", 400, 200);
        assertVariant(gifThumbs.get(2), ThumbnailVariant.LARGE, "image/png", 400, 200);
    }

    @Test
    void rejectsEmptyOrCorruptInputBytes() {
        assertThatThrownBy(() -> service.generateThumbnails(new byte[0], SupportedImageFormat.PNG))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.generateThumbnails("not-an-image".getBytes(), SupportedImageFormat.JPEG))
                .isInstanceOf(ThumbnailGenerationException.class);
    }

    private void assertVariant(
            GeneratedThumbnail thumb,
            ThumbnailVariant expectedVariant,
            String expectedMime,
            int expectedWidth,
            int expectedHeight
    ) {
        assertThat(thumb.variant()).isEqualTo(expectedVariant);
        assertThat(thumb.contentType()).isEqualTo(expectedMime);
        assertThat(thumb.width()).isEqualTo(expectedWidth);
        assertThat(thumb.height()).isEqualTo(expectedHeight);
        assertThat(thumb.bytes().length).isGreaterThan(0);
    }

    private byte[] createImageBytes(String formatName, int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.DARK_GRAY);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, formatName, out);
        return out.toByteArray();
    }
}
