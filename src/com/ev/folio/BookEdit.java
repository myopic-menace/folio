package com.ev.folio;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;

/**
 * Everything that changes a book's file on the phone: optimizing, saving details, swapping the cover.
 * Every change goes the same way: copy the original aside, build the new file next to it, check that it opens,
 * then replace. The copy stays as the Undo backup.
 */
final class BookEdit {
    private BookEdit() {}

    /** Builds the changed book. Return null to go ahead, or a reason to stop without touching anything. */
    interface Job { String make(File orig, File out) throws Exception; }

    /** Marker reason for "nothing needed changing". */
    static final String NO_CHANGE = "\u0000nochange";

    // ---------------- backups ----------------
    static File dir(Context c) { File d = new File(c.getFilesDir(), "undo"); d.mkdirs(); return d; }
    /** The file as it was before Folio first changed it. */
    static File original(Context c, Store.Book b) { return new File(dir(c), b.id + ".orig.epub"); }
    /** The file as it was before the most recent change (absent when that is the original). */
    static File previous(Context c, Store.Book b) { return new File(dir(c), b.id + ".prev.epub"); }
    static boolean canUndo(Context c, Store.Book b) { return previous(c, b).exists() || original(c, b).exists(); }
    static boolean hasOriginal(Context c, Store.Book b) { return original(c, b).exists(); }

