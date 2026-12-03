package com.opalzora.liveview.support;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;
import javax.imageio.ImageIO;

/** Small, genuine image files and crafted headers for upload tests. */
public final class TestImages {

    private TestImages() {}

    public static byte[] png(int w, int h) {
        return encode(w, h, "png", BufferedImage.TYPE_INT_ARGB);
    }

    public static byte[] jpeg(int w, int h) {
        return encode(w, h, "jpg", BufferedImage.TYPE_INT_RGB);
    }

    /** A real 1x1 lossless WebP. */
    public static byte[] webp() {
        return Base64.getDecoder().decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==");
    }

    private static byte[] encode(int w, int h, String format, int type) {
        BufferedImage img = new BufferedImage(w, h, type);
        for (int x = 0; x < w; x++) for (int y = 0; y < h; y++) img.setRGB(x, y, 0xFF000000 | (x * 40) << 16 | (y * 40) << 8 | 0x80);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(img, format, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A JPEG-looking header declaring huge dimensions (what a decompression bomb looks like). */
    public static byte[] jpegDeclaring(int w, int h) {
        byte[] b = new byte[64];
        int[] head = {0xFF, 0xD8, 0xFF, 0xC0, 0x00, 0x11, 0x08, h >> 8, h & 0xFF, w >> 8, w & 0xFF, 0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01};
        for (int i = 0; i < head.length; i++) b[i] = (byte) head[i];
        return b;
    }

    public static byte[] pngDeclaring(int w, int h) {
        byte[] b = new byte[40];
        int[] sig = {0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 'I', 'H', 'D', 'R',
                w >>> 24, (w >> 16) & 0xFF, (w >> 8) & 0xFF, w & 0xFF, h >>> 24, (h >> 16) & 0xFF, (h >> 8) & 0xFF, h & 0xFF};
        for (int i = 0; i < sig.length; i++) b[i] = (byte) sig[i];
        return b;
    }

    /** Bytes that are not an image at all, dressed up with an image file name and type by the caller. */
    public static byte[] notAnImage() {
        return "<?php echo 'not an image'; ?>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
}
