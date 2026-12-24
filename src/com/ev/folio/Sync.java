package com.ev.folio;

import android.content.Context;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import java.io.File;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Keeps the library in step with linked folders. Walks every linked folder recursively (any nesting, e.g.
 * Books/PDFs and Books/EPUBs), adds new files, notices removed or moved ones, and swaps imported copies for
 * the linked original so the space is freed. Books are never copied.
 */
public final class Sync {
    public interface Listener {
        void onProgress(String message);
        void onChanged();
        void onDone(Result r);
    }

    public static final class Result {
        public int added, merged, missing, reattached, optimized, attention;
        public long freed;
        public boolean changed;
        /** Folders Android no longer lets Folio read, and folders that couldn't be read this time. */
        public final List<String> lost = new ArrayList<>(), unread = new ArrayList<>();

        void add(Result o) {
            added += o.added; merged += o.merged; missing += o.missing; reattached += o.reattached; optimized += o.optimized; attention += o.attention;
            freed += o.freed; changed |= o.changed;
            lost.clear(); lost.addAll(o.lost);
            unread.clear(); unread.addAll(o.unread);
        }
    }

    static final class Entry { String uri, name, fmt, folder, sub; long size, mtime; boolean fresh; }

    static final String[] COLS = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED};

    static final AtomicBoolean running = new AtomicBoolean();
    /** The screen that wants updates right now (set in onResume, cleared in onPause). */
    static volatile Listener listener;
    public static void setListener(Listener l) { listener = l; }
    static volatile long lastRun;
    /** A check was asked for while one was running (a folder was linked meanwhile): it runs once more. */
    static volatile boolean again;
    static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static boolean isRunning() { return running.get(); }
    public static long lastRun() { return lastRun; }

    /** Starts a background scan. Unless forced, skips if one ran in the last 20 seconds. */
    public static boolean start(final Context ctx, boolean force) {
        final Context c = ctx.getApplicationContext();
        if (Store.get(c).folders().isEmpty() && !needsMigration(Store.get(c))) return false;
        if (!force && System.currentTimeMillis() - lastRun < 20000) return false;
        if (!running.compareAndSet(false, true)) { if (force) again = true; return false; }
        Steady.run(c, "Checking your folders", new Runnable() {
            public void run() {
                Result r = new Result();
                try {
                    do { again = false; r.add(scan(c)); } while (again);
                } catch (Throwable t) { t.printStackTrace(); }
                finally { lastRun = System.currentTimeMillis(); running.set(false); }
                if (again) start(c, true);      // asked for in the moment between the last look and the end
                final Result fr = r;
                MAIN.post(new Runnable() { public void run() { Listener l = listener; if (l != null) l.onDone(fr); } });
            }
        });
        return true;
    }

    static Result scan(final Context c) {
        Store st = Store.get(c);
        Result r = new Result();
        long began = System.nanoTime();
        Set<String> held = new HashSet<>();
        for (UriPermission p : c.getContentResolver().getPersistedUriPermissions()) if (p.isReadPermission()) held.add(p.getUri().toString());
        List<Entry> all = new ArrayList<>();
        Set<String> scanned = new HashSet<>();
        for (Store.Folder f : st.folders()) {
            if (!held.contains(f.uri)) { r.lost.add(f.name); continue; }
            try {
                Uri tree = Uri.parse(f.uri);
                int before = all.size();
                boolean whole = walk(c, tree, DocumentsContract.getTreeDocumentId(tree), f.uri, null, all, 0);
                // books found in a folder's very first scan aren't "new" — only later arrivals get the badge
                for (int i = before; i < all.size(); i++) all.get(i).fresh = f.scanned;
                // a folder inside it gave no answer: what was found is added, but nothing counts as gone
                if (whole) scanned.add(f.uri); else r.unread.add(f.name);
            } catch (Exception e) {
                e.printStackTrace();
                r.unread.add(f.name);
            }
        }
        // the list may have changed while the folders were being read: only what was read is marked, in the list as it is now
        Set<String> linked = st.markScanned(scanned);
        for (Iterator<Entry> it = all.iterator(); it.hasNext(); ) if (!linked.contains(it.next().folder)) it.remove();

        List<Entry> fresh = new ArrayList<>();
        List<Store.Book> redescribe = new ArrayList<>();
        Set<String> changedFiles = new HashSet<>();
        Set<String> seen = new HashSet<>();
        synchronized (st) {
            // what is gone is marked first, so that a file moved since the last check finds its book below
            Set<String> there = new HashSet<>();
            for (Entry e : all) there.add(e.uri);
            List<Store.Book> gone = new ArrayList<>();
            for (Store.Book b : st.books) {
                if (b.linked() && scanned.contains(b.folder) && !there.contains(b.uri) && !b.missing) {
                    b.missing = true; gone.add(b); r.changed = true;
                }
            }
            for (Entry e : all) {
                if (!seen.add(e.uri)) continue;
                Store.Book b = st.byUri(e.uri);
                if (b != null) {
                    if (b.missing) { b.missing = false; r.changed = true; }
                    if (!eq(b.sub, e.sub)) { b.sub = e.sub; r.changed = true; }
                    // what the folder said about a book Folio is changing, or has just changed, is already out of date
                    if ((b.size != e.size || b.mtime != e.mtime) && !BookEdit.changedSince(b, began)) {
                        // the file changed on disk (new cover, fixed metadata…): read it again
                        if (!redescribe.contains(b)) redescribe.add(b);
                        changedFiles.add(b.id);
                        // another file by the same name: it is known by its own size from now on
                        if (b.size != e.size) b.srcSize = e.size;
                        b.size = e.size; b.mtime = e.mtime; b.srcName = e.name;
                        r.changed = true;
                    }
                    continue;
                }
                // Moved or renamed folder: same file name + size as a linked book that went missing.
                Store.Book moved = null;
                for (Store.Book x : st.books) if (x.linked() && x.missing && x.sameFile(e.name, e.size)) { moved = x; break; }
                if (moved != null) {
                    moved.uri = e.uri; moved.folder = e.folder; moved.missing = false; moved.mtime = e.mtime; moved.sub = e.sub;
                    r.reattached++; r.changed = true;
                    continue;
                }
                // Already imported as a copy: point that entry at the original and delete the copy (keeps progress).
                Store.Book copy = null;
                for (Store.Book x : st.books) if (!x.linked() && x.sameFile(e.name, e.size)) { copy = x; break; }
                if (copy != null) {
                    // the copy is open in the reader right now: swap it on a later scan, never under the reader
                    if (copy.id.equals(ReaderActivity.OPEN_ID)) continue;
                    if (copy.file != null) {
                        File cf = new File(copy.file);
                        if (copy.size != e.size) {
                            // Folio had changed its copy (details, a new cover, Optimize): your edits stay, and the original can be optimized
                            copy.edited = true;
                            if (copy.cover != null) copy.customCover = true;
                            copy.opt = 0; copy.optReport = null; copy.attention = null;
                            BookEdit.forget(c, copy);       // those Undo copies were of Folio's file, not of this one
                        }
                        copy.size = e.size;
                        r.freed += cf.length();
                        cf.delete();
                    }
                    copy.file = null; copy.uri = e.uri; copy.folder = e.folder; copy.mtime = e.mtime; copy.missing = false; copy.sub = e.sub;
                    r.merged++; r.changed = true;
                    continue;
                }
                // read only in part: a known file at a new address has probably moved, which the next full look will tell
                if (!scanned.contains(e.folder) && known(st, e)) continue;
                fresh.add(e);
            }
            // Renamed: the same file under a new name keeps its place, bookmarks and highlights.
            List<Store.Book> lost = new ArrayList<>();
            List<BookMatch.Stamp> was = new ArrayList<>(), now = new ArrayList<>();
            for (Store.Book x : st.books) if (x.linked() && x.missing) { lost.add(x); was.add(new BookMatch.Stamp(x.folder, x.fmt, x.size, x.mtime)); }
            for (Entry e : fresh) now.add(new BookMatch.Stamp(e.folder, e.fmt, e.size, e.mtime));
            int[] from = BookMatch.renamed(was, now);
            for (int i = from.length - 1; i >= 0; i--) {
                if (from[i] < 0) continue;
                Store.Book x = lost.get(from[i]);
                Entry e = fresh.remove(i);
                if (!x.edited && x.srcName != null && Importer.prettyName(x.srcName).equals(x.title)) x.title = Importer.prettyName(e.name);
                x.uri = e.uri; x.srcName = e.name; x.sub = e.sub; x.missing = false;
                r.reattached++; r.changed = true;
            }
            for (Store.Book b : gone) if (b.missing) r.missing++;
        }
        if (r.changed) { st.save(); notifyChanged(); }

        // one-time metadata refresh (series etc.) for books described by an older version
        synchronized (st) {
            for (Store.Book b : st.books) if (b.meta < Importer.META_VERSION && "epub".equals(b.fmt) && !redescribe.contains(b)) redescribe.add(b);
        }
        for (Store.Book b : redescribe) {
            // another file now: what Optimize said about the old one no longer holds (describe reads its own mark)
            if (changedFiles.contains(b.id)) { b.opt = 0; b.attention = null; b.optReport = null; }
            try { Importer.describe(c, b); r.changed = true; } catch (Throwable ignored) { b.meta = Importer.META_VERSION; }
        }
        if (!redescribe.isEmpty()) { st.save(); notifyChanged(); }

        long now = System.currentTimeMillis();
        List<Store.Book> newEpubs = new ArrayList<>();
        for (int i = 0; i < fresh.size(); i++) {
            Entry e = fresh.get(i);
            if (fresh.size() > 2) {
                final String msg = "Adding " + (i + 1) + " of " + fresh.size() + "…";
                MAIN.post(new Runnable() { public void run() { Listener l = listener; if (l != null) l.onProgress(msg); } });
            }
            Store.Book b = new Store.Book();
            b.id = Importer.newId(); b.fmt = e.fmt; b.uri = e.uri; b.folder = e.folder;
            b.srcName = e.name; b.size = e.size; b.srcSize = e.size; b.mtime = e.mtime; b.sub = e.sub; b.fresh = e.fresh;
            b.added = now - i;   // keep folder order stable when sorting by date added
            b.title = Importer.prettyName(e.name); b.author = "";
            try { Importer.describe(c, b); } catch (Throwable t) { t.printStackTrace(); }
            // A replacement saved under a new name (old file gone): carry progress over instead of adding a duplicate.
            Store.Book old = null;
            synchronized (st) {
                for (Store.Book x : st.books)
                    if (x.linked() && x.missing && eq(x.folder, b.folder) && x.fmt.equals(b.fmt) && sameBook(x, b)) { old = x; break; }
            }
            if (old != null) {
                old.uri = b.uri; old.srcName = b.srcName; old.size = b.size; old.srcSize = b.srcSize; old.mtime = b.mtime; old.sub = b.sub; old.missing = false;
                String oldCustom = old.customCover ? old.cover : null;
                old.edited = false; old.customCover = false;
                old.opt = 0; old.attention = null; old.optReport = null;
                try { Importer.describe(c, old); } catch (Throwable ignored) {}
                if (oldCustom != null && !oldCustom.equals(old.cover)) new File(oldCustom).delete();
                if (b.cover != null && !b.cover.equals(old.cover)) new File(b.cover).delete();
                r.reattached++; r.changed = true;
                continue;
            }
            if (!st.linkedNow(b.folder)) {      // unlinked while its books were being added
                if (b.cover != null) new File(b.cover).delete();
                continue;
            }
            Backup.applyPending(c, b);
            synchronized (st) { st.books.add(b); }
            r.added++; r.changed = true;
            if ("epub".equals(b.fmt)) newEpubs.add(b);
            if ((i + 1) % 6 == 0) { st.save(); notifyChanged(); }
        }
        if (r.changed) st.save();
        // new EPUBs get cleaned up once they are all in the library (each original is backed up first)
        if (st.autoOptimize() && !newEpubs.isEmpty()) {
            notifyChanged();
            int n = 0;
            for (Store.Book b : newEpubs) {
                n++;
                if (b.opt >= EpubOptimizer.VERSION || b.id.equals(ReaderActivity.OPEN_ID)) continue;
                if (b.linked() && !writable(c, b.folder)) continue;      // read-only folder: nothing to do until you allow changes
                final String base = newEpubs.size() == 1 ? "Optimizing" : "Optimizing " + n + " of " + newEpubs.size();
                final String msg = base + "…";
                MAIN.post(new Runnable() { public void run() { Listener l = listener; if (l != null) l.onProgress(msg); } });
                try {
                    EpubOptimizer.Report rep = BookEdit.optimize(c, b, false, new BookEdit.Percent(base) {
                        void show(final String text) { MAIN.post(new Runnable() { public void run() { Listener l = listener; if (l != null) l.onProgress(text); } }); }
                    });
                    if (rep.changed) { r.optimized++; try { Importer.describe(c, b); } catch (Throwable ignored) {} }
                    if (rep.attention != null) r.attention++;
                } catch (Throwable t) { t.printStackTrace(); }
                if (n % 4 == 0) { st.save(); notifyChanged(); }
            }
            st.save();
        }
        return r;
    }

    static void notifyChanged() {
        MAIN.post(new Runnable() { public void run() { Listener l = listener; if (l != null) l.onChanged(); } });
    }

    static boolean sameBook(Store.Book a, Store.Book b) {
        String ta = norm(a.title), tb = norm(b.title);
        if (ta.isEmpty() || !ta.equals(tb)) return false;
        String aa = norm(a.author), ab = norm(b.author);
        return aa.isEmpty() || ab.isEmpty() || aa.equals(ab);
    }

    static String norm(String s) { return s == null ? "" : s.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", ""); }

    static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    static boolean needsMigration(Store st) {
        synchronized (st) { for (Store.Book b : st.books) if (b.meta < Importer.META_VERSION && "epub".equals(b.fmt)) return true; }
        return false;
    }

    private static boolean known(Store st, Entry e) {
        for (Store.Book x : st.books) if (x.linked() && x.sameFile(e.name, e.size)) return true;
        return false;
    }

    /** False when a folder inside this one couldn't be read. Throws when this one can't. */
    static boolean walk(Context c, Uri tree, String docId, String folder, String sub, List<Entry> out, int depth) {
        if (depth > 16) return true;
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        List<String> dirs = new ArrayList<>(), dirNames = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(kids, COLS, null, null, null)) {
            // no answer is not an empty folder: its books would all be taken for deleted
            if (cur == null) throw new IllegalStateException("The folder gave no list of files");
            while (cur.moveToNext()) {
                String id = cur.getString(0), name = cur.getString(1), mime = cur.getString(2);
                if (id == null || name == null) continue;
                if (name.startsWith(".")) continue;          // .obsidian, .trash, hidden files
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) { dirs.add(id); dirNames.add(name); continue; }
                String fmt = Importer.formatOf(name, mime);
                if (fmt == null) continue;
                Entry e = new Entry();
                e.uri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString();
                e.name = name; e.fmt = fmt; e.folder = folder; e.sub = sub;
                e.size = cur.isNull(3) ? 0 : cur.getLong(3);
                e.mtime = cur.isNull(4) ? 0 : cur.getLong(4);
                out.add(e);
            }
        }
        boolean whole = true;
        for (int i = 0; i < dirs.size(); i++) {
            int had = out.size();
            try { whole &= walk(c, tree, dirs.get(i), folder, sub == null ? dirNames.get(i) : sub, out, depth + 1); }
            catch (RuntimeException e) {
                e.printStackTrace();
                while (out.size() > had) out.remove(out.size() - 1);    // half a list is no list
                whole = false;
            }
        }
        return whole;
    }

    /** Display name of a picked folder. */
    public static String folderName(Context c, Uri tree) {
        try {
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            try (Cursor cur = c.getContentResolver().query(doc, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (cur != null && cur.moveToFirst() && cur.getString(0) != null) return cur.getString(0);
            }
        } catch (Exception ignored) {}
        String id = DocumentsContract.getTreeDocumentId(tree);
        int k = Math.max(id.lastIndexOf('/'), id.lastIndexOf(':'));
        return k >= 0 && k < id.length() - 1 ? id.substring(k + 1) : id;
    }

    /** Tree document id, e.g. "primary:Books/PDFs" — used to spot folders nested inside each other. */
    /** True when Folio may change (not just read) files in this linked folder. */
    public static boolean writable(Context c, String folderUri) {
        if (folderUri == null) return true;
        try {
            String want = treeId(folderUri);
            for (UriPermission p : c.getContentResolver().getPersistedUriPermissions()) {
                if (p.isWritePermission() && want != null && want.equals(treeId(p.getUri().toString()))) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    public static String treeId(String uri) {
        try { return DocumentsContract.getTreeDocumentId(Uri.parse(uri)); } catch (Exception e) { return uri; }
    }

    public static boolean contains(String parentId, String childId) {
        if (parentId.equals(childId)) return true;
        String p = parentId.endsWith("/") || parentId.endsWith(":") ? parentId : parentId + "/";
        return childId.startsWith(p);
    }
}
