package com.dsports.catalog.media;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageProcessorTest {

    private static byte[] encode(BufferedImage image, String format) throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    private static BufferedImage solid(int w, int h, Color color, int type) {
        var image = new BufferedImage(w, h, type);
        var g = image.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.dispose();
        return image;
    }

    private static BufferedImage read(byte[] bytes) throws Exception {
        return ImageIO.read(new ByteArrayInputStream(bytes));
    }

    @Test
    void jpegBecomesThreeSizesAndNeverUpscales() throws Exception {
        var result = ImageProcessor.process(encode(solid(2400, 1200, Color.RED, BufferedImage.TYPE_INT_RGB), "jpg"));

        assertThat(result.contentType()).isEqualTo("image/jpeg");
        var full = read(result.sizes().get(ImageProcessor.Size.FULL));
        var card = read(result.sizes().get(ImageProcessor.Size.CARD));
        var thumb = read(result.sizes().get(ImageProcessor.Size.THUMB));
        assertThat(full.getWidth()).isEqualTo(1600);
        assertThat(full.getHeight()).isEqualTo(800);
        assertThat(card.getWidth()).isEqualTo(600);
        assertThat(thumb.getWidth()).isEqualTo(200);
        assertThat(result.width()).isEqualTo(1600);

        var small = ImageProcessor.process(encode(solid(100, 80, Color.BLUE, BufferedImage.TYPE_INT_RGB), "png"));
        assertThat(read(small.sizes().get(ImageProcessor.Size.FULL)).getWidth()).isEqualTo(100);
    }

    @Test
    void opaquePngIsStoredAsJpegButTransparentPngStaysPng() throws Exception {
        var opaque = ImageProcessor.process(encode(solid(300, 300, Color.GREEN, BufferedImage.TYPE_INT_RGB), "png"));
        assertThat(opaque.contentType()).isEqualTo("image/jpeg");

        var transparent = solid(300, 300, new Color(0, 0, 0, 0), BufferedImage.TYPE_INT_ARGB);
        var kept = ImageProcessor.process(encode(transparent, "png"));
        assertThat(kept.contentType()).isEqualTo("image/png");
        assertThat(read(kept.sizes().get(ImageProcessor.Size.CARD)).getColorModel().hasAlpha()).isTrue();
    }

    @Test
    void svgIsRefusedEvenWhenNamedAsAPicture() {
        var svg = "<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> ImageProcessor.process(svg)).isInstanceOf(MediaRejectedException.class).hasMessageContaining("JPEG or PNG");
    }

    @Test
    void disguisedFilesAreRefusedByTheirContent() throws Exception {
        assertThatThrownBy(() -> ImageProcessor.process(encode(solid(10, 10, Color.RED, BufferedImage.TYPE_INT_RGB), "gif"))).isInstanceOf(MediaRejectedException.class);
        assertThatThrownBy(() -> ImageProcessor.process("MZ\u0090\u0000not really a photo".getBytes(StandardCharsets.ISO_8859_1))).isInstanceOf(MediaRejectedException.class);
        assertThatThrownBy(() -> ImageProcessor.process("<html><body>hi</body></html>".getBytes(StandardCharsets.UTF_8))).isInstanceOf(MediaRejectedException.class);
        assertThatThrownBy(() -> ImageProcessor.process(new byte[0])).isInstanceOf(MediaRejectedException.class);
    }

    @Test
    void aJpegSignatureWithGarbageAfterItIsRefusedAsDamaged() {
        var fake = new byte[200];
        fake[0] = (byte) 0xFF;
        fake[1] = (byte) 0xD8;
        fake[2] = (byte) 0xFF;
        assertThatThrownBy(() -> ImageProcessor.process(fake)).isInstanceOf(MediaRejectedException.class);
    }

    @Test
    void filesOverFiveMegabytesAreRefusedBeforeAnyDecoding() {
        var big = new byte[ImageProcessor.MAX_BYTES + 1];
        big[0] = (byte) 0xFF;
        big[1] = (byte) 0xD8;
        big[2] = (byte) 0xFF;
        assertThatThrownBy(() -> ImageProcessor.process(big)).isInstanceOf(MediaRejectedException.class).hasMessageContaining("5 MB");
    }

    @Test
    void sizeOverTheLimitIsRefusedFromTheHeaderAlone() throws Exception {
        var wide = ImageProcessor.MAX_EDGE_PIXELS + 1;
        assertThatThrownBy(() -> ImageProcessor.process(encode(solid(wide, 8, Color.WHITE, BufferedImage.TYPE_INT_RGB), "png")))
            .isInstanceOf(MediaRejectedException.class).hasMessageContaining("too large");
        // Exactly at the limit is fine.
        assertThat(ImageProcessor.process(encode(solid(ImageProcessor.MAX_EDGE_PIXELS, 4, Color.WHITE, BufferedImage.TYPE_INT_RGB), "png")).width()).isEqualTo(1600);
    }

    @Test
    void decompressionBombIsRefusedWithoutDecodingIt() throws Exception {
        // A real PNG header that claims 60000 x 60000 pixels followed by a few bytes of data: tiny file, enormous picture.
        var png = new ByteArrayOutputStream();
        png.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        var ihdr = new ByteArrayOutputStream();
        var d = new java.io.DataOutputStream(ihdr);
        d.writeInt(60000);
        d.writeInt(60000);
        d.write(new byte[]{8, 0, 0, 0, 0});
        chunk(png, "IHDR", ihdr.toByteArray());
        chunk(png, "IDAT", new byte[]{0x78, (byte) 0x9C, 0x63, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01});
        chunk(png, "IEND", new byte[0]);
        var bomb = png.toByteArray();
        assertThat(bomb.length).isLessThan(200);

        assertThatThrownBy(() -> ImageProcessor.process(bomb)).isInstanceOf(MediaRejectedException.class).hasMessageContaining("too large");
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) throws Exception {
        var d = new java.io.DataOutputStream(out);
        d.writeInt(data.length);
        var typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        d.write(typeBytes);
        d.write(data);
        var crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        d.writeInt((int) crc.getValue());
    }

    /** A JPEG with an EXIF block (orientation 6 plus a text that stands in for GPS coordinates), inserted right after the start marker. */
    private static byte[] jpegWithExif(BufferedImage image, int orientation, String secret) throws Exception {
        var plain = encode(image, "jpg");
        var tiff = new ByteArrayOutputStream();
        var t = new java.io.DataOutputStream(tiff);
        t.writeBytes("MM");
        t.writeShort(42);
        t.writeInt(8);
        t.writeShort(2);
        t.writeShort(0x0112);
        t.writeShort(3);
        t.writeInt(1);
        t.writeShort(orientation);
        t.writeShort(0);
        var secretBytes = secret.getBytes(StandardCharsets.US_ASCII);
        t.writeShort(0x010E);
        t.writeShort(2);
        t.writeInt(secretBytes.length);
        t.writeInt(8 + 2 + 24 + 4);
        t.writeInt(0);
        t.write(secretBytes);
        var app1 = new ByteArrayOutputStream();
        app1.write("Exif\0\0".getBytes(StandardCharsets.US_ASCII));
        app1.write(tiff.toByteArray());
        var segment = app1.toByteArray();
        var out = new ByteArrayOutputStream();
        out.write(plain, 0, 2);
        out.write(0xFF);
        out.write(0xE1);
        out.write((segment.length + 2) >> 8);
        out.write((segment.length + 2) & 0xFF);
        out.write(segment);
        out.write(plain, 2, plain.length - 2);
        return out.toByteArray();
    }

    @Test
    void cameraAndLocationDataIsRemovedAndRotationIsApplied() throws Exception {
        var secret = "GPS-51.5074N-0.1278W-OWNER-JANE";
        var source = jpegWithExif(solid(400, 200, Color.ORANGE, BufferedImage.TYPE_INT_RGB), 6, secret);
        assertThat(new String(source, StandardCharsets.ISO_8859_1)).contains(secret).contains("Exif");
        assertThat(ExifOrientation.read(source)).isEqualTo(6);

        var result = ImageProcessor.process(source);

        for (var bytes : result.sizes().values()) {
            var text = new String(bytes, StandardCharsets.ISO_8859_1);
            assertThat(text).doesNotContain(secret).doesNotContain("Exif").doesNotContain("GPS");
            assertThat(ExifOrientation.read(bytes)).isEqualTo(1);
        }
        var full = read(result.sizes().get(ImageProcessor.Size.FULL));
        // Rotated 90 degrees: the 400 x 200 landscape becomes 200 x 400 portrait.
        assertThat(full.getWidth()).isEqualTo(200);
        assertThat(full.getHeight()).isEqualTo(400);
    }

    @Test
    void everyOrientationMovesTheTopLeftCornerToTheRightPlace() {
        var image = new BufferedImage(4, 2, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 4; x++) {
            for (int y = 0; y < 2; y++) {
                image.setRGB(x, y, Color.WHITE.getRGB());
            }
        }
        image.setRGB(0, 0, Color.RED.getRGB());
        // For each orientation: the resulting size and where the red top-left pixel must end up.
        record Case(int orientation, int w, int h, int x, int y) { }
        var cases = new Case[]{
            new Case(2, 4, 2, 3, 0), new Case(3, 4, 2, 3, 1), new Case(4, 4, 2, 0, 1),
            new Case(5, 2, 4, 0, 0), new Case(6, 2, 4, 1, 0), new Case(7, 2, 4, 1, 3), new Case(8, 2, 4, 0, 3),
        };
        for (var c : cases) {
            var out = ImageProcessor.applyOrientation(image, c.orientation());
            assertThat(out.getWidth()).as("width for %d", c.orientation()).isEqualTo(c.w());
            assertThat(out.getHeight()).as("height for %d", c.orientation()).isEqualTo(c.h());
            assertThat(new Color(out.getRGB(c.x(), c.y())).getRed()).as("red corner for %d", c.orientation()).isGreaterThan(200);
            assertThat(new Color(out.getRGB(c.x(), c.y())).getGreen()).as("red corner for %d", c.orientation()).isLessThan(60);
        }
    }
}