    static long backupBytes(Context c) {
        long n = 0;
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) n += f.length();
        return n;
    }

    /** The file as it was, put here just before its book is overwritten and made the Undo copy once that went well. */
    static File aside(Context c, Store.Book b) { return new File(dir(c), b.id + ASIDE); }
    static final String ASIDE = ".next.epub";

    /** Deletes backups older than the given number of days (0 keeps everything; -1 deletes all). */
    static void prune(Context c, int days) {
        if (days == 0) return;
        long cut = System.currentTimeMillis() - days * 86400000L;
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) if (!f.getName().endsWith(ASIDE) && (days < 0 || f.lastModified() < cut)) f.delete();
    }

    /**
     * Folio was closed (or the phone went off) while a book was being overwritten: a book that no longer opens gets its
     * earlier file back, any other keeps that file for Undo. Run once when the library opens, before old backups go.
     */
    static void recover(Context c) {
        File[] fs = dir(c).listFiles();
        if (fs == null) return;
        boolean any = false;
        for (File f : fs) {
            if (!f.getName().endsWith(ASIDE)) continue;
            any = true;
            Store.Book b = Store.get(c).byId(f.getName().substring(0, f.getName().length() - ASIDE.length()));
            if (b == null) { f.delete(); continue; }
            if (!claim(b)) continue;        // being changed right now
            try {
                boolean opens, same = false;
                try (Docs.Handle h = Docs.file(c, b); Epub e = new Epub(h.file)) { opens = !e.spine.isEmpty(); same = h.file.length() == f.length(); } catch (Throwable t) { opens = false; }
                if (opens && same) { f.delete(); continue; }        // it hadn't started writing
                if (!opens && replace(c, b, f, null) == null) { f.delete(); continue; }
                keep(c, b, f);
            } catch (Throwable t) {
                t.printStackTrace();
            } finally { release(b); }
        }
        if (any) Store.get(c).save();
    }

    /** Makes a copy of the book as it was the one Undo goes back to. */
    private static void keep(Context c, Store.Book b, File was) throws IOException {
        File first = original(c, b), prev = previous(c, b);
        if (!first.exists() && prev.exists()) move(prev, first);    // the original's time was up: the next oldest takes its place
        if (!first.exists()) move(was, first);
        else { prev.delete(); move(was, prev); }
    }

    static void forget(Context c, Store.Book b) { original(c, b).delete(); previous(c, b).delete(); aside(c, b).delete(); }

    // ---------------- the one way files get changed ----------------
    /** Returns null when the file was changed, NO_CHANGE when the job had nothing to do, otherwise a short reason (file untouched). */
    /** Technical cause of the last "couldn't be changed" failure (for the problem sheet), or null. */
    static volatile String lastDetail;

    /** Reason given when another change to the same book is still running. */
    static final String BUSY = "Folio is still changing this book — try again in a moment";
    /** Reason given when the reader has the book open. */
    static final String OPEN = "the book is open — close it first";
    /** Books whose file is being changed right now: two changes at once would share the same work files. */
    private static final java.util.Set<String> working = new java.util.HashSet<>();

    static boolean claim(Store.Book b) { synchronized (working) { return working.add(b.id); } }
    static void release(Store.Book b) { synchronized (working) { working.remove(b.id); written.put(b.id, System.nanoTime()); } }
    /** When Folio last finished with a book's file, so a folder check that began before then doesn't take the change for someone else's. */
    private static final java.util.Map<String, Long> written = new java.util.HashMap<>();
    static boolean changedSince(Store.Book b, long when) {       // System.nanoTime()
        synchronized (working) { Long t = written.get(b.id); return working.contains(b.id) || (t != null && t - when >= 0); }
    }

    static String apply(Context c, Store.Book b, Job job) {
        lastDetail = null;
        if (!"epub".equals(b.fmt)) return "only EPUB files can be changed";
        if (b.id.equals(ReaderActivity.OPEN_ID)) return OPEN;
        if (!claim(b)) return BUSY;
        try { return applyClaimed(c, b, job); } finally { release(b); }
    }

    private static String applyClaimed(Context c, Store.Book b, Job job) {
        File orig = new File(c.getCacheDir(), "orig-" + b.id + ".epub");
        File out = new File(c.getCacheDir(), "edit-" + b.id + ".epub");
        try {
            try (InputStream in = Docs.stream(c, b); OutputStream o = new FileOutputStream(orig)) { copy(in, o); }
            String stop = job.make(orig, out);
            if (stop != null) return stop;
            if (!out.exists() || out.length() == 0) return "nothing was written";
            try (Epub chk = new Epub(out)) {
                if (chk.spine.isEmpty()) return "the changed book didn't check out";
            }
            int[] map = pageMap(orig, out);
            if (b.id.equals(ReaderActivity.OPEN_ID)) return OPEN;      // opened while the new file was being made
            // the pre-change copy is put in a safe place first: if Folio is closed while it writes, recover() finds it there
            File was = aside(c, b);
            was.delete();
            move(orig, was);
            String err = replace(c, b, out, was);
            if (err != null) {
                // if writing went wrong midway and the book couldn't be put back, never lose the only good copy: Undo brings it back
                if (err.equals("writing failed")) keep(c, b, was); else was.delete();
                return err;
            }
            if (map != null) movePlaces(b, map);
            keep(c, b, was);
            return null;
        } catch (SecurityException se) {
            return "Folio isn't allowed to change files in that folder";
        } catch (Throwable t) {
            t.printStackTrace();
            // keep the technical cause so it can be shown and passed on
            String why = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
            StackTraceElement[] st = t.getStackTrace();
            for (int i = 0; i < st.length && i < 12; i++) if (st[i].getClassName().startsWith("com.ev.folio")) { why += " (" + st[i].getFileName() + ":" + st[i].getLineNumber() + ")"; break; }
            lastDetail = why.length() > 300 ? why.substring(0, 300) : why;
            return "this EPUB couldn't be changed";
        } finally {
            orig.delete();
            out.delete();
        }
    }

    /** Puts the newest backup back. Returns null when done. */
    static String undo(Context c, Store.Book b) {
        if (!claim(b)) return BUSY;
        try { return undoClaimed(c, b); } finally { release(b); }
    }

    private static String undoClaimed(Context c, Store.Book b) {
        File prev = previous(c, b), first = original(c, b);
        File src = prev.exists() ? prev : first.exists() ? first : null;
        if (src == null) return "there is nothing to undo";
        int[] map = mapFromCurrent(c, b, src);
        String err = replace(c, b, src, null);
        if (err != null) return err;
        if (map != null) movePlaces(b, map);
        src.delete();
        return null;
    }

    /** Puts the untouched original back and drops both backups. */
    static String restoreOriginal(Context c, Store.Book b) {
        if (!claim(b)) return BUSY;
        try { return restoreClaimed(c, b); } finally { release(b); }
    }

    private static String restoreClaimed(Context c, Store.Book b) {
        File first = original(c, b);
        if (!first.exists()) return "the original is no longer kept";
        int[] map = mapFromCurrent(c, b, first);
        String err = replace(c, b, first, null);
        if (err != null) return err;
        if (map != null) movePlaces(b, map);
        forget(c, b);
        return null;
    }

    /** Overwrites the book's file with src. If writing fails midway, restore (when given) is written back. */
    static String replace(Context c, Store.Book b, File src, File restore) {
        try {
            if (b.linked()) {
                ContentResolver cr = c.getContentResolver();
                Uri u = Uri.parse(b.uri);
                OutputStream o;
                try { o = cr.openOutputStream(u, "wt"); }
                catch (SecurityException se) { return "Folio isn't allowed to change files in that folder"; }
                catch (Exception ex) { o = cr.openOutputStream(u, "rwt"); }
                if (o == null) return "the folder didn't allow writing";
                boolean ok = true;
                try (InputStream in = new FileInputStream(src); OutputStream w = o) { copy(in, w); }
                catch (IOException wex) { ok = false; }
                long[] sm = stat(c, u);
                if (ok && sm != null && sm[0] > 0 && sm[0] != src.length()) ok = false;
                if (!ok) {
                    // said to be back only when all of it is
                    return restore != null && putBack(cr, u, restore, c) ? "writing failed — the original was put back" : "writing failed";
                }
                if (sm != null) { b.size = sm[0]; b.mtime = sm[1]; } else b.size = src.length();
            } else {
                File dst = new File(b.file);
                File tmp = new File(b.file + ".new");
                try (InputStream in = new FileInputStream(src); OutputStream o = new FileOutputStream(tmp)) { copy(in, o); }
                catch (IOException full) { tmp.delete(); return "there wasn't room for the new file"; }
                if (!tmp.renameTo(dst)) { tmp.delete(); return "couldn't replace Folio's copy"; }
                b.size = dst.length(); b.mtime = dst.lastModified();
            }
            return null;
        } catch (SecurityException se) {
            return "Folio isn't allowed to change files in that folder";
        } catch (Throwable t) {
            return "writing failed";
        }
    }

    private static boolean putBack(ContentResolver cr, Uri u, File from, Context c) {
        for (String how : new String[]{"wt", "rwt"}) {
            try (InputStream in = new FileInputStream(from); OutputStream w = cr.openOutputStream(u, how)) {
                if (w == null) continue;
                copy(in, w);
            } catch (Exception e) { continue; }
            long[] now = stat(c, u);
            if (now == null || now[0] <= 0 || now[0] == from.length()) return true;
        }
        return false;
    }

    // ---------------- the three kinds of change ----------------
    /** Saves edited details into the EPUB. */
    static String saveDetails(Context c, Store.Book b, final OpfMeta old, final OpfMeta now) {
        return apply(c, b, new Job() { public String make(File orig, File out) throws Exception {
            EpubWriter.Edit e = new EpubWriter.Edit();
            e.old = old; e.now = now;
            EpubWriter.write(orig, out, e);
            return null;
        } });
    }

    /** Makes the picked image the book's cover (JPEG, fitted to 1600×2560). */
    static String saveCover(Context c, Store.Book b, byte[] image) {
        final byte[] jpeg;
        try { jpeg = IMAGES.recode(image, EpubOptimizer.MAX_W, EpubOptimizer.MAX_H, true, 90); } catch (Throwable t) { return "that image couldn't be read"; }
        if (jpeg == null) return "that image couldn't be read";
        return apply(c, b, new Job() { public String make(File orig, File out) throws Exception {
            EpubWriter.Edit e = new EpubWriter.Edit();
            e.cover = jpeg;
            EpubWriter.write(orig, out, e);
            return null;
        } });
    }

    /** Runs the optimizer on a book and records what it found. Never throws. */
    static EpubOptimizer.Report optimize(Context c, final Store.Book b, final boolean force) { return optimize(c, b, force, null); }

    /** The same, reporting each step to progress, which can also stop the run (the book is then left as it was). */
    static EpubOptimizer.Report optimize(Context c, final Store.Book b, final boolean force, final EpubOptimizer.Progress progress) {
        final EpubOptimizer.Report[] rep = new EpubOptimizer.Report[1];
        String err = apply(c, b, new Job() { public String make(File orig, File out) {
            EpubOptimizer.Options o = new EpubOptimizer.Options();
            o.fileName = b.srcName;
            o.force = force;
            o.progress = progress;
            if (b.genreUser && b.genre != null) o.fiction = Genre.FICTION.equals(b.genre);
            rep[0] = EpubOptimizer.run(orig, out, o, IMAGES);
            return rep[0].changed ? null : NO_CHANGE;
        } });
        EpubOptimizer.Report r = rep[0];
        if (BUSY.equals(err) || OPEN.equals(err)) {
            // another change is running, or the book is being read: leave its state alone so it is looked at again later
            r = new EpubOptimizer.Report(); r.failure = err;
            return r;
        }
        // stopped part way: nothing was written, and the book is offered again next time
        if (r != null && r.stopped) return r;
        if (r == null) { r = new EpubOptimizer.Report(); r.failure = err == null ? "it couldn't be read" : err; }
        else if (err != null && !NO_CHANGE.equals(err)) { r.changed = false; r.failure = err; }
        b.opt = EpubOptimizer.VERSION;
        b.attention = r.attention == null ? null : capital(r.attention);
        StringBuilder sb = new StringBuilder();
        for (String l : r.lines()) { if (sb.length() > 0) sb.append('\n'); sb.append(l); }
        b.optReport = sb.toString();
        b.optTime = System.currentTimeMillis();
        return r;
    }

    /**
     * Progress for the small busy pill: shows "Optimizing 1 of 3 · 40%" through show() at most four times a second.
     * It never stops a run. show() is called on the optimizing thread.
     */
    abstract static class Percent implements EpubOptimizer.Progress {
        final String base;
        long last;
        int shown = -1;
        Percent(String base) { this.base = base; }
        public void at(String what, float done) {
            int pc = Math.max(0, Math.min(99, Math.round(done * 100)));
            long now = android.os.SystemClock.uptimeMillis();
            if (pc == shown || now - last < 250) return;
            last = now; shown = pc;
            show(base + " · " + pc + "%");
        }
        public boolean stopped() { return false; }
        abstract void show(String text);
    }

    /** Page map from the book's current file to another version of it. */
    static int[] mapFromCurrent(Context c, Store.Book b, File other) {
        File cur = new File(c.getCacheDir(), "cur-" + b.id + ".epub");
        try {
            try (InputStream in = Docs.stream(c, b); OutputStream o = new FileOutputStream(cur)) { copy(in, o); }
            return pageMap(cur, other);
        } catch (Throwable t) {
            return null;
        } finally {
            cur.delete();
        }
    }

    /** For each page of the old reading order, where it sits in the new one (a removed page maps to the next one kept). */
    static int[] pageMap(File before, File after) {
        try (Epub a = new Epub(before); Epub z = new Epub(after)) {
            int[] m = new int[a.spine.size()];
            for (int i = 0; i < m.length; i++) m[i] = z.spineIndexOf(a.spine.get(i).path);
            int next = Math.max(0, z.spine.size() - 1);
            boolean same = a.spine.size() == z.spine.size();
            for (int i = m.length - 1; i >= 0; i--) {
                if (m[i] < 0) m[i] = -next - 1; else next = m[i];
                if (m[i] != i) same = false;
            }
            return same ? null : m;
        } catch (Throwable t) { return null; }
    }

    /** Keeps your reading position, bookmarks and highlights on the same pages after pages were removed or added. */
    static void movePlaces(Store.Book b, int[] m) {
        b.pos = movePos(b.pos, m);
        for (Store.Bookmark bm : b.bookmarks) bm.pos = movePos(bm.pos, m);
        for (Store.Highlight h : b.highlights) {
            if (h.sec < 0 || h.sec >= m.length) continue;
            int n = m[h.sec];
            h.sec = n >= 0 ? n : -n - 1;        // a highlight on a removed page lands at the start of the next page
        }
    }

    static String movePos(String pos, int[] m) {
        if (pos == null || pos.isEmpty()) return pos;
        try {
            String[] a = pos.split(":");
            int sec = Integer.parseInt(a[0]);
            if (sec < 0 || sec >= m.length) return pos;
            int n = m[sec];
            if (n >= 0) return n + (a.length > 1 ? ":" + a[1] : "");
            return (-n - 1) + ":0";
        } catch (Exception e) { return pos; }
    }

    static String capital(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    // ---------------- images ----------------
    /** A picture the way its camera meant it (ImageInfo.orientation): Android's decoder leaves it lying on its side. */
    static Bitmap upright(Bitmap bm, int turn) {
        if (bm == null || turn <= 1 || turn > 8) return bm;
        android.graphics.Matrix m = new android.graphics.Matrix();
        if (turn == 2 || turn == 5 || turn == 7) m.postScale(-1, 1);
        if (turn == 4) m.postScale(1, -1);
        m.postRotate(turn == 3 ? 180 : turn == 6 || turn == 7 ? 90 : turn == 8 || turn == 5 ? 270 : 0);
        Bitmap r = Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
        if (r != bm) bm.recycle();
        return r;
    }

    static final EpubOptimizer.Images IMAGES = new EpubOptimizer.Images() {
        @Override public byte[] recode(byte[] src, int maxW, int maxH, boolean jpeg, int quality) {
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(src, 0, src.length, o);
                if (o.outWidth <= 0 || o.outHeight <= 0) return null;
                // decode at the smallest power-of-two that still covers the target, then scale exactly
                int turn = ImageInfo.orientation(src);
                if (turn >= 5) { int x = maxW; maxW = maxH; maxH = x; }     // it is stored on its side
                float scale = Math.min(1f, Math.min(maxW / (float) o.outWidth, maxH / (float) o.outHeight));
                int tw = Math.max(1, Math.round(o.outWidth * scale)), th = Math.max(1, Math.round(o.outHeight * scale));
                int sample = 1;
                while (o.outWidth / (sample * 2) >= tw && o.outHeight / (sample * 2) >= th) sample *= 2;
                o = new BitmapFactory.Options();
                o.inSampleSize = sample;
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap bm = BitmapFactory.decodeByteArray(src, 0, src.length, o);
                if (bm == null) return null;
                if (bm.getWidth() != tw || bm.getHeight() != th) {
                    Bitmap s = Bitmap.createScaledBitmap(bm, tw, th, true);
                    if (s != bm) bm.recycle();
                    bm = s;
                }
                bm = upright(bm, turn);
                if (jpeg && bm.hasAlpha()) {
                    Bitmap flat = Bitmap.createBitmap(bm.getWidth(), bm.getHeight(), Bitmap.Config.ARGB_8888);
                    Canvas cv = new Canvas(flat);
                    cv.drawColor(0xFFFFFFFF);
                    cv.drawBitmap(bm, 0, 0, null);
                    bm.recycle();
                    bm = flat;
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                bm.compress(jpeg ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG, quality, out);
                bm.recycle();
                return out.toByteArray();
            } catch (Throwable t) {
                return null;       // includes running out of memory on a huge picture: leave that image alone
            }
        }

        @Override public boolean usesAlpha(byte[] src) {
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(src, 0, src.length, o);
                int sample = 1;
                while (o.outWidth / (sample * 2) >= 256) sample *= 2;
                o = new BitmapFactory.Options();
                o.inSampleSize = sample;
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap bm = BitmapFactory.decodeByteArray(src, 0, src.length, o);
                if (bm == null || !bm.hasAlpha()) return false;
                int w = bm.getWidth(), h = bm.getHeight();
                int[] px = new int[w * h];
                bm.getPixels(px, 0, w, 0, 0, w, h);
                bm.recycle();
                for (int p : px) if ((p >>> 24) < 250) return true;
                return false;
            } catch (Throwable t) {
                return true;       // unsure: treat as see-through so it isn't flattened
            }
        }

        @Override public int[] look(byte[] src) {
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(src, 0, src.length, o);
                int sample = 1;
                while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= 400) sample *= 2;
                o = new BitmapFactory.Options();
                o.inSampleSize = sample;
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap bm = BitmapFactory.decodeByteArray(src, 0, src.length, o);
                if (bm == null) return null;
                int w = bm.getWidth(), h = bm.getHeight();
                int[] px = new int[w * h];
                bm.getPixels(px, 0, w, 0, 0, w, h);
                bm.recycle();
                return EpubTune.look(px);
            } catch (Throwable t) {
                return null;
            }
        }

        @Override public int[] pixels(byte[] src, int[] wh) {
            Bitmap bm = null;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(src, 0, src.length, o);
                if (o.outWidth <= 0 || o.outHeight <= 0 || (long) o.outWidth * o.outHeight > EpubOptimizer.MAX_PACK_PIXELS) return null;
                o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                o.inPremultiplied = false;     // the stored values exactly, also where a pixel is part see-through
                o.inScaled = false;
                bm = BitmapFactory.decodeByteArray(src, 0, src.length, o);
                if (bm == null || bm.getConfig() != Bitmap.Config.ARGB_8888) return null;
                int w = bm.getWidth(), h = bm.getHeight();
                int[] px = new int[w * h];
                bm.getPixels(px, 0, w, 0, 0, w, h);
                wh[0] = w;
                wh[1] = h;
                return px;
            } catch (Throwable t) {
                return null;
            } finally {
                if (bm != null) bm.recycle();
            }
        }
    };

    // ---------------- small helpers ----------------
    /** {size, last modified} of a document, or null. */
    static long[] stat(Context c, Uri u) {
        try (Cursor cur = c.getContentResolver().query(u, new String[]{DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return new long[]{cur.getLong(0), cur.getLong(1)};
        } catch (Exception ignored) {}
        return null;
    }

    static void move(File from, File to) throws IOException {
        if (from.renameTo(to)) return;
        try (InputStream in = new FileInputStream(from); OutputStream o = new FileOutputStream(to)) { copy(in, o); }
        from.delete();
    }

    static void copy(InputStream in, OutputStream o) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        o.flush();
    }
}
