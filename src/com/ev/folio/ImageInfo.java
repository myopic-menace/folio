package com.ev.folio;

/** Reads an image's type and pixel size from its header, without decoding it. Pure Java. */
final class ImageInfo {
    String type;      // "jpeg", "png", "gif", "webp" or null
    int w, h;
    boolean alphaChannel;   // PNG colour type carries alpha or a tRNS chunk may

    static ImageInfo of(byte[] b) {
        ImageInfo i = new ImageInfo();
        try {
            if (b.length > 24 && (b[0] & 255) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
                i.type = "png";
                i.w = be32(b, 16); i.h = be32(b, 20);
                int ct = b[25] & 255;
                i.alphaChannel = ct == 4 || ct == 6 || ct == 3;   // palette images may use tRNS
            } else if (b.length > 4 && (b[0] & 255) == 0xFF && (b[1] & 255) == 0xD8) {
                i.type = "jpeg";
                int p = 2;
                while (p + 9 < b.length) {
                    if ((b[p] & 255) != 0xFF) { p++; continue; }
                    int m = b[p + 1] & 255;
                    if (m == 0xFF) { p++; continue; }
                    if (m == 0xD8 || (m >= 0xD0 && m <= 0xD7) || m == 0x01) { p += 2; continue; }
                    int len = ((b[p + 2] & 255) << 8) | (b[p + 3] & 255);
                    if (m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
                        i.h = ((b[p + 5] & 255) << 8) | (b[p + 6] & 255);
                        i.w = ((b[p + 7] & 255) << 8) | (b[p + 8] & 255);
                        break;
                    }
                    if (m == 0xDA) break;
                    p += 2 + len;
                }
            } else if (b.length > 10 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F') {
                i.type = "gif";
                i.w = (b[6] & 255) | ((b[7] & 255) << 8); i.h = (b[8] & 255) | ((b[9] & 255) << 8);
            } else if (b.length > 30 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
                i.type = "webp";
                String fmt = new String(b, 12, 4, "US-ASCII");
                if (fmt.equals("VP8 ")) { i.w = ((b[26] & 255) | ((b[27] & 255) << 8)) & 0x3FFF; i.h = ((b[28] & 255) | ((b[29] & 255) << 8)) & 0x3FFF; }
                else if (fmt.equals("VP8L")) {
                    int v = (b[21] & 255) | ((b[22] & 255) << 8) | ((b[23] & 255) << 16) | ((b[24] & 255) << 24);
                    i.w = (v & 0x3FFF) + 1; i.h = ((v >> 14) & 0x3FFF) + 1;
                } else if (fmt.equals("VP8X")) {
                    i.w = 1 + ((b[24] & 255) | ((b[25] & 255) << 8) | ((b[26] & 255) << 16));
                    i.h = 1 + ((b[27] & 255) | ((b[28] & 255) << 8) | ((b[29] & 255) << 16));
                }
            }
        } catch (Exception ignored) {}
        return i;
    }

    /**
     * Which way a JPEG has to be turned to stand upright, from its camera data (EXIF): 1 = as it is, 3 = upside down,
     * 6 and 8 = on its side, the others mirrored as well. 1 for anything else, and for camera data that is cut short.
     */
    static int orientation(byte[] j) {
        if (j == null || j.length < 4 || (j[0] & 255) != 0xFF || (j[1] & 255) != 0xD8) return 1;
        int i = 2;
        while (i + 4 <= j.length && (j[i] & 255) == 0xFF) {
            int mk = j[i + 1] & 255;
            if (mk == 0xFF) { i++; continue; }                     // fill byte
            if (mk == 0xDA || mk == 0xD9) return 1;
            int len = ((j[i + 2] & 255) << 8) | (j[i + 3] & 255);
            if (len < 2) return 1;
            if (mk == 0xE1 && i + 18 <= j.length && j[i + 4] == 'E' && j[i + 5] == 'x' && j[i + 6] == 'i' && j[i + 7] == 'f') {
                int t = i + 10;                                    // offsets count from here
                boolean le = j[t] == 'I';
                long ifd = t + n(j, t + 4, 4, le);
                if (ifd + 2 > j.length) return 1;
                int count = (int) n(j, (int) ifd, 2, le);
                for (int e = 0; e < count; e++) {
                    long at = ifd + 2 + e * 12L;
                    if (at + 12 > j.length) return 1;
                    if (n(j, (int) at, 2, le) != 0x0112) continue;
                    int o = (int) n(j, (int) at + 8, 2, le);
                    return o >= 1 && o <= 8 ? o : 1;
                }
                return 1;
            }
            i += 2 + len;
        }
        return 1;
    }

    private static long n(byte[] b, int at, int bytes, boolean le) {
        long v = 0;
        for (int k = 0; k < bytes; k++) v = v << 8 | (b[at + (le ? bytes - 1 - k : k)] & 255);
        return v;
    }

    static int be32(byte[] b, int o) { return ((b[o] & 255) << 24) | ((b[o + 1] & 255) << 16) | ((b[o + 2] & 255) << 8) | (b[o + 3] & 255); }
}
