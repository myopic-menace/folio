package com.ev.folio;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * PNG files: their chunks, the data in them that isn't the picture, and a lossless re-pack that writes the same
 * pixels as compactly as PNG allows (a palette when there are few colours, grey when there is no colour, no alpha
 * channel when nothing is see-through, the best filter for every row, maximum compression). Pure Java: the pixels
 * come from {@link EpubOptimizer.Images#pixels}, and every re-pack is decoded again and compared pixel by pixel.
 */
final class Png {
    private Png() {}

    static final byte[] SIG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    static final int IHDR = type("IHDR"), PLTE = type("PLTE"), IDAT = type("IDAT"), IEND = type("IEND"), TRNS = type("tRNS"),
            ACTL = type("acTL"), ICCP = type("iCCP"), CHRM = type("cHRM"), GAMA = type("gAMA"), SRGB = type("sRGB");
    /** Text, dates, camera data, signatures and Apple's decoding hints: none of it is the picture. */
    static final int[] META = {type("tEXt"), type("zTXt"), type("iTXt"), type("tIME"), type("eXIf"), type("dSIG"), type("iDOT")};
    /** A re-pack is kept when it is at least this much smaller. */
    static final double MIN_GAIN = 0.05;
    static final int MIN_GAIN_BYTES = 2048;

    static int type(String s) { byte[] b = s.getBytes(StandardCharsets.US_ASCII); return ((b[0] & 255) << 24) | ((b[1] & 255) << 16) | ((b[2] & 255) << 8) | (b[3] & 255); }

    static boolean isPng(byte[] b) {
        if (b == null || b.length < 8 + 25) return false;
        for (int i = 0; i < 8; i++) if (b[i] != SIG[i]) return false;
        return true;
    }

    /** The chunks as {offset of the length field, data length, type}, ending with IEND; null when it isn't a whole PNG. */
    static List<int[]> chunks(byte[] b) {
        if (!isPng(b)) return null;
        List<int[]> out = new ArrayList<>();
        int i = 8;
        while (i + 12 <= b.length) {
            long len = u32(b, i);
            if (len > b.length - i - 12L) return null;
            int t = (int) u32(b, i + 4);
            out.add(new int[]{i, (int) len, t});
            i += 12 + (int) len;
            if (t == IEND) return out.get(0)[2] == IHDR ? out : null;
        }
        return null;
    }

    static boolean animated(byte[] b) {
        List<int[]> cs = chunks(b);
        if (cs == null) return false;
        for (int[] c : cs) if (c[2] == ACTL) return true;
        return false;
    }

    /** The PNG without text, dates, camera data and anything after its end; null when there is nothing to drop. */
    static byte[] strip(byte[] b) {
        List<int[]> cs = chunks(b);
        if (cs == null) return null;
        int[] last = cs.get(cs.size() - 1);
        boolean any = last[0] + 12 + last[1] < b.length;
        ByteArrayOutputStream o = new ByteArrayOutputStream(b.length);
        o.write(b, 0, 8);
        for (int[] c : cs) {
            if (meta(c[2])) { any = true; continue; }
            o.write(b, c[0], 12 + c[1]);
        }
        return any ? o.toByteArray() : null;
    }

    static boolean meta(int t) { for (int m : META) if (m == t) return true; return false; }

    // =====================================================================================
    /**
     * The same picture packed as tightly as PNG allows, or null when that isn't worth it ({@link #MIN_GAIN}),
     * can't be done safely (16 bits a channel, animation, colour profiles, more than
     * {@link EpubOptimizer#MAX_PACK_PIXELS} pixels) or wouldn't decode to exactly the same pixels.
     * See-through pixels count as the same whatever colour they carry: they show nothing.
     */
    static byte[] pack(byte[] src, EpubOptimizer.Images img) {
        try { return packOrNull(src, img); } catch (OutOfMemoryError e) { return null; } catch (RuntimeException e) { return null; }
    }

    private static byte[] packOrNull(byte[] src, EpubOptimizer.Images img) {
        List<int[]> cs = chunks(src);
        if (cs == null || cs.get(0)[1] != 13) return null;
        int w = (int) u32(src, 16), h = (int) u32(src, 20), depth = src[24] & 255;
        if (w <= 0 || h <= 0 || (long) w * h > EpubOptimizer.MAX_PACK_PIXELS || depth == 16) return null;
        boolean srgb = false, colorInfo = false;
        for (int[] c : cs) {
            if (c[2] == ACTL || c[2] == ICCP) return null;
            if (c[2] == GAMA || c[2] == CHRM) colorInfo = true;
            if (c[2] == SRGB && c[1] == 1) srgb = true;
        }
        if (colorInfo && !srgb) return null;       // gamma or colour corrections other than plain sRGB
        int[] wh = new int[2];
        int[] px = img.pixels(src, wh);
        if (px == null || wh[0] != w || wh[1] != h || px.length < w * h) return null;
        int n = w * h;
        boolean opaque = true, grey = true;
        IntIndex pal = new IntIndex();
        for (int i = 0; i < n; i++) {
            int c = px[i];
            if (c >>> 24 == 0) c = px[i] = 0;
            if (c >>> 24 != 255) opaque = false;
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            if (r != g || g != b) grey = false;
            if (pal.size() <= 256) pal.add(c);
        }
        byte srgbIntent = 0;
        if (srgb) for (int[] c : cs) if (c[2] == SRGB) srgbIntent = src[c[0] + 8];
        byte[] best = null;
        if (pal.size() <= 256) best = smaller(best, palette(px, w, h, pal, srgb, srgbIntent));
        if (grey) {
            // a grey picture with few levels may still pack better as grey, its rows filtered
            best = smaller(best, plain(px, w, h, opaque ? 0 : 4, opaque ? greyDepth(px, n) : 8, srgb, srgbIntent));
        } else if (pal.size() > 256) {
            best = smaller(best, plain(px, w, h, opaque ? 2 : 6, 8, srgb, srgbIntent));
        }
        if (best == null || best.length > src.length * (1 - MIN_GAIN) || src.length - best.length < MIN_GAIN_BYTES) return null;
        int[] wh2 = new int[2];
        int[] back = img.pixels(best, wh2);
        if (back == null || wh2[0] != w || wh2[1] != h || back.length < n) return null;
        for (int i = 0; i < n; i++) {
            int c = back[i];
            if (c >>> 24 == 0) c = 0;
            if (c != px[i]) return null;
        }
        return best;
    }

    static byte[] smaller(byte[] a, byte[] b) { return a == null ? b : b == null || a.length <= b.length ? a : b; }

    /** The fewest bits a grey level needs: 1 for black and white only, 2 or 4 when every level is one of 4 or 16 even steps. */
    static int greyDepth(int[] px, int n) {
        boolean d1 = true, d2 = true, d4 = true;
        for (int i = 0; i < n && d4; i++) {
            int v = px[i] & 255;
            if (v % 255 != 0) d1 = false;
            if (v % 85 != 0) d2 = false;
            if (v % 17 != 0) d4 = false;
        }
        return d1 ? 1 : d2 ? 2 : d4 ? 4 : 8;
    }

    /** Palette picture: see-through entries first so the alpha table is short; rows unfiltered (best for palettes). */
    static byte[] palette(int[] px, int w, int h, IntIndex pal, boolean srgb, byte intent) {
        int k = pal.size();
        int[] colors = pal.values();
        // see-through and part see-through colours first
        int[] order = new int[k];
        int o = 0, alphas = 0;
        for (int i = 0; i < k; i++) if (colors[i] >>> 24 != 255) order[o++] = i;
        alphas = o;
        for (int i = 0; i < k; i++) if (colors[i] >>> 24 == 255) order[o++] = i;
        int[] remap = new int[k];
        for (int i = 0; i < k; i++) remap[order[i]] = i;
        int depth = k <= 2 ? 1 : k <= 4 ? 2 : k <= 16 ? 4 : 8;
        int rowBytes = (w * depth + 7) / 8;
        Rows rows = new Rows(rowBytes, 1, false);
        byte[] row = new byte[rowBytes];
        int per = 8 / depth;
        for (int y = 0; y < h; y++) {
            java.util.Arrays.fill(row, (byte) 0);
            int base = y * w;
            for (int x = 0; x < w; x++) {
                int idx = remap[pal.indexOf(px[base + x])];
                if (depth == 8) row[x] = (byte) idx;
                else row[x / per] |= (byte) (idx << (8 - depth * (x % per + 1)));
            }
            rows.add(row);
        }
        byte[] plte = new byte[3 * k];
        byte[] trns = new byte[alphas];
        for (int i = 0; i < k; i++) {
            int c = colors[order[i]];
            plte[3 * i] = (byte) (c >> 16); plte[3 * i + 1] = (byte) (c >> 8); plte[3 * i + 2] = (byte) c;
            if (i < alphas) trns[i] = (byte) (c >>> 24);
        }
        return file(w, h, depth, 3, plte, alphas > 0 ? trns : null, rows.finish(), srgb, intent);
    }

    /** Grey (0), grey with alpha (4), RGB (2) or RGBA (6), each row with the filter that suits it best. */
    static byte[] plain(int[] px, int w, int h, int ctype, int depth, boolean srgb, byte intent) {
        int bpp = ctype == 0 ? 1 : ctype == 4 ? 2 : ctype == 2 ? 3 : 4;
        int rowBytes = depth < 8 ? (w * depth + 7) / 8 : w * bpp;
        Rows rows = new Rows(rowBytes, depth < 8 ? 1 : bpp, depth == 8);
        byte[] row = new byte[rowBytes];
        int step = depth == 1 ? 255 : depth == 2 ? 85 : depth == 4 ? 17 : 1, per = 8 / Math.min(depth, 8);
        for (int y = 0; y < h; y++) {
            int base = y * w;
            if (depth < 8) java.util.Arrays.fill(row, (byte) 0);
            for (int x = 0, j = 0; x < w; x++) {
                int c = px[base + x];
                switch (ctype) {
                    case 0:
                        if (depth == 8) row[j++] = (byte) c;
                        else row[x / per] |= (byte) (((c & 255) / step) << (8 - depth * (x % per + 1)));
                        break;
                    case 4: row[j++] = (byte) c; row[j++] = (byte) (c >>> 24); break;
                    case 2: row[j++] = (byte) (c >> 16); row[j++] = (byte) (c >> 8); row[j++] = (byte) c; break;
                    default: row[j++] = (byte) (c >> 16); row[j++] = (byte) (c >> 8); row[j++] = (byte) c; row[j++] = (byte) (c >>> 24);
                }
            }
            rows.add(row);
        }
        return file(w, h, depth, ctype, null, null, rows.finish(), srgb, intent);
    }

    static byte[] file(int w, int h, int depth, int ctype, byte[] plte, byte[] trns, byte[] idat, boolean srgb, byte intent) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(idat.length + 128 + (plte == null ? 0 : plte.length));
        o.write(SIG, 0, 8);
        byte[] ih = new byte[13];
        p32(ih, 0, w); p32(ih, 4, h);
        ih[8] = (byte) depth; ih[9] = (byte) ctype;    // compression, filter and interlace stay 0
        chunk(o, IHDR, ih);
        if (srgb) chunk(o, SRGB, new byte[]{intent});
        if (plte != null) chunk(o, PLTE, plte);
        if (trns != null) chunk(o, TRNS, trns);
        chunk(o, IDAT, idat);
        chunk(o, IEND, new byte[0]);
        return o.toByteArray();
    }

    static void chunk(ByteArrayOutputStream o, int t, byte[] data) {
        byte[] head = new byte[8];
        p32(head, 0, data.length);
        p32(head, 4, t);
        o.write(head, 0, 8);
        o.write(data, 0, data.length);
        CRC32 crc = new CRC32();
        crc.update(head, 4, 4);
        crc.update(data, 0, data.length);
        byte[] c = new byte[4];
        p32(c, 0, (int) crc.getValue());
        o.write(c, 0, 4);
    }

    /** Filters rows and feeds them to the compressor one at a time (no copy of the whole picture in memory). */
    static final class Rows {
        final int bpp;
        final boolean adaptive;
        final byte[] prev, out;
        final byte[][] cand;
        final Deflater d = new Deflater(9);
        final ByteArrayOutputStream z = new ByteArrayOutputStream();
        final byte[] buf = new byte[65536];

        Rows(int rowBytes, int bpp, boolean adaptive) {
            this.bpp = bpp;
            this.adaptive = adaptive;
            prev = new byte[rowBytes];
            out = new byte[rowBytes + 1];
            cand = adaptive ? new byte[5][rowBytes + 1] : null;
        }

        void add(byte[] row) {
            byte[] chosen;
            if (!adaptive) {
                out[0] = 0;
                System.arraycopy(row, 0, out, 1, row.length);
                chosen = out;
            } else {
                long bestSum = Long.MAX_VALUE;
                chosen = cand[0];
                for (int f = 0; f < 5; f++) {
                    long s = filter(f, row, prev, bpp, cand[f]);
                    if (s < bestSum) { bestSum = s; chosen = cand[f]; }
                }
            }
            d.setInput(chosen, 0, chosen.length);
            while (!d.needsInput()) {
                int k = d.deflate(buf);
                if (k > 0) z.write(buf, 0, k);
            }
            System.arraycopy(row, 0, prev, 0, row.length);
        }

        byte[] finish() {
            d.finish();
            while (!d.finished()) {
                int k = d.deflate(buf);
                if (k > 0) z.write(buf, 0, k);
            }
            d.end();
            return z.toByteArray();
        }
    }

    /** Writes filter f of row into out (filter type first) and returns the sum of the bytes as signed values. */
    static long filter(int f, byte[] row, byte[] prev, int bpp, byte[] out) {
        out[0] = (byte) f;
        long sum = 0;
        int n = row.length;
        for (int i = 0; i < n; i++) {
            int x = row[i] & 255;
            int a = i >= bpp ? row[i - bpp] & 255 : 0, b = prev[i] & 255, c = i >= bpp ? prev[i - bpp] & 255 : 0;
            int v;
            switch (f) {
                case 0: v = x; break;
                case 1: v = x - a; break;
                case 2: v = x - b; break;
                case 3: v = x - ((a + b) >> 1); break;
                default: v = x - paeth(a, b, c);
            }
            out[i + 1] = (byte) v;
            sum += Math.abs((byte) v);
        }
        return sum;
    }

    static int paeth(int a, int b, int c) {
        int p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
        return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
    }

    /** Up to 257 distinct ints in the order first seen, with their index (open addressing; no boxing). */
    static final class IntIndex {
        final int[] keys = new int[1024], idx = new int[1024];
        final boolean[] used = new boolean[1024];
        final int[] vals = new int[257];
        int size, last = 1, lastIdx = -1;

        int size() { return size; }

        void add(int v) {
            if (v == last && lastIdx >= 0) return;
            int i = indexOf(v);
            if (i < 0 && size < 257) {
                int s = slot(v);
                used[s] = true; keys[s] = v; idx[s] = size; vals[size] = v;
                i = size++;
            }
            last = v; lastIdx = i;
        }

        int indexOf(int v) {
            int s = slot(v);
            return used[s] ? idx[s] : -1;
        }

        private int slot(int v) {
            int s = (v * 0x9E3779B1) >>> 22;
            while (used[s] && keys[s] != v) s = (s + 1) & 1023;
            return s;
        }

        int[] values() { return java.util.Arrays.copyOf(vals, size); }
    }

    static long u32(byte[] b, int i) { return ((b[i] & 255L) << 24) | ((b[i + 1] & 255L) << 16) | ((b[i + 2] & 255L) << 8) | (b[i + 3] & 255L); }
    static void p32(byte[] b, int i, int v) { b[i] = (byte) (v >>> 24); b[i + 1] = (byte) (v >>> 16); b[i + 2] = (byte) (v >>> 8); b[i + 3] = (byte) v; }
}
