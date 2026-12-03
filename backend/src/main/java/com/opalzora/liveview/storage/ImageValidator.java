package com.opalzora.liveview.storage;

import org.springframework.stereotype.Component;

/**
 * Accepts only genuine JPEG, PNG and WebP images up to 10 MB. The file's own signature decides the type
 * (never the extension), the declared Content-Type must agree with it, and the image dimensions are read from
 * the header and bounded, which blocks decompression bombs without decoding the image.
 */
@Component
public class ImageValidator {

    public static final int MAX_BYTES = 10 * 1024 * 1024;
    static final int MAX_SIDE = 16_384;
    static final long MAX_PIXELS = 120_000_000L;

    public record ImageInfo(String contentType, String extension, int width, int height) {}

    /** Either {@code info} (accepted) or {@code rejection} (a message safe to show to the admin). */
    public record Result(ImageInfo info, String rejection) {
        public boolean ok() {
            return info != null;
        }
    }

    public Result validate(byte[] d, String declaredContentType) {
        if (d == null || d.length == 0) return reject("The file is empty.");
        if (d.length > MAX_BYTES) return reject("The file is larger than 10 MB.");

        String type;
        String ext;
        int[] size;
        if (isJpeg(d)) {
            type = "image/jpeg";
            ext = "jpg";
            size = jpegSize(d);
        } else if (isPng(d)) {
            type = "image/png";
            ext = "png";
            size = pngSize(d);
        } else if (isWebp(d)) {
            type = "image/webp";
            ext = "webp";
            size = webpSize(d);
        } else {
            return reject("Only JPEG, PNG and WebP images are accepted.");
        }
        if (declaredContentType == null || !type.equals(declaredContentType.toLowerCase(java.util.Locale.ROOT).strip())) {
            return reject("The file type does not match its contents.");
        }
        if (size == null || size[0] <= 0 || size[1] <= 0) return reject("The file is not a valid image.");
        if (size[0] > MAX_SIDE || size[1] > MAX_SIDE || (long) size[0] * size[1] > MAX_PIXELS) return reject("The image dimensions are too large.");
        return new Result(new ImageInfo(type, ext, size[0], size[1]), null);
    }

    private static Result reject(String reason) {
        return new Result(null, reason);
    }

    // ------------------------------------------------------------------ signatures

    private static boolean isJpeg(byte[] d) {
        return d.length > 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF;
    }

    private static boolean isPng(byte[] d) {
        byte[] sig = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        if (d.length < 24) return false;
        for (int i = 0; i < sig.length; i++) if (d[i] != sig[i]) return false;
        return true;
    }

    private static boolean isWebp(byte[] d) {
        return d.length > 30 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
                && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P';
    }

    // ------------------------------------------------------------------ dimensions (header only)

    private static int[] pngSize(byte[] d) {
        // first chunk must be IHDR (length 13)
        if (!(d[12] == 'I' && d[13] == 'H' && d[14] == 'D' && d[15] == 'R')) return null;
        return new int[] {be32(d, 16), be32(d, 20)};
    }

    private static int[] jpegSize(byte[] d) {
        int i = 2;
        while (i + 3 < d.length) {
            if ((d[i] & 0xFF) != 0xFF) return null;
            int marker = d[i + 1] & 0xFF;
            if (marker == 0xFF) { // fill byte
                i++;
                continue;
            }
            if (marker == 0xD9 || marker == 0xDA) return null; // end of image or start of scan before any frame header
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD8)) { // markers without a length
                i += 2;
                continue;
            }
            int len = be16(d, i + 2);
            if (len < 2) return null;
            boolean frameHeader = marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
            if (frameHeader) {
                if (i + 8 >= d.length) return null;
                return new int[] {be16(d, i + 7), be16(d, i + 5)}; // width, height
            }
            i += 2 + len;
        }
        return null;
    }

    private static int[] webpSize(byte[] d) {
        String chunk = new String(d, 12, 4, java.nio.charset.StandardCharsets.US_ASCII);
        switch (chunk) {
            case "VP8 ":
                if (d.length < 30 || (d[23] & 0xFF) != 0x9D || (d[24] & 0xFF) != 0x01 || (d[25] & 0xFF) != 0x2A) return null;
                return new int[] {le16(d, 26) & 0x3FFF, le16(d, 28) & 0x3FFF};
            case "VP8L":
                if ((d[20] & 0xFF) != 0x2F) return null;
                long bits = (d[21] & 0xFFL) | (d[22] & 0xFFL) << 8 | (d[23] & 0xFFL) << 16 | (d[24] & 0xFFL) << 24;
                return new int[] {(int) (bits & 0x3FFF) + 1, (int) ((bits >> 14) & 0x3FFF) + 1};
            case "VP8X":
                return new int[] {le24(d, 24) + 1, le24(d, 27) + 1};
            default:
                return null;
        }
    }

    private static int be16(byte[] d, int o) {
        return (d[o] & 0xFF) << 8 | (d[o + 1] & 0xFF);
    }

    private static int be32(byte[] d, int o) {
        long v = (d[o] & 0xFFL) << 24 | (d[o + 1] & 0xFFL) << 16 | (d[o + 2] & 0xFFL) << 8 | (d[o + 3] & 0xFFL);
        return v > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) v;
    }

    private static int le16(byte[] d, int o) {
        return (d[o] & 0xFF) | (d[o + 1] & 0xFF) << 8;
    }

    private static int le24(byte[] d, int o) {
        return (d[o] & 0xFF) | (d[o + 1] & 0xFF) << 8 | (d[o + 2] & 0xFF) << 16;
    }
}
