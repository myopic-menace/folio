package com.ev.folio;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;

/** Opens a book's bytes, whether it is a linked original (content://) or an imported copy. */
public final class Docs {
    /** A readable File for APIs that need a path (ZipFile). Close when done. */
    public static final class Handle implements Closeable {
        public File file;
        ParcelFileDescriptor pfd;
        File temp;
        @Override public void close() {
            try { if (pfd != null) pfd.close(); } catch (IOException ignored) {}
            pfd = null;
            if (temp != null) temp.delete();
        }
    }

    public static ParcelFileDescriptor pfd(Context c, Store.Book b) throws IOException {
        if (b.linked()) {
            ParcelFileDescriptor p = c.getContentResolver().openFileDescriptor(Uri.parse(b.uri), "r");
            if (p == null) throw new FileNotFoundException(b.uri);
            return p;
        }
        return ParcelFileDescriptor.open(new File(b.file), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    public static InputStream stream(Context c, Store.Book b) throws IOException {
        if (b.linked()) {
            InputStream in = c.getContentResolver().openInputStream(Uri.parse(b.uri));
            if (in == null) throw new FileNotFoundException(b.uri);
            return in;
        }
        return new FileInputStream(b.file);
    }

    /**
     * Linked files are read in place through their open descriptor (/proc/self/fd/N) — no copy.
     * Only if that path can't be read does it fall back to a temporary copy in the cache.
     */
    public static Handle file(Context c, Store.Book b) throws IOException {
        Handle h = new Handle();
        if (!b.linked()) { h.file = new File(b.file); return h; }
        h.pfd = pfd(c, b);
        File f = new File("/proc/self/fd/" + h.pfd.getFd());
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            if (r.length() > 0) { h.file = f; return h; }
        } catch (IOException ignored) {}
        h.close();
        // unique per handle: the reader and a background scan may hold the same book at once
        File tmp = new File(c.getCacheDir(), "open-" + b.id + "-" + System.nanoTime());
        boolean whole = false;
        try (InputStream in = stream(c, b); OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            whole = true;
        } finally { if (!whole) tmp.delete(); }
        h = new Handle();
        h.file = tmp; h.temp = tmp;
        return h;
    }
}
