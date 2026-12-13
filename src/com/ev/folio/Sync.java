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
        public final List<String> lost = new ArrayList<>();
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
    static volatile long lastRun, lastElapsed, lastFullElapsed;
    private static volatile Set<String> knownRoots = Collections.emptySet();
    private static final Set<String> dirtyRoots = Collections.synchronizedSet(new HashSet<String>());
    private static final Map<String, android.database.ContentObserver> observers = new HashMap<>(); // scan worker only

    private static void observeRoots(Context c, Set<String> roots) {
        Iterator<Map.Entry<String, android.database.ContentObserver>> it = observers.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, android.database.ContentObserver> e = it.next();
            if (!roots.contains(e.getKey())) {
                try { c.getContentResolver().unregisterContentObserver(e.getValue()); } catch (Exception ignored) {}
                it.remove(); dirtyRoots.remove(e.getKey());
            }
        }
        for (final String root : roots) if (!observers.containsKey(root)) {
            android.database.ContentObserver o = new android.database.ContentObserver(null) {
                @Override public void onChange(boolean selfChange) { dirtyRoots.add(root); }
            };
            try {
                Uri u = Uri.parse(root);
                c.getContentResolver().registerContentObserver(DocumentsContract.buildDocumentUriUsingTree(u, DocumentsContract.getTreeDocumentId(u)), true, o);
                c.getContentResolver().registerContentObserver(DocumentsContract.buildChildDocumentsUriUsingTree(u, DocumentsContract.getTreeDocumentId(u)), true, o);
                observers.put(root, o);
            } catch (Exception ignored) { try { c.getContentResolver().unregisterContentObserver(o); } catch (Exception ignored2) {} }
        }
        knownRoots = new HashSet<>(roots);
    }
    static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static boolean isRunning() { return running.get(); }
    public static long lastRun() { return lastRun; }

    /** Starts a background scan. Unless forced, skips if one ran in the last five minutes (longer in battery saver). */
    public static boolean start(final Context ctx, boolean force) {
        final Context c = ctx.getApplicationContext();
        Store st = Store.get(c);
        final Set<String> roots = new HashSet<>();
        for (Store.Folder f : st.folders()) roots.add(f.uri);
        boolean migration = needsMigration(st);
        if (roots.isEmpty() && knownRoots.isEmpty() && !migration) return false;
        android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
        boolean constrained = pm != null && (pm.isPowerSaveMode() || (android.os.Build.VERSION.SDK_INT >= 29 && pm.getCurrentThermalStatus() >= android.os.PowerManager.THERMAL_STATUS_MODERATE));
        long interval = constrained ? 30 * 60000L : 5 * 60000L;
        long now = android.os.SystemClock.elapsedRealtime();
        final boolean full = force || lastFullElapsed == 0 || now - lastFullElapsed >= interval || !roots.equals(knownRoots);
        final Set<String> selected;
        synchronized (dirtyRoots) { selected = full ? new HashSet<>(roots) : new HashSet<>(dirtyRoots); }
        selected.retainAll(roots);
        if (!full && !migration && (selected.isEmpty() || now - lastElapsed < (constrained ? 120000L : 20000L))) return false;
        if (!running.compareAndSet(false, true)) return false;
        new Thread(new Runnable() {
            public void run() {
                Result r;
                try {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                    observeRoots(c, roots);
                    dirtyRoots.removeAll(selected);
                    r = scan(c, selected);
                    if (full) lastFullElapsed = android.os.SystemClock.elapsedRealtime();
                }
                catch (Throwable t) { dirtyRoots.addAll(selected); t.printStackTrace(); r = new Result(); }
                finally { lastRun = System.currentTimeMillis(); lastElapsed = android.os.SystemClock.elapsedRealtime(); running.set(false); }
                final Result fr = r;
                MAIN.post(new Runnable() { public void run() { Listener l = listener; if (l != null) l.onDone(fr); } });
            }
        }, "folio-sync").start();
        return true;
    }

    static Result scan(final Context c) {
        Set<String> selected = new HashSet<>();
        for (Store.Folder f : Store.get(c).folders()) selected.add(f.uri);
        return scan(c, selected);
    }
    static Result scan(final Context c, Set<String> selected) {
        Store st = Store.get(c);
        Result r = new Result();
        Set<String> held = new HashSet<>();
        for (UriPermission p : c.getContentResolver().getPersistedUriPermissions()) if (p.isReadPermission()) held.add(p.getUri().toString());
        List<Entry> all = new ArrayList<>();
        Set<String> scanned = new HashSet<>();
        List<Store.Folder> folders = st.folders();
        boolean foldersChanged = false;
        for (Store.Folder f : folders) {
            if (!selected.contains(f.uri)) continue;
            if (!held.contains(f.uri)) { r.lost.add(f.name); continue; }
            int before = all.size();
            try {
                Uri tree = Uri.parse(f.uri);
                walk(c, tree, DocumentsContract.getTreeDocumentId(tree), f.uri, null, all, 0);
                // books found in a folder's very first scan aren't "new" — only later arrivals get the badge
                for (int i = before; i < all.size(); i++) all.get(i).fresh = f.scanned;
                scanned.add(f.uri);
                if (!f.scanned) { f.scanned = true; foldersChanged = true; }
            } catch (Exception e) {
                while (all.size() > before) all.remove(all.size() - 1);
                dirtyRoots.add(f.uri);
                e.printStackTrace();
                r.lost.add(f.name);
            }
        }
        if (foldersChanged) synchronized (st) {
            List<Store.Folder> current = st.folders();
            for (Store.Folder f : current) if (scanned.contains(f.uri)) f.scanned = true;
            st.saveFolders(current);
        }

        List<Entry> fresh = new ArrayList<>();
        List<Store.Book> redescribe = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        synchronized (st) {
            Map<String, Store.Book> byUri = new HashMap<>();
            for (Store.Book b : st.books) if (b.uri != null) byUri.put(b.uri, b);
            for (Entry e : all) {
                if (!seen.add(e.uri)) continue;
                Store.Book b = byUri.get(e.uri);
                if (b != null) {
                    if (b.missing) { b.missing = false; r.changed = true; }
                    if (!eq(b.sub, e.sub)) { b.sub = e.sub; r.changed = true; }
                    if (b.size != e.size || b.mtime != e.mtime) {
                        // the file changed on disk (new cover, fixed metadata…): read it again
                        if (!redescribe.contains(b)) redescribe.add(b);
                        b.size = e.size; b.mtime = e.mtime; b.srcName = e.name;
                        r.changed = true;
                    }
                    continue;
                }
                // Moved or renamed folder: same file name + size as a linked book that went missing.
                Store.Book moved = null;
                for (Store.Book x : st.books) if (x.linked() && x.missing && x.size == e.size && e.name.equals(x.srcName)) { moved = x; break; }
                if (moved != null) {
                    byUri.remove(moved.uri); byUri.put(e.uri, moved);
                    moved.uri = e.uri; moved.folder = e.folder; moved.missing = false; moved.mtime = e.mtime; moved.sub = e.sub;
                    r.reattached++; r.changed = true;
                    continue;
                }
                // Already imported as a copy: point that entry at the original and delete the copy (keeps progress).
                Store.Book copy = null;
                for (Store.Book x : st.books) if (!x.linked() && x.size == e.size && e.name.equals(x.srcName)) { copy = x; break; }
                if (copy != null) {
                    if (copy.file != null) {
                        File cf = new File(copy.file);
                        r.freed += cf.length();
                        cf.delete();
                    }
                    byUri.put(e.uri, copy);
                    copy.file = null; copy.uri = e.uri; copy.folder = e.folder; copy.mtime = e.mtime; copy.missing = false; copy.sub = e.sub;
                    r.merged++; r.changed = true;
                    continue;
                }
                fresh.add(e);
            }
            for (Store.Book b : st.books) {
                if (b.linked() && scanned.contains(b.folder) && !seen.contains(b.uri) && !b.missing) {
                    b.missing = true; r.missing++; r.changed = true;
                }
            }
        }
        if (r.changed) { st.save(); notifyChanged(); }

        // one-time metadata refresh (series etc.) for books described by an older version
        synchronized (st) {
            for (Store.Book b : st.books) if (b.meta < Importer.META_VERSION && "epub".equals(b.fmt) && !redescribe.contains(b)) redescribe.add(b);
        }
        for (Store.Book b : redescribe) {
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
            b.srcName = e.name; b.size = e.size; b.mtime = e.mtime; b.sub = e.sub; b.fresh = e.fresh;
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
                old.uri = b.uri; old.srcName = b.srcName; old.size = b.size; old.mtime = b.mtime; old.sub = b.sub; old.missing = false;
                String oldCustom = old.customCover ? old.cover : null;
                old.edited = false; old.customCover = false;
                try { Importer.describe(c, old); } catch (Throwable ignored) {}
                if (oldCustom != null && !oldCustom.equals(old.cover)) new File(oldCustom).delete();
                if (b.cover != null && !b.cover.equals(old.cover)) new File(b.cover).delete();
                r.reattached++; r.changed = true;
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
                final String msg = "Optimizing " + n + " of " + newEpubs.size() + "…";
                MAIN.post(new Runnable() { public void run() { Listener l = listener; if (l != null) l.onProgress(msg); } });
                try {
                    EpubOptimizer.Report rep = BookEdit.optimize(c, b, false);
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

    static void walk(Context c, Uri tree, String docId, String folder, String sub, List<Entry> out, int depth) {
        if (depth > 16) return;
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        List<String> dirs = new ArrayList<>(), dirNames = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(kids, COLS, null, null, null)) {
            if (cur == null) throw new IllegalStateException("Folder provider returned no cursor");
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
        for (int i = 0; i < dirs.size(); i++) walk(c, tree, dirs.get(i), folder, sub == null ? dirNames.get(i) : sub, out, depth + 1);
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
