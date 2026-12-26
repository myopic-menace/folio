package com.ev.folio;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The key to a locked PDF, so that its contents, links and words can be read like those of any other.
 * Most locked PDFs only forbid printing or copying and open without a password: their key is made from an empty one.
 */
final class PdfLock {
    private static final byte[] PAD = {
        0x28, (byte) 0xBF, 0x4E, 0x5E, 0x4E, 0x75, (byte) 0x8A, 0x41, 0x64, 0x00, 0x4E, 0x56, (byte) 0xFF, (byte) 0xFA, 0x01, 0x08,
        0x2E, 0x2E, 0x00, (byte) 0xB6, (byte) 0xD0, 0x68, 0x3E, (byte) 0x80, 0x2F, 0x0C, (byte) 0xA9, (byte) 0xFE, 0x64, 0x53, 0x69, 0x7A};

    private static final int NONE = 0, RC4 = 1, AES = 2, AES256 = 3;

    private byte[] key;
    private int streams, strings;

    /** The key for this password (the reader's or the owner's), or null when it isn't the right one or the lock is of an unknown kind. */
    static PdfLock open(PdfOutline doc, Map<String, Object> d, byte[] id, String password) {
        try {
            if (!"Standard".equals(PdfOutline.str(doc.resolve(d.get("Filter"))))) return null;
            int v = num(doc.resolve(d.get("V")), 0), r = num(doc.resolve(d.get("R")), 2), bits = num(doc.resolve(d.get("Length")), 40);
            byte[] o = bytes(doc.resolve(d.get("O"))), u = bytes(doc.resolve(d.get("U")));
            PdfLock k = new PdfLock();
            if (v == 1 || v == 2 || v == 3) k.streams = k.strings = RC4;
            else if (v == 4 || v == 5) {
                Map<String, Object> cf = PdfOutline.dict(doc.resolve(d.get("CF")));
                k.streams = kind(doc, cf, doc.resolve(d.get("StmF")));
                k.strings = kind(doc, cf, doc.resolve(d.get("StrF")));
                if (v == 4) bits = 128;
            } else return null;
            if (v == 1) bits = 40;
            if (bits < 40) bits *= 8;               // some write it in bytes
            int n = v == 5 ? 32 : Math.max(5, Math.min(16, bits / 8));
            if (r >= 5) {
                byte[] pass = cut(password.getBytes(StandardCharsets.UTF_8), 127), oe = bytes(doc.resolve(d.get("OE"))), ue = bytes(doc.resolve(d.get("UE")));
                byte[] whole = Arrays.copyOf(u, 48);
                if (same(hash(r, pass, part(u, 32, 8), new byte[0]), u, 32)) k.key = plain(hash(r, pass, part(u, 40, 8), new byte[0]), ue);
                else if (same(hash(r, pass, part(o, 32, 8), whole), o, 32)) k.key = plain(hash(r, pass, part(o, 40, 8), whole), oe);
                return k.key == null ? null : k;
            }
            boolean meta = !Boolean.FALSE.equals(doc.resolve(d.get("EncryptMetadata")));
            int p = num(doc.resolve(d.get("P")), 0);
            byte[] pass = password.getBytes(StandardCharsets.ISO_8859_1);
            k.key = key(pass, o, p, id, r, n, meta);
            if (fits(k.key, u, id, r)) return k;
            // the owner's password: the reader's own is hidden in O
            byte[] h = md5(padded(pass));
            if (r >= 3) for (int i = 0; i < 50; i++) h = md5(h);
            h = Arrays.copyOf(h, n);
            byte[] user = Arrays.copyOf(o, 32);
            for (int i = r >= 3 ? 19 : 0; i >= 0; i--) user = rc4(mixed(h, i), user);
            k.key = key(user, o, p, id, r, n, meta);
            return fits(k.key, u, id, r) ? k : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static int kind(PdfOutline doc, Map<String, Object> cf, Object name) throws Exception {
        String n = PdfOutline.str(name);
        if (n == null || n.equals("Identity") || cf == null) return NONE;
        Map<String, Object> f = PdfOutline.dict(doc.resolve(cf.get(n)));
        String m = f == null ? null : PdfOutline.str(doc.resolve(f.get("CFM")));
        return "V2".equals(m) ? RC4 : "AESV2".equals(m) ? AES : "AESV3".equals(m) ? AES256 : NONE;
    }

    byte[] string(byte[] b, int num, int gen) { return undo(b, num, gen, strings); }
    byte[] stream(byte[] b, int num, int gen) { return undo(b, num, gen, streams); }

    private byte[] undo(byte[] b, int num, int gen, int kind) {
        if (kind == NONE) return b;
        try {
            byte[] k = key;
            if (kind != AES256) {
                byte[] all = Arrays.copyOf(key, key.length + (kind == AES ? 9 : 5));
                int n = key.length;
                all[n] = (byte) num; all[n + 1] = (byte) (num >> 8); all[n + 2] = (byte) (num >> 16); all[n + 3] = (byte) gen; all[n + 4] = (byte) (gen >> 8);
                if (kind == AES) { all[n + 5] = 0x73; all[n + 6] = 0x41; all[n + 7] = 0x6C; all[n + 8] = 0x54; }
                k = Arrays.copyOf(md5(all), Math.min(16, n + 5));
            }
            if (kind == RC4) return rc4(k, b);
            int len = (b.length - 16) / 16 * 16;
            if (len <= 0) return new byte[0];
            byte[] out = aes(Cipher.DECRYPT_MODE, k, part(b, 0, 16), b, 16, len);
            int pad = out[out.length - 1];
            return pad > 0 && pad <= 16 ? Arrays.copyOf(out, out.length - pad) : out;
        } catch (Exception e) {
            return b;
        }
    }

    // ---------------- making the key ----------------
    private static byte[] key(byte[] pass, byte[] o, int p, byte[] id, int r, int n, boolean meta) throws Exception {
        MessageDigest m = MessageDigest.getInstance("MD5");
        m.update(padded(pass));
        m.update(o, 0, 32);
        m.update(new byte[]{(byte) p, (byte) (p >> 8), (byte) (p >> 16), (byte) (p >> 24)});
        m.update(id);
        if (r >= 4 && !meta) m.update(new byte[]{-1, -1, -1, -1});
        byte[] h = m.digest();
        if (r >= 3) for (int i = 0; i < 50; i++) h = md5(Arrays.copyOf(h, n));
        return Arrays.copyOf(h, n);
    }

    private static boolean fits(byte[] key, byte[] u, byte[] id, int r) throws Exception {
        if (r < 3) return same(rc4(key, PAD), u, 32);
        MessageDigest m = MessageDigest.getInstance("MD5");
        m.update(PAD);
        m.update(id);
        byte[] h = m.digest();
        for (int i = 0; i < 20; i++) h = rc4(mixed(key, i), h);
        return same(h, u, 16);
    }

    /** The hash of the newest kind of lock; the one before it (5) stopped after the first step. */
    private static byte[] hash(int r, byte[] pass, byte[] salt, byte[] user) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        sha.update(pass); sha.update(salt); sha.update(user);
        byte[] k = sha.digest();
        if (r < 6) return k;
        for (int round = 0; ; round++) {
            byte[] one = new byte[pass.length + k.length + user.length], all = new byte[one.length * 64];
            System.arraycopy(pass, 0, one, 0, pass.length);
            System.arraycopy(k, 0, one, pass.length, k.length);
            System.arraycopy(user, 0, one, pass.length + k.length, user.length);
            for (int i = 0; i < 64; i++) System.arraycopy(one, 0, all, i * one.length, one.length);
            byte[] e = aes(Cipher.ENCRYPT_MODE, part(k, 0, 16), part(k, 16, 16), all, 0, all.length);
            int rest = 0;
            for (int i = 0; i < 16; i++) rest += e[i] & 0xff;
            k = MessageDigest.getInstance(new String[]{"SHA-256", "SHA-384", "SHA-512"}[rest % 3]).digest(e);
            if (round >= 63 && (e[e.length - 1] & 0xff) <= round - 31) return Arrays.copyOf(k, 32);
        }
    }

    private static byte[] plain(byte[] k, byte[] b) throws Exception { return aes(Cipher.DECRYPT_MODE, k, new byte[16], b, 0, 32); }

    private static byte[] aes(int mode, byte[] k, byte[] iv, byte[] b, int from, int len) throws Exception {
        Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
        c.init(mode, new SecretKeySpec(k, "AES"), new IvParameterSpec(iv));
        return c.doFinal(b, from, len);
    }

    private static byte[] rc4(byte[] k, byte[] b) {
        int[] s = new int[256];
        for (int i = 0; i < 256; i++) s[i] = i;
        for (int i = 0, j = 0; i < 256; i++) { j = (j + s[i] + (k[i % k.length] & 0xff)) & 0xff; int t = s[i]; s[i] = s[j]; s[j] = t; }
        byte[] out = new byte[b.length];
        for (int n = 0, i = 0, j = 0; n < b.length; n++) {
            i = (i + 1) & 0xff;
            j = (j + s[i]) & 0xff;
            int t = s[i]; s[i] = s[j]; s[j] = t;
            out[n] = (byte) (b[n] ^ s[(s[i] + s[j]) & 0xff]);
        }
        return out;
    }

    private static byte[] mixed(byte[] k, int with) { byte[] o = k.clone(); for (int i = 0; i < o.length; i++) o[i] ^= with; return o; }
    private static byte[] md5(byte[] b) throws Exception { return MessageDigest.getInstance("MD5").digest(b); }
    private static byte[] cut(byte[] b, int most) { return b.length > most ? Arrays.copyOf(b, most) : b; }
    private static byte[] part(byte[] b, int from, int n) { return Arrays.copyOfRange(b, from, from + n); }

    private static byte[] padded(byte[] pass) {
        byte[] o = Arrays.copyOf(pass, 32);
        if (pass.length < 32) System.arraycopy(PAD, 0, o, pass.length, 32 - pass.length);
        return o;
    }

    private static boolean same(byte[] a, byte[] b, int n) {
        if (a.length < n || b.length < n) return false;
        for (int i = 0; i < n; i++) if (a[i] != b[i]) return false;
        return true;
    }

    private static int num(Object o, int other) { return o instanceof Number ? (int) ((Number) o).longValue() : other; }
    private static byte[] bytes(Object o) { return o instanceof PdfOutline.Str ? ((PdfOutline.Str) o).b : new byte[0]; }

    /** The first half of the file's own name, part of the key. */
    static byte[] id(PdfOutline doc, Object ids) {
        try { Object l = doc.resolve(ids); return l instanceof List && !((List<?>) l).isEmpty() ? bytes(doc.resolve(((List<?>) l).get(0))) : new byte[0]; } catch (Exception e) { return new byte[0]; }
    }
}
