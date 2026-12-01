package com.dsports.catalog.media;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Map;

/**
 * Turns an uploaded file into safe, web-sized pictures, using only the JDK.
 * <ul>
 *   <li>The format is decided from the first bytes of the file, never from its name or declared type; only JPEG and PNG pass (SVG and everything else is refused).</li>
 *   <li>The pixel size is read from the file header and checked BEFORE the picture is decoded, so a tiny file that expands into a huge image is refused cheaply.</li>
 *   <li>The picture is decoded and written out again without any metadata, which removes EXIF (camera, GPS, owner) and any data hidden in extra chunks.
 *       A phone photo's rotation flag is applied first so it does not turn sideways.</li>
 *   <li>Three sizes are produced: thumbnail, card and full.</li>
 * </ul>
 */
public final class ImageProcessor {

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public static final int MAX_EDGE_PIXELS = 6000;
    static final int FULL_EDGE = 1600;
    static final int CARD_EDGE = 600;
    static final int THUMB_EDGE = 200;
    private static final float JPEG_QUALITY = 0.85f;

    public enum Size {
        THUMB(THUMB_EDGE), CARD(CARD_EDGE), FULL(FULL_EDGE);

        private final int edge;

        Size(int edge) {
            this.edge = edge;
        }

        public int edge() {
            return edge;
        }
    }

    /** The result: the same picture in three sizes, in one format. */
    public record Processed(String contentType, String extension, int width, int height, Map<Size, byte[]> sizes) {
    }

    private ImageProcessor() {
    }

    public static Processed process(byte[] original) {
        if (original == null || original.length == 0) {
            throw new MediaRejectedException("That file is empty. Please choose a photo.");
        }
        if (original.length > MAX_BYTES) {
            throw new MediaRejectedException("That photo is larger than 5 MB. Please choose a smaller one.");
        }
        var format = sniff(original);
        var header = readDimensions(original, format);
        if (header[0] > MAX_EDGE_PIXELS || header[1] > MAX_EDGE_PIXELS) {
            throw new MediaRejectedException("That photo is too large (more than " + MAX_EDGE_PIXELS + " pixels on a side). Please use a smaller one.");
        }
        var decoded = decode(original, format);
        if (format == Format.JPEG) {
            decoded = applyOrientation(decoded, ExifOrientation.read(original));
        }
        boolean keepAlpha = format == Format.PNG && decoded.getColorModel().hasAlpha() && hasTransparentPixel(decoded);
        var outFormat = keepAlpha ? Format.PNG : Format.JPEG;
        var sizes = new java.util.EnumMap<Size, byte[]>(Size.class);
        for (var size : Size.values()) {
            sizes.put(size, encode(scaleToFit(decoded, size.edge(), keepAlpha), outFormat));
        }
        var full = scaledDimensions(decoded.getWidth(), decoded.getHeight(), FULL_EDGE);
        return new Processed(outFormat.contentType, outFormat.extension, full[0], full[1], sizes);
    }

    private enum Format {
        JPEG("image/jpeg", "jpg", "jpeg"), PNG("image/png", "png", "png");

        final String contentType;
        final String extension;
        final String readerName;

        Format(String contentType, String extension, String readerName) {
            this.contentType = contentType;
            this.extension = extension;
            this.readerName = readerName;
        }
    }

