package com.ev.folio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * The zip side of saving a book. Reads where each entry's compressed bytes sit in the original file, so an
 * entry that didn't change is copied over as it is (no unpacking and packing again, which was most of the
 * time spent saving a big book), and writes the new file. Pure Java.
 */
final class ZipIo {
    private ZipIo() {}

    /** One entry as the original file's central directory describes it. */
    static final class Raw {
        String name;
        int flags, method, time, date;
        long crc, csize, usize, local;
        long data = -1;             // where the compressed bytes start (found when first needed)
    }

    /**
     * The entries of a zip by name, or null when the file is anything but a plain zip this class can copy from
     * (zip64, split, encrypted entries): the caller then unpacks and packs everything the ordinary way.
     */
    static Map<String, Raw> read(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long len = r.length();
            if (len < 22 || len > 0xFFFFFFFFL) return null;
            int tail = (int) Math.min(len, 22 + 65535);
            byte[] t = new byte[tail];
            r.seek(len - tail);
            r.readFully(t);
            int e = -1;
            for (int i = tail - 22; i >= 0; i--) if (le32(t, i) == 0x06054b50L) { e = i; break; }
            if (e < 0) return null;
            int count = le16(t, e + 10);
            long cdSize = le32(t, e + 12), cdOff = le32(t, e + 16);
            if (count == 0xFFFF || cdOff == 0xFFFFFFFFL || cdOff + cdSize > len) return null;
            byte[] cd = new byte[(int) cdSize];
            r.seek(cdOff);
            r.readFully(cd);
            Map<String, Raw> out = new LinkedHashMap<>();
            int p = 0;
            for (int k = 0; k < count; k++) {
                if (p + 46 > cd.length || le32(cd, p) != 0x02014b50L) return null;
                Raw x = new Raw();
                x.flags = le16(cd, p + 8);
                x.method = le16(cd, p + 10);
                x.time = le16(cd, p + 12);
                x.date = le16(cd, p + 14);
                x.crc = le32(cd, p + 16);
                x.csize = le32(cd, p + 20);
                x.usize = le32(cd, p + 24);
                int n = le16(cd, p + 28), ex = le16(cd, p + 30), cm = le16(cd, p + 32);
                x.local = le32(cd, p + 42);
                if (p + 46 + n > cd.length) return null;
                x.name = new String(cd, p + 46, n, StandardCharsets.UTF_8);     // as java.util.zip.ZipFile reads names
                p += 46 + n + ex + cm;
                if ((x.flags & 1) != 0) return null;                                   // encrypted
                if (x.csize == 0xFFFFFFFFL || x.usize == 0xFFFFFFFFL || x.local == 0xFFFFFFFFL) return null;   // zip64
                if (!out.containsKey(x.name)) out.put(x.name, x);
            }
            return out;
        } catch (Exception ex) {
            return null;
        }
    }

    /** Finds the start of an entry's data from its local header. False when the header doesn't match. */
    static boolean locate(RandomAccessFile r, Raw x) throws IOException {
        if (x.data >= 0) return true;
        byte[] h = new byte[30];
        r.seek(x.local);
        r.readFully(h);
        if (le32(h, 0) != 0x04034b50L) return false;
        x.data = x.local + 30 + le16(h, 26) + le16(h, 28);
        return x.data + x.csize <= r.length();
    }

    static int le16(byte[] b, int o) { return (b[o] & 255) | ((b[o + 1] & 255) << 8); }
    static long le32(byte[] b, int o) { return (le16(b, o) | ((long) le16(b, o + 2) << 16)) & 0xFFFFFFFFL; }

    // =====================================================================================
    /** Writes a zip one entry at a time: no data descriptors, no zip64, names in UTF-8. */
    static final class Out implements Closeable {
        private final OutputStream o;
        private long at;
        private final ByteArrayOutputStream central = new ByteArrayOutputStream();
        private int count;
        private final byte[] buf = new byte[65536];
        private final Deflater deflater = new Deflater(9, true);

        Out(File f) throws IOException { o = new BufferedOutputStream(new FileOutputStream(f), 1 << 16); }

        /** Stores the bytes as they are (the mimetype entry, pictures that don't shrink). */
        void stored(String name, byte[] data, long when) throws IOException {
            CRC32 c = new CRC32();
            c.update(data, 0, data.length);
            header(name, 0, c.getValue(), data.length, data.length, dos(when));
            write(data, 0, data.length);
        }

        /** Deflates the bytes at the given level (9 for text; pictures are stored when deflate gains next to nothing). */
        void deflated(String name, byte[] data, int level, long when) throws IOException {
            CRC32 c = new CRC32();
            c.update(data, 0, data.length);
            deflater.reset();
            deflater.setLevel(level);
            deflater.setInput(data, 0, data.length);
            deflater.finish();
            ByteArrayOutputStream z = new ByteArrayOutputStream(Math.max(64, data.length / 2));
            while (!deflater.finished()) {
                int n = deflater.deflate(buf);
                z.write(buf, 0, n);
            }
            if (z.size() >= data.length) { header(name, 0, c.getValue(), data.length, data.length, dos(when)); write(data, 0, data.length); return; }
            header(name, 8, c.getValue(), z.size(), data.length, dos(when));
            z.writeTo(o);
            at += z.size();
        }

        /** Copies an entry's compressed bytes straight from the original file. */
        void raw(String name, Raw x, RandomAccessFile src) throws IOException {
            header(name, x.method, x.crc, x.csize, x.usize, (x.date << 16) | x.time);
            src.seek(x.data);
            long left = x.csize;
            while (left > 0) {
                int n = src.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) throw new EOFException(name);
                o.write(buf, 0, n);
                left -= n;
            }
            at += x.csize;
        }

        private void write(byte[] b, int off, int n) throws IOException { o.write(b, off, n); at += n; }

        private void header(String name, int method, long crc, long csize, long usize, long dosTime) throws IOException {
            if (at > 0xFFFFFFF0L || csize > 0xFFFFFFF0L || usize > 0xFFFFFFF0L || count >= 0xFFFF) throw new IOException("too big for a plain zip");
            byte[] n = name.getBytes(StandardCharsets.UTF_8);
            boolean ascii = n.length == name.length();
            int flags = ascii ? 0 : 0x800;
            int time = (int) (dosTime & 0xFFFF), date = (int) ((dosTime >>> 16) & 0xFFFF);
            ByteArrayOutputStream h = new ByteArrayOutputStream(30 + n.length);
            p32(h, 0x04034b50L); p16(h, 20); p16(h, flags); p16(h, method); p16(h, time); p16(h, date);
            p32(h, crc); p32(h, csize); p32(h, usize); p16(h, n.length); p16(h, 0); h.write(n, 0, n.length);
            p32(central, 0x02014b50L); p16(central, 20); p16(central, 20); p16(central, flags); p16(central, method); p16(central, time); p16(central, date);
            p32(central, crc); p32(central, csize); p32(central, usize); p16(central, n.length); p16(central, 0); p16(central, 0);
            p16(central, 0); p16(central, 0); p32(central, 0); p32(central, at); central.write(n, 0, n.length);
            count++;
            h.writeTo(o);
            at += h.size();
        }

        @Override public void close() throws IOException {
            try {
                long cdAt = at;
                central.writeTo(o);
                ByteArrayOutputStream e = new ByteArrayOutputStream(22);
                p32(e, 0x06054b50L); p16(e, 0); p16(e, 0); p16(e, count); p16(e, count); p32(e, central.size()); p32(e, cdAt); p16(e, 0);
                e.writeTo(o);
                o.flush();
            } finally {
                deflater.end();
                o.close();
            }
        }
    }

    static void p16(ByteArrayOutputStream o, int v) { o.write(v & 255); o.write((v >>> 8) & 255); }
    static void p32(ByteArrayOutputStream o, long v) { p16(o, (int) (v & 0xFFFF)); p16(o, (int) ((v >>> 16) & 0xFFFF)); }

    /** MS-DOS date and time (date << 16 | time) of a moment, as zip headers keep it. */
    static long dos(long when) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(when <= 0 ? System.currentTimeMillis() : when);
        int y = c.get(Calendar.YEAR);
        if (y < 1980) return (1 << 21) | (1 << 16);
        long date = ((y - 1980) << 9) | ((c.get(Calendar.MONTH) + 1) << 5) | c.get(Calendar.DAY_OF_MONTH);
        long time = (c.get(Calendar.HOUR_OF_DAY) << 11) | (c.get(Calendar.MINUTE) << 5) | (c.get(Calendar.SECOND) / 2);
        return (date << 16) | time;
    }
}
