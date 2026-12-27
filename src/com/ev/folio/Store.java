package com.ev.folio;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Library index (JSON file) + reader settings (SharedPreferences). */
public final class Store {
    public static final class Bookmark {
        public String pos; public String label; public float progress; public long time;
        /** Made in a PDF read as text: the first letter that was on the screen, as {@link FlowBook#letter} writes it. */
        public String at;
    }

    public static final class Highlight {
        public String id, text, note, color;
        public int sec, start, end;
        public long time;
        public float progress;
        /**
         * In a PDF: sec is the page, and these are the boxes of the marked words on it (left, top, right, bottom, one after
         * another, in points), the words exactly as the page has them, and the size of the file they were marked in.
         */
        public float[] rects;
        public String raw;
        public long fileSize;
        /** Where a PDF's words are now, when the file has changed since; not saved. */
        public int nowPage = -1;
        public float[] nowRects;
        public int page() { return nowRects != null ? nowPage : sec; }
        public float[] boxes() { return nowRects != null ? nowRects : rects; }
        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("sec", sec); o.put("start", start); o.put("end", end); o.put("text", text);
            o.put("note", note == null ? "" : note); o.put("color", color); o.put("time", time); o.put("progress", finite(progress));
            if (rects != null) {
                JSONArray a = new JSONArray();
                for (float r : rects) a.put(Math.round(finite(r) * 10) / 10.0);
                o.put("rects", a); o.put("raw", raw == null ? "" : raw); o.put("fsize", fileSize);
            }
            return o;
        }
        static Highlight fromJson(JSONObject o) {
            Highlight h = new Highlight();
            h.id = o.optString("id"); h.sec = o.optInt("sec"); h.start = o.optInt("start"); h.end = o.optInt("end");
            h.text = o.optString("text"); h.note = emptyNull(o.optString("note")); h.color = o.optString("color", "y");
            h.time = o.optLong("time"); h.progress = (float) o.optDouble("progress", 0);
            JSONArray a = o.optJSONArray("rects");
            if (a != null) {
                h.rects = new float[a.length() / 4 * 4];
                for (int i = 0; i < h.rects.length; i++) h.rects[i] = (float) finite((float) a.optDouble(i, 0));
                h.raw = emptyNull(o.optString("raw")); h.fileSize = o.optLong("fsize");
            }
            return h;
        }
    }

    public static final class Book {
        public String id, title, author, fmt, cover, srcName;
        /** Imported copy inside the app (null for linked books). */
        public String file;
        /** Linked document (content:// URI) and the linked folder it came from. */
        public String uri, folder;
        public long size, added, opened, mtime;
        /** Size of the file when it came in, before any change Folio made to it (0 = not known). */
        public long srcSize;
        public float progress;
        public String pos = "";
        /** Where you are, in words ("Chapter 5", "Page 12") for the resume pill. */
        public String where = "";
        public boolean finished, hidden, missing;
        public final List<Bookmark> bookmarks = new ArrayList<>();
        public final List<Highlight> highlights = new ArrayList<>();
        /** Series from the book's metadata (or your edit). */
        public String series;
        public float seriesIndex;
        /** You edited title/author/series (metadata refreshes leave them alone) / picked your own cover. */
        public boolean edited, customCover;
        /** Collections this book is in. */
        public final List<String> cols = new ArrayList<>();
        /** Top-level subfolder inside its linked folder ("PDFs", "EPUBs"), for automatic shelves. */
        public String sub;
        /** Eligible for the "New" badge (added after the folder's first scan). */
        public boolean fresh;
        /** Metadata version, so older entries get series etc. filled in once. */
        public int meta;
        /** "fiction" / "nonfiction" / null, from the subject tags; genreUser = you picked it (metadata refresh leaves it). */
        public String genre;
        public boolean genreUser;
        /** More details (from the EPUB's metadata, or your edits for other formats). */
        public String authorSort, isbn, publisher, language, description;
        public int year;
        public final List<String> subjects = new ArrayList<>();
        /** Every author as {name, sort name}. */
        public final List<String[]> authors = new ArrayList<>();
        /** Why Optimize won't touch this book (DRM, PDF-style…), or null. */
        public String attention;
        /** Optimizer version that last looked at this book, what it reported (one line each) and when. */
        public int opt;
        public String optReport;
        /** The last time a change couldn't be written into this book's file: what happened, in words. */
        public String problem;
        public long optTime;

        /** The book's details as an editable set. */
        public OpfMeta details() {
            OpfMeta m = new OpfMeta();
            m.title = title == null ? "" : title;
            if (!authors.isEmpty()) for (String[] a : authors) m.authors.add(new String[]{a[0], a[1] == null ? "" : a[1]});
            else if (author != null && !author.isEmpty()) m.authors.add(new String[]{author, authorSort == null ? "" : authorSort});
            m.series = series == null ? "" : series; m.seriesIndex = seriesIndex;
            m.year = year > 0 ? String.format(Locale.ROOT, "%04d", year) : ""; m.isbn = nz(isbn); m.publisher = nz(publisher);
            m.language = nz(language); m.description = nz(description);
            m.subjects.addAll(subjects);
            return m;
        }

        /** Takes details over from an edit or from the file. */
        public void setDetails(OpfMeta m) {
            if (!m.title.trim().isEmpty()) title = m.title.trim();
            authors.clear();
            for (String[] a : m.authors) if (!a[0].trim().isEmpty()) authors.add(new String[]{a[0].trim(), a[1] == null || a[1].trim().isEmpty() ? OpfMeta.sortName(a[0].trim()) : a[1].trim()});
            OpfMeta t = new OpfMeta();
            t.authors.addAll(authors);
            author = t.authorLine();
            authorSort = t.authorSort();
            series = m.series.trim().isEmpty() ? null : m.series.trim();
            seriesIndex = series == null ? 0 : m.seriesIndex;
            try { year = m.year.trim().isEmpty() ? 0 : Integer.parseInt(m.year.trim()); } catch (NumberFormatException e) { year = 0; }
            isbn = m.isbn.trim(); publisher = m.publisher.trim(); language = m.language.trim(); description = m.description.trim();
            subjects.clear();
            for (String s : m.subjects) if (!s.trim().isEmpty() && !subjects.contains(s.trim())) subjects.add(s.trim());
        }

        static String nz(String s) { return s == null ? "" : s; }

        public boolean linked() { return uri != null && !uri.isEmpty(); }
        /** Whether this file (original name and size) is this book, before or after Folio changed it. */
        public boolean sameFile(String name, long fileSize) { return BookMatch.sameFile(name, fileSize, srcName, size, srcSize); }
        public BookMatch.Cand cand() { return new BookMatch.Cand(srcName != null && !srcName.isEmpty() ? srcName : title, fmt, size, srcSize); }
        public boolean isNote() { return "md".equals(fmt); }
        public boolean shown() { return !hidden && !missing; }
        public boolean isNew() { return fresh && opened == 0 && !finished && System.currentTimeMillis() - added < 7L * 86400000L; }
        public boolean reading() { return !finished && (opened > 0 || progress > 0.001f); }
        public String seriesLabel() {
            if (series == null || series.isEmpty()) return null;
            if (seriesIndex <= 0) return series;
            String n = seriesIndex == (int) seriesIndex ? String.valueOf((int) seriesIndex) : String.valueOf(seriesIndex);
            return series + " #" + n;
        }
        public String kindLabel() {
            switch (fmt) {
                case "epub": return "EPUB";
                case "pdf": return "PDF";
                case "md": return "Markdown";
                case "docx": return "Word";
                case "xlsx": return "Excel";
                case "pptx": return "PowerPoint";
                default: return "Text";
            }
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("title", title); o.put("author", author == null ? "" : author);
            o.put("fmt", fmt); o.put("file", file == null ? "" : file); o.put("cover", cover == null ? "" : cover);
            o.put("uri", uri == null ? "" : uri); o.put("folder", folder == null ? "" : folder);
            o.put("src", srcName == null ? "" : srcName);
            o.put("size", size); o.put("srcSize", srcSize); o.put("added", added); o.put("opened", opened); o.put("mtime", mtime);
            o.put("progress", finite(progress)); o.put("pos", pos); o.put("where", where == null ? "" : where);
            o.put("finished", finished); o.put("hidden", hidden); o.put("missing", missing);
            JSONArray bm = new JSONArray();
            for (Bookmark b : bookmarks) {
                JSONObject j = new JSONObject();
                j.put("pos", b.pos); j.put("label", b.label); j.put("progress", finite(b.progress)); j.put("time", b.time);
                if (b.at != null) j.put("at", b.at);
                bm.put(j);
            }
            o.put("bookmarks", bm);
            JSONArray hl = new JSONArray();
            for (Highlight h : highlights) hl.put(h.toJson());
            o.put("highlights", hl);
            o.put("series", series == null ? "" : series); o.put("seriesIndex", finite(seriesIndex));
            o.put("edited", edited); o.put("customCover", customCover);
            o.put("cols", new JSONArray(cols));
            o.put("sub", sub == null ? "" : sub); o.put("fresh", fresh); o.put("meta", meta);
            o.put("genre", genre == null ? "" : genre); o.put("genreUser", genreUser);
            o.put("asort", nz(authorSort)); o.put("isbn", nz(isbn)); o.put("pub", nz(publisher)); o.put("lang", nz(language));
            o.put("desc", nz(description)); o.put("year", year); o.put("subj", new JSONArray(subjects));
            JSONArray au = new JSONArray();
            for (String[] a : authors) { JSONArray one = new JSONArray(); one.put(a[0]); one.put(a[1] == null ? "" : a[1]); au.put(one); }
            o.put("authors", au);
            o.put("attn", nz(attention)); o.put("opt", opt); o.put("optRep", nz(optReport)); o.put("optTime", optTime); o.put("problem", nz(problem));
            return o;
        }

        static Book fromJson(JSONObject o) {
            Book b = new Book();
            b.id = o.optString("id"); b.title = o.optString("title"); b.author = o.optString("author");
            b.fmt = o.optString("fmt");
            b.file = emptyNull(o.optString("file"));
            b.cover = emptyNull(o.optString("cover"));
            b.uri = emptyNull(o.optString("uri"));
            b.folder = emptyNull(o.optString("folder"));
            b.srcName = o.optString("src");
            b.size = o.optLong("size"); b.srcSize = o.optLong("srcSize"); b.added = o.optLong("added"); b.opened = o.optLong("opened"); b.mtime = o.optLong("mtime");
            b.progress = (float) o.optDouble("progress", 0); b.pos = o.optString("pos"); b.where = o.optString("where");
            b.finished = o.optBoolean("finished"); b.hidden = o.optBoolean("hidden"); b.missing = o.optBoolean("missing");
            JSONArray bm = o.optJSONArray("bookmarks");
            if (bm != null) for (int i = 0; i < bm.length(); i++) {
                JSONObject j = bm.optJSONObject(i);
                if (j == null) continue;
                Bookmark k = new Bookmark();
                k.pos = j.optString("pos"); k.label = j.optString("label");
                k.progress = (float) j.optDouble("progress", 0); k.time = j.optLong("time");
                k.at = emptyNull(j.optString("at"));
                b.bookmarks.add(k);
            }
            JSONArray hl = o.optJSONArray("highlights");
            if (hl != null) for (int i = 0; i < hl.length(); i++) {
                JSONObject j = hl.optJSONObject(i);
                if (j != null) b.highlights.add(Highlight.fromJson(j));
            }
            b.series = emptyNull(o.optString("series")); b.seriesIndex = (float) o.optDouble("seriesIndex", 0);
            b.edited = o.optBoolean("edited"); b.customCover = o.optBoolean("customCover");
            JSONArray cs = o.optJSONArray("cols");
            if (cs != null) for (int i = 0; i < cs.length(); i++) b.cols.add(cs.optString(i));
            b.sub = emptyNull(o.optString("sub")); b.fresh = o.optBoolean("fresh"); b.meta = o.optInt("meta");
            b.genre = emptyNull(o.optString("genre")); b.genreUser = o.optBoolean("genreUser");
            b.authorSort = emptyNull(o.optString("asort")); b.isbn = o.optString("isbn"); b.publisher = o.optString("pub");
            b.language = o.optString("lang"); b.description = o.optString("desc"); b.year = o.optInt("year");
            JSONArray sj = o.optJSONArray("subj");
            if (sj != null) for (int i = 0; i < sj.length(); i++) b.subjects.add(sj.optString(i));
            JSONArray au = o.optJSONArray("authors");
            if (au != null) for (int i = 0; i < au.length(); i++) { JSONArray one = au.optJSONArray(i); if (one != null) b.authors.add(new String[]{one.optString(0), one.optString(1)}); }
            b.attention = emptyNull(o.optString("attn")); b.opt = o.optInt("opt"); b.optReport = emptyNull(o.optString("optRep")); b.optTime = o.optLong("optTime"); b.problem = emptyNull(o.optString("problem"));
            if (b.optReport != null && b.optReport.contains("isn't allowed to change")) { b.optReport = null; b.opt = 0; }
            return b;
        }
    }

    public static final class Folder { public String uri, name; public boolean scanned; }
    public static final class Collection { public String id, name; }

    /** JSON has no "not a number" or infinity, and one such value anywhere (a book that says it is number "NaN" in its series) would stop the whole library from being saved. */
    static double finite(float v) { return Float.isNaN(v) || Float.isInfinite(v) ? 0 : v; }

    static String emptyNull(String s) { return s == null || s.isEmpty() ? null : s; }

    private static Store inst;
    public static synchronized Store get(Context c) {
        if (inst == null) inst = new Store(c.getApplicationContext());
        return inst;
    }

    final Context ctx;
    final File file, placeFile;
    public final List<Book> books = new ArrayList<>();
    public final SharedPreferences prefs;

    private Store(Context c) {
        ctx = c;
        file = new File(c.getFilesDir(), "library.json");
        placeFile = new File(c.getFilesDir(), "place.json");
        prefs = c.getSharedPreferences("folio", Context.MODE_PRIVATE);
        load();
    }

    public File booksDir() { File d = new File(ctx.getFilesDir(), "books"); d.mkdirs(); return d; }
    public File coversDir() { File d = new File(ctx.getFilesDir(), "covers"); d.mkdirs(); return d; }

    /** Something went wrong while the library was read: for the library screen to say, once. */
    String trouble;

    synchronized void load() {
        books.clear();
        boolean damaged = false;
        File bak = new File(file.getPath() + ".bak");
        if (file.exists()) {
            try {
                parse(readText(file));
                readPlace();
                // a known-good copy, so one damaged write can never empty the library
                try { copyFile(file, bak); } catch (IOException ignored) {}
                return;
            } catch (Exception e) {
                e.printStackTrace();
                damaged = true;
                books.clear();
                // keep the unreadable file for rescue instead of overwriting it with an empty library on the next save
                file.renameTo(new File(file.getPath() + ".bad-" + System.currentTimeMillis()));
            }
        }
        if (bak.exists()) {
            try { parse(readText(bak)); } catch (Exception e) { e.printStackTrace(); books.clear(); }
        }
        if (damaged) trouble = books.isEmpty() ? "Folio couldn't read its library file. Link your folder again, or restore a backup in Settings." : "Folio's library file was damaged, so its last good copy is in use. Your latest changes may be missing.";
    }

    private void parse(String json) throws JSONException {
        JSONArray a = new JSONArray(json);
        for (int i = 0; i < a.length(); i++) {
            Book b = Book.fromJson(a.getJSONObject(i));
            if (b.srcSize <= 0) {
                // from before 2.5.1: the size it came in with is the Undo original's, if Folio changed it and still keeps that
                File orig = BookEdit.original(ctx, b);
                b.srcSize = orig.exists() ? orig.length() : b.size;
            }
            if (b.linked() || (b.file != null && new File(b.file).exists())) books.add(b);
        }
    }

    static void copyFile(File from, File to) throws IOException {
        try (InputStream in = new FileInputStream(from); OutputStream o = new FileOutputStream(to)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
    }

    /** Disk writes happen here, one at a time, so a page turn never waits for the file system. */
    private static final java.util.concurrent.ExecutorService WRITER = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Object writeLock = new Object();
    private String pendingJson;
    /** Every save gets a number, so what was known later always wins on disk, whichever thread gets there first. */
    private long saves, pendingAt, pendingPlaceAt, libraryAt, placeAt;
    private String pendingPlace, placeOf;

    /** What is still to be carried into a book before it is saved: a PDF being read as text has its marks as places in the text. */
    Runnable before;

    /** Saves the library: the snapshot is taken now, the file is written in the background (newest snapshot wins). */
    public void save() {
        if (before != null && android.os.Looper.getMainLooper().isCurrentThread()) before.run();
        long at;
        synchronized (writeLock) { at = ++saves; }
        final String json = serialize();
        if (json == null) return;
        synchronized (writeLock) {
            boolean queued = pendingJson != null;
            if (queued && at < pendingAt) return;       // another thread saved later and is waiting already
            pendingJson = json; pendingAt = at;
            if (queued) return;
        }
        WRITER.execute(new Runnable() { public void run() {
            String j; long at;
            synchronized (writeLock) { j = pendingJson; at = pendingAt; pendingJson = null; }
            if (j == null || at < libraryAt) return;
            boolean ok = write(file, j);
            saved(ok);
            if (!ok) return;
            libraryAt = at;
            if (!placeFile.exists()) return;
            // the library now holds this place too, unless a page was turned while it was being put together
            if (placeAt < at) placeFile.delete();
            else try { writePlace(readText(placeFile)); } catch (IOException e) { e.printStackTrace(); }
        } });
    }

    /**
     * Saves only the place in the book being read. It goes in a small file of its own, because writing the whole library
     * again after every page is slow and costs battery. The next save() takes it over, and leaving the book does that.
     */
    public void savePlace(Book b) {
        boolean first;
        synchronized (writeLock) { first = !b.id.equals(placeOf); placeOf = b.id; }
        if (first) { save(); return; }                  // the file holds one book, so the one before has to be in the library
        String json;
        synchronized (writeLock) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", b.id); o.put("pos", b.pos); o.put("where", b.where == null ? "" : b.where);
                o.put("progress", finite(b.progress)); o.put("opened", b.opened); o.put("finished", b.finished);
                json = o.toString();
            } catch (JSONException e) { e.printStackTrace(); return; }
            boolean queued = pendingPlace != null;
            pendingPlace = json; pendingPlaceAt = ++saves;
            if (queued) return;
        }
        WRITER.execute(new Runnable() { public void run() {
            String j; long at;
            synchronized (writeLock) { j = pendingPlace; at = pendingPlaceAt; pendingPlace = null; }
            if (j == null || at < libraryAt) return;
            placeAt = at;
            writePlace(j);
        } });
    }

    /** The place says which library.json it belongs to, so it never counts after a library written later. */
    private void writePlace(String json) {
        try {
            JSONObject o = new JSONObject(json);
            o.put("libTime", file.lastModified()); o.put("libSize", file.length());
            saved(write(placeFile, o.toString()));
        } catch (JSONException e) { e.printStackTrace(); }
    }

    /** Folio was closed mid-book, before a full save: the last page read is in the small file. */
    private void readPlace() {
        if (!placeFile.exists()) return;
        try {
            JSONObject o = new JSONObject(readText(placeFile));
            if (o.optLong("libTime") != file.lastModified() || o.optLong("libSize") != file.length()) return;
            Book b = byId(o.optString("id"));
            if (b == null) return;
            b.pos = o.optString("pos"); b.where = o.optString("where"); b.progress = (float) o.optDouble("progress", 0);
            b.opened = o.optLong("opened"); b.finished = o.optBoolean("finished");
        } catch (Exception e) { e.printStackTrace(); }
    }

    /** The library as JSON. Another thread may be changing a book's lists right now; if so, try again. */
    private synchronized String serialize() {
        for (int attempt = 0; attempt < 24; attempt++) {
            try {
                JSONArray a = new JSONArray();
                for (Book b : books) a.put(b.toJson());
                return a.toString();
            } catch (ConcurrentModificationException e) {
                // giving up would lose this save, so it waits a moment for the other thread to finish
                if (attempt < 3) Thread.yield(); else android.os.SystemClock.sleep(4);
            } catch (Exception e) {
                e.printStackTrace();
                return null;
            }
        }
        return null;
    }

    private boolean failing;
    /** A full phone can't take the library any more: that is said the first time, not found out later. The next save has everything again. */
    private void saved(boolean ok) {
        if (ok) { failing = false; return; }
        if (failing) return;
        failing = true;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() { public void run() {
            Ui.toast(ctx, "Couldn't save your place. Is the phone's storage full?");
        } });
    }

    private static boolean write(File file, String json) {
        try {
            File tmp = new File(file.getPath() + ".tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                o.write(json.getBytes(StandardCharsets.UTF_8));
                o.getFD().sync();
            }
            if (tmp.renameTo(file)) return true;
            file.delete();
            return tmp.renameTo(file);
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    public synchronized Book byId(String id) {
        for (Book b : books) if (b.id.equals(id)) return b;
        return null;
    }

    public synchronized Book byUri(String uri) {
        for (Book b : books) if (uri.equals(b.uri)) return b;
        return null;
    }

    /** A book already in the library with this original file name and size (imported or linked). */
    public synchronized Book findDuplicate(String srcName, long size) {
        for (Book b : books) if (!b.missing && b.sameFile(srcName, size)) return b;
        return null;
    }

    public synchronized List<Book> snapshot() { return new ArrayList<>(books); }

    public synchronized void add(Book b) { books.add(b); save(); }

    /** Imported copies are deleted; linked books are only hidden (the file belongs to you). */
    public synchronized void remove(Book b) {
        if (b.linked()) {
            b.hidden = true;
        } else {
            books.remove(b);
            if (b.file != null) new File(b.file).delete();
            if (b.cover != null) new File(b.cover).delete();
            dropExtras(b);
        }
        save();
    }

    /** Drops a book completely (its file has been deleted from the folder). */
    public synchronized void forget(Book b) {
        books.remove(b);
        if (b.file != null) new File(b.file).delete();
        if (b.cover != null) new File(b.cover).delete();
        dropExtras(b);
        save();
    }

    /** What Folio keeps about a book outside the index: Undo copies of its file, folded headings, zoom. */
    void dropExtras(Book b) {
        BookEdit.forget(ctx, b);
        PdfView.sizesFile(ctx, b.id).delete();
        PdfPass.forget(ctx, b.id);
        prefs.edit().remove("folds_" + b.id).remove("zoom_" + b.id).remove("pace_" + b.id).remove("pview_" + b.id)
                .remove("flow_on_" + b.id).remove("flow_at_" + b.id).remove("folds_" + b.id + "_t").remove("zoom_" + b.id + "_t").remove("pace_" + b.id + "_t").apply();
    }

    public synchronized void unhideAll() {
        for (Book b : books) b.hidden = false;
        save();
    }

    public synchronized int hiddenCount() {
        int n = 0;
        for (Book b : books) if (b.hidden && !b.missing) n++;
        return n;
    }

    public synchronized int shownCount() {
        int n = 0;
        for (Book b : books) if (b.shown()) n++;
        return n;
    }

    public synchronized long importedBytes() {
        long n = 0;
        for (Book b : books) if (!b.linked() && b.file != null) n += new File(b.file).length();
        return n;
    }

    public synchronized int importedCount() {
        int n = 0;
        for (Book b : books) if (!b.linked()) n++;
        return n;
    }

    public synchronized Book lastOpened() {
        Book best = null;
        for (Book b : books) if (b.shown() && b.opened > 0 && !b.finished && (best == null || b.opened > best.opened)) best = b;
        return best;
    }

    // ---------- linked folders ----------
    public synchronized List<Folder> folders() {
        List<Folder> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("folders", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Folder f = new Folder();
                f.uri = o.getString("uri"); f.name = o.optString("name", "Folder"); f.scanned = o.optBoolean("scanned");
                out.add(f);
            }
        } catch (JSONException ignored) {}
        return out;
    }

    public synchronized void saveFolders(List<Folder> fs) {
        JSONArray a = new JSONArray();
        try {
            for (Folder f : fs) { JSONObject o = new JSONObject(); o.put("uri", f.uri); o.put("name", f.name); o.put("scanned", f.scanned); a.put(o); }
        } catch (JSONException ignored) {}
        prefs.edit().putString("folders", a.toString()).apply();
    }

    /** Marks folders as read once. Returns the addresses of all folders linked right now. */
    public synchronized Set<String> markScanned(Set<String> uris) {
        List<Folder> fs = folders();
        Set<String> now = new HashSet<>();
        boolean changed = false;
        for (Folder f : fs) {
            now.add(f.uri);
            if (!f.scanned && uris.contains(f.uri)) { f.scanned = true; changed = true; }
        }
        if (changed) saveFolders(fs);
        return now;
    }

    public synchronized boolean linkedNow(String folderUri) {
        for (Folder f : folders()) if (f.uri.equals(folderUri)) return true;
        return false;
    }

    public synchronized int countIn(String folderUri) {
        int n = 0;
        for (Book b : books) if (folderUri.equals(b.folder) && b.shown()) n++;
        return n;
    }

    /** Drops every book that came from a folder (used when unlinking it). */
    public synchronized void removeFolderBooks(String folderUri) {
        List<Book> leaving = new ArrayList<>();
        for (Book b : books) if (folderUri.equals(b.folder)) leaving.add(b);
        Backup.hold(ctx, leaving);
        Iterator<Book> it = books.iterator();
        while (it.hasNext()) {
            Book b = it.next();
            if (folderUri.equals(b.folder)) {
                it.remove();
                if (b.cover != null) new File(b.cover).delete();
                dropExtras(b);
            }
        }
        save();
    }

    // ---------- collections ----------
    public synchronized List<Collection> collections() {
        List<Collection> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("collections", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Collection c = new Collection(); c.id = o.getString("id"); c.name = o.optString("name");
                out.add(c);
            }
        } catch (JSONException ignored) {}
        return out;
    }

    public synchronized void saveCollections(List<Collection> cs) {
        JSONArray a = new JSONArray();
        try { for (Collection c : cs) { JSONObject o = new JSONObject(); o.put("id", c.id); o.put("name", c.name); a.put(o); } } catch (JSONException ignored) {}
        prefs.edit().putString("collections", a.toString()).apply();
    }

    public synchronized Collection addCollection(String name) {
        List<Collection> cs = collections();
        Collection c = new Collection(); c.id = "c" + Long.toString(System.currentTimeMillis(), 36); c.name = name;
        cs.add(c);
        saveCollections(cs);
        return c;
    }

    public synchronized void deleteCollection(String id) {
        List<Collection> cs = collections();
        Iterator<Collection> it = cs.iterator();
        while (it.hasNext()) if (it.next().id.equals(id)) it.remove();
        saveCollections(cs);
        for (Book b : books) b.cols.remove(id);
        save();
    }

    public synchronized void renameCollection(String id, String name) {
        List<Collection> cs = collections();
        for (Collection c : cs) if (c.id.equals(id)) c.name = name;
        saveCollections(cs);
    }

    /** Distinct top-level subfolders of shown books (for automatic shelves). */
    public synchronized List<String> subfolders() {
        TreeSet<String> s = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Book b : books) if (b.shown() && b.sub != null) s.add(b.sub);
        return new ArrayList<>(s);
    }

    public List<String> strList(String key) {
        List<String> out = new ArrayList<>();
        try { JSONArray a = new JSONArray(prefs.getString(key, "[]")); for (int i = 0; i < a.length(); i++) out.add(a.getString(i)); }
        catch (JSONException ignored) {}
        return out;
    }

    public void putList(String key, List<String> v) { prefs.edit().putString(key, new JSONArray(v).toString()).apply(); }

    // ---------- settings ----------
    public int theme() { return prefs.getInt("theme", 0); }
    public int fontSize() { return prefs.getInt("size", 19); }
    public int margin() { return prefs.getInt("margin", 1); }
    public boolean justify() { return prefs.getBoolean("justify", false); }
    public boolean paged(boolean note) { return prefs.getBoolean(note ? "paged_note" : "paged_book", !note); }
    public boolean volumeKeys() { return prefs.getBoolean("volkeys", true); }
    /** Minutes without a touch before the screen may turn off while reading (0 = it stays on). */
    public int awake() { return prefs.getInt("awake", 10); }
    public boolean pdfNight() { return prefs.getBoolean("pdf_night", false); }
    public int sort() { return prefs.getInt("sort", 0); }
    public boolean groupByStatus() { return prefs.getBoolean("group", false); }
    public boolean hideFinished() { return prefs.getBoolean("hide_finished", false); }
    public boolean showTitles() { return prefs.getBoolean("titles", true); }
    public boolean autoOptimize() { return prefs.getBoolean("auto_optimize", true); }
    /** Days to keep the originals of changed books (0 = forever). */
    public int keepOriginals() { return prefs.getInt("keep_originals", 30); }
    /** Your own subtitle for a series ("Sacred texts"), or null to show the author automatically. */
    public String seriesSub(String series) { String v = prefs.getString("ssub_" + series, null); return v == null || v.trim().isEmpty() ? null : v.trim(); }
    public void setSeriesSub(String series, String sub) {
        if (sub == null || sub.trim().isEmpty()) prefs.edit().remove("ssub_" + series).apply(); else prefs.edit().putString("ssub_" + series, sub.trim()).apply();
    }
    public int coverFit() { return prefs.getInt("cover_fit", 3); }
    public int maxStretch() { return prefs.getInt("max_stretch", 8); }
    /** Pushes the cover-fit settings to CoverView. */
    public void applyCoverFit() { CoverView.FIT = coverFit(); CoverView.MAX_STRETCH = maxStretch() / 100f; }
    public boolean showPill() { return prefs.getBoolean("pill", true); }
    public boolean folderShelves() { return prefs.getBoolean("dir_shelves", true); }
    public void put(String k, int v) { prefs.edit().putInt(k, v).apply(); }
    public void put(String k, boolean v) { prefs.edit().putBoolean(k, v).apply(); }
    public void put(String k, String v) { prefs.edit().putString(k, v).apply(); }

    public static String readText(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) { return readText(in); }
    }

    public static String readText(InputStream in) throws IOException {
        // UTF-8 or UTF-16; older books and text files name another encoding or are plain Western text (é, “quotes”)
        return Xh.decode(readAll(in))[0];
    }

    public static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }
}