    private static Format sniff(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return Format.JPEG;
        }
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
            && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) {
            return Format.PNG;
        }
        throw new MediaRejectedException("Please upload a JPEG or PNG photo. Other file types, including SVG, are not accepted.");
    }

    /** Width and height from the file header only; nothing is decoded. */
    private static int[] readDimensions(byte[] data, Format format) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            var reader = readerFor(format);
            try {
                reader.setInput(in, true, true);
                return new int[]{reader.getWidth(0), reader.getHeight(0)};
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            throw new MediaRejectedException("We could not read that photo. It may be damaged. Please try another one.");
        }
    }

    private static BufferedImage decode(byte[] data, Format format) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            var reader = readerFor(format);
            try {
                reader.setInput(in, true, true);
                var image = reader.read(0);
                if (image == null) {
                    throw new MediaRejectedException("We could not read that photo. Please try another one.");
                }
                return image;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof MediaRejectedException m) {
                throw m;
            }
            throw new MediaRejectedException("We could not read that photo. It may be damaged or in an unusual colour format. Please try another one.");
        }
    }

    private static ImageReader readerFor(Format format) {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(format.readerName);
        if (!readers.hasNext()) {
            throw new MediaRejectedException("This kind of photo cannot be processed right now.");
        }
        return readers.next();
    }

    private static boolean hasTransparentPixel(BufferedImage image) {
        var raster = image.getAlphaRaster();
        if (raster == null) {
            return false;
        }
        int[] row = new int[raster.getWidth() * raster.getNumBands()];
        int alphaBand = raster.getNumBands() - 1;
        for (int y = 0; y < raster.getHeight(); y++) {
            raster.getPixels(0, y, raster.getWidth(), 1, row);
            for (int x = 0; x < raster.getWidth(); x++) {
                if (row[x * raster.getNumBands() + alphaBand] < 255) {
                    return true;
                }
            }
        }
        return false;
    }

    static int[] scaledDimensions(int width, int height, int maxEdge) {
        int longest = Math.max(width, height);
        if (longest <= maxEdge) {
            return new int[]{width, height};
        }
        double ratio = (double) maxEdge / longest;
        return new int[]{Math.max(1, (int) Math.round(width * ratio)), Math.max(1, (int) Math.round(height * ratio))};
    }

    private static BufferedImage scaleToFit(BufferedImage source, int maxEdge, boolean alpha) {
        var target = scaledDimensions(source.getWidth(), source.getHeight(), maxEdge);
        var type = alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        var current = source;
        // Halve repeatedly while the picture is more than twice the target, then do the last step: much sharper than one big jump.
        while (current.getWidth() / 2 >= target[0] && current.getHeight() / 2 >= target[1]) {
            current = draw(current, current.getWidth() / 2, current.getHeight() / 2, type);
        }
        if (current.getWidth() != target[0] || current.getHeight() != target[1] || current.getType() != type) {
            current = draw(current, target[0], target[1], type);
        }
        return current;
    }

    private static BufferedImage draw(BufferedImage source, int width, int height, int type) {
        var out = new BufferedImage(width, height, type);
        Graphics2D g = out.createGraphics();
        try {
            if (type == BufferedImage.TYPE_INT_RGB) {
                g.setColor(java.awt.Color.WHITE);
                g.fillRect(0, 0, width, height);
            }
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(source, 0, 0, width, height, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    /** Applies EXIF orientation 1-8 so the picture looks right once the flag is stripped. */
    static BufferedImage applyOrientation(BufferedImage image, int orientation) {
        if (orientation <= 1 || orientation > 8) {
            return image;
        }
        int w = image.getWidth();
        int h = image.getHeight();
        boolean swap = orientation >= 5;
        var transform = new AffineTransform();
        switch (orientation) {
            case 2 -> { transform.scale(-1, 1); transform.translate(-w, 0); }
            case 3 -> { transform.translate(w, h); transform.rotate(Math.PI); }
            case 4 -> { transform.scale(1, -1); transform.translate(0, -h); }
            case 5 -> { transform.rotate(-Math.PI / 2); transform.scale(-1, 1); }
            case 6 -> { transform.translate(h, 0); transform.rotate(Math.PI / 2); }
            case 7 -> { transform.scale(-1, 1); transform.translate(-h, 0); transform.translate(0, w); transform.rotate(3 * Math.PI / 2); }
            default -> { transform.translate(0, w); transform.rotate(3 * Math.PI / 2); }
        }
        var out = new BufferedImage(swap ? h : w, swap ? w : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, out.getWidth(), out.getHeight());
            g.drawImage(image, transform, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static byte[] encode(BufferedImage image, Format format) {
        var writers = ImageIO.getImageWritersByFormatName(format.readerName);
        if (!writers.hasNext()) {
            throw new MediaRejectedException("This kind of photo cannot be processed right now.");
        }
        ImageWriter writer = writers.next();
        try (var bytes = new ByteArrayOutputStream(); var out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (format == Format.JPEG) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(JPEG_QUALITY);
                param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
            }
            // No metadata object is passed, so nothing from the original (EXIF, GPS, text chunks) is written.
            writer.write(null, new IIOImage(image, null, null), param);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new MediaRejectedException("We could not process that photo. Please try another one.");
        } finally {
            writer.dispose();
        }
    }
}
