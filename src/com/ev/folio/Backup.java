package com.ev.folio;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Backup = reading state + settings, not the books themselves. Books are matched by original file name + size,
 * so a restore works after a reinstall: entries for books that aren't in the library yet wait until a folder
 * scan or import brings them in.
 */
public final class Backup {
    static final Set<String> SKIP_PREFS = new HashSet<>(Arrays.asList("folders", "backup_dir", "backup_dir_name", "last_backup", "backup_told", "pending_restore"));

    static String key(Store.Book b) { return (b.srcName != null && !b.srcName.isEmpty() ? b.srcName : b.title) + "|" + b.size; }

    public static JSONObject export(Context c) throws JSONException {
        Store st = Store.get(c);
        JSONObject o = new JSONObject();
        o.put("app", "folio"); o.put("version", 1); o.put("time", System.currentTimeMillis());
        JSONObject prefs = new JSONObject();
        for (Map.Entry<String, ?> e : st.prefs.getAll().entrySet()) {
            String k = e.getKey();
            if (SKIP_PREFS.contains(k) || k.startsWith("folds_") || k.startsWith("pace_") || k.startsWith("pview_") || k.startsWith("flow_") || k.startsWith("pass_")) continue;
            Object v = e.getValue();
            JSONObject t = new JSONObject();
            if (v instanceof Boolean) t.put("t", "b");
            else if (v instanceof Integer) t.put("t", "i");
            else if (v instanceof Long) t.put("t", "l");
            else if (v instanceof Float) t.put("t", "f");
            else if (v instanceof String) t.put("t", "s");
            else continue;
            t.put("v", v instanceof Float ? (double) (Float) v : v);
            prefs.put(k, t);
        }
        o.put("prefs", prefs);
        JSONArray books = new JSONArray();
        for (Store.Book b : st.snapshot()) books.put(steady(st, b));
        // what is waiting for its files (an unlinked folder, books not back yet after a restore) belongs in the backup too
        JSONArray waiting = waiting(st);
        for (int i = 0; i < waiting.length(); i++) books.put(waiting.getJSONObject(i));
        o.put("books", books);
        return o;
    }

    /** Reading state kept for books that aren't in the library now. */
    static JSONArray waiting(Store st) {
        try { return new JSONArray(st.prefs.getString("pending_restore", "[]")); } catch (JSONException e) { return new JSONArray(); }
    }

    /** Applies a backup. Returns how many books were matched now (the rest wait for their files). */
    public static int restore(Context c, JSONObject o) throws JSONException {
        if (!"folio".equals(o.optString("app"))) throw new JSONException("Not a Folio backup");
        Store st = Store.get(c);
        JSONObject prefs = o.optJSONObject("prefs");
        if (prefs != null) {
            List<Store.Collection> mine = st.collections();
            SharedPreferences.Editor ed = st.prefs.edit();
            Iterator<String> it = prefs.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (SKIP_PREFS.contains(k)) continue;
                JSONObject t = prefs.getJSONObject(k);
                switch (t.optString("t")) {
                    case "b": ed.putBoolean(k, t.getBoolean("v")); break;
                    case "i": ed.putInt(k, t.getInt("v")); break;
                    case "l": ed.putLong(k, t.getLong("v")); break;
                    case "f": ed.putFloat(k, (float) t.getDouble("v")); break;
                    case "s": ed.putString(k, t.getString("v")); break;
                }
            }
            ed.apply();
            // collections made since the backup stay: books that aren't in it are still in them
            List<Store.Collection> all = st.collections();
            Set<String> ids = new HashSet<>();
            for (Store.Collection k : all) ids.add(k.id);
            boolean more = false;
            for (Store.Collection k : mine) if (ids.add(k.id)) { all.add(k); more = true; }
            if (more) st.saveCollections(all);
        }
        JSONArray books = o.optJSONArray("books");
        JSONArray pending = new JSONArray();
        int matched = 0;
        if (books != null) {
            // by file name and size, where the size may be from before or after Folio changed the file (2.5.1)
            List<Store.Book> lib = st.snapshot();
            List<BookMatch.Cand> have = new ArrayList<>(), want = new ArrayList<>();
            for (Store.Book b : lib) have.add(b.cand());
            for (int i = 0; i < books.length(); i++) want.add(cand(books.getJSONObject(i)));
            int[] to = BookMatch.assign(have, want);
            for (int i = 0; i < books.length(); i++) {
                JSONObject j = books.getJSONObject(i);
                if (to[i] >= 0) { apply(st, lib.get(to[i]), j); matched++; }
                else pending.put(j);
            }
            // what was waiting before and isn't in this backup goes on waiting
            JSONArray old = waiting(st);
            List<BookMatch.Cand> had = new ArrayList<>();
            for (int i = 0; i < old.length(); i++) had.add(cand(old.getJSONObject(i)));
            for (int i : BookMatch.unmatched(had, want)) pending.put(old.getJSONObject(i));
        } else pending = waiting(st);
        st.prefs.edit().putString("pending_restore", pending.toString()).apply();
        st.save();
        return matched;
    }

    /** A backup entry as a match candidate (entries from before 2.5.1 have no srcSize). */
    static BookMatch.Cand cand(JSONObject j) {
        String name = j.optString("src");
        if (name.isEmpty()) name = j.optString("title");
        return new BookMatch.Cand(name, j.optString("fmt"), j.optLong("size"), j.optLong("srcSize"));
    }

    static void apply(Store st, Store.Book b, JSONObject j) {
        Store.Book s = Store.Book.fromJson(j);
        b.progress = s.progress; b.pos = s.pos; b.where = s.where; b.finished = s.finished; b.hidden = s.hidden;
        if (s.opened > 0) b.opened = s.opened;
        b.bookmarks.clear(); b.bookmarks.addAll(s.bookmarks);
        b.highlights.clear(); b.highlights.addAll(s.highlights);
        b.cols.clear(); b.cols.addAll(s.cols);
        if (s.edited) {
            // details changed in Folio only: all of them (backups from before 2.0 hold the first four)
            b.edited = true;
            b.title = s.title; b.author = s.author; b.series = s.series; b.seriesIndex = s.seriesIndex;
            if (j.has("authors")) {
                b.authors.clear(); b.authors.addAll(s.authors); b.authorSort = s.authorSort;
                b.year = s.year; b.isbn = s.isbn; b.publisher = s.publisher; b.language = s.language; b.description = s.description;
                b.subjects.clear(); b.subjects.addAll(s.subjects);
            } else { b.authors.clear(); b.authorSort = null; }      // the editor and the sorting go by the author line
        }
        if (s.genreUser) { b.genreUser = true; b.genre = s.genre; }
        JSONArray folds = j.optJSONArray("folds");
        if (folds != null && folds.length() > 0) st.prefs.edit().putString("folds_" + b.id, folds.toString()).apply();
    }

    /**
     * Keeps the reading state of books that are leaving with an unlinked folder, as entries waiting for their files:
     * linking the folder again brings back places, bookmarks, highlights and collections.
     */
    static void hold(Context c, List<Store.Book> leaving) {
        Store st = Store.get(c);
        try {
            JSONArray all = new JSONArray(st.prefs.getString("pending_restore", "[]"));
            for (Store.Book b : leaving) {
                if (b.opened == 0 && !b.finished && !b.hidden && !b.edited && !b.genreUser && b.bookmarks.isEmpty() && b.highlights.isEmpty() && b.cols.isEmpty()) continue;
                all.put(entry(st, b));
            }
            st.prefs.edit().putString("pending_restore", all.toString()).apply();
        } catch (JSONException ignored) {}
    }

    /** The same, tried again when a bookmark or highlight is added at this very moment. */
    private static JSONObject steady(Store st, Store.Book b) throws JSONException {
        for (int attempt = 0; ; attempt++) {
            try { return entry(st, b); }
            catch (ConcurrentModificationException e) { if (attempt == 23) throw e; android.os.SystemClock.sleep(2); }
        }
    }

    /** One book's reading state and details, without what only means something on this phone. */
    static JSONObject entry(Store st, Store.Book b) throws JSONException {
        JSONObject j = b.toJson();
        for (String drop : new String[]{"id", "file", "uri", "folder", "cover", "mtime", "missing", "sub", "meta"}) j.remove(drop);
        j.put("key", key(b));
        j.put("folds", new JSONArray(st.prefs.getString("folds_" + b.id, "[]")));
        return j;
    }

    /** Called when a book enters the library: applies any waiting restore entry for it. */
    public static void applyPending(Context c, Store.Book b) {
        Store st = Store.get(c);
        String raw = st.prefs.getString("pending_restore", null);
        if (raw == null || raw.length() < 3) return;
        try {
            JSONArray a = new JSONArray(raw), rest = new JSONArray();
            List<BookMatch.Cand> want = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) want.add(cand(a.getJSONObject(i)));
            int[] to = BookMatch.assign(Collections.singletonList(b.cand()), want);
            boolean hit = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject j = a.getJSONObject(i);
                if (!hit && to[i] == 0) { apply(st, b, j); hit = true; }
                else rest.put(j);
            }
            if (hit) st.prefs.edit().putString("pending_restore", rest.toString()).apply();
        } catch (JSONException ignored) {}
    }

    public static void write(Context c, OutputStream out) throws IOException, JSONException {
        out.write(export(c).toString(1).getBytes(StandardCharsets.UTF_8));
    }

    public static String fileName() {
        return "folio-backup-" + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ".json";
    }

    /** Writes today's backup into the auto-backup folder and keeps the newest 14. */
    public static void writeToFolder(Context c, Uri tree) throws Exception {
        ContentResolver cr = c.getContentResolver();
        Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        String name = fileName();
        List<String[]> existing = new ArrayList<>();
        try (Cursor cur = cr.query(kids, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            while (cur != null && cur.moveToNext()) {
                String n = cur.getString(1);
                if (n != null && n.startsWith("folio-backup-") && n.endsWith(".json")) existing.add(new String[]{cur.getString(0), n});
            }
        }
        // made in full first, and today's file is written over: a failure on the way never leaves the day without its backup
        ByteArrayOutputStream made = new ByteArrayOutputStream();
        write(c, made);
        Uri file = null;
        for (String[] e : existing) if (e[1].equals(name)) file = DocumentsContract.buildDocumentUriUsingTree(tree, e[0]);
        if (file == null) file = DocumentsContract.createDocument(cr, dir, "application/json", name);
        if (file == null) throw new IOException("Couldn't create backup file");
        try (OutputStream out = cr.openOutputStream(file, "wt")) {
            if (out == null) throw new IOException("Couldn't write backup");
            made.writeTo(out);
        }
        Collections.sort(existing, new Comparator<String[]>() { public int compare(String[] a, String[] b) { return b[1].compareTo(a[1]); } });
        int keep = 13;   // plus today's
        for (String[] e : existing) {
            if (e[1].equals(name)) continue;
            if (keep-- > 0) continue;
            try { DocumentsContract.deleteDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, e[0])); } catch (Exception ignored) {}
        }
        Store.get(c).prefs.edit().putLong("last_backup", System.currentTimeMillis()).apply();
    }

    /** Daily auto-backup, run when the library opens. */
    public static void maybeAuto(final Context ctx) {
        final Context c = ctx.getApplicationContext();
        final Store st = Store.get(c);
        final String dir = st.prefs.getString("backup_dir", null);
        if (dir == null) return;
        if (System.currentTimeMillis() - st.prefs.getLong("last_backup", 0) < 20L * 3600 * 1000) return;
        Steady.run(c, "Backing up", new Runnable() { public void run() {
            try { writeToFolder(c, Uri.parse(dir)); }
            catch (Exception e) {
                e.printStackTrace();
                // it is tried again whenever the library opens, and said once a day
                long now = System.currentTimeMillis();
                if (now - st.prefs.getLong("backup_told", 0) < 20L * 3600 * 1000) return;
                st.prefs.edit().putLong("backup_told", now).apply();
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() { public void run() {
                    Ui.toast(c, "Couldn't save the daily backup. Check its folder in Settings.");
                } });
            }
        } });
    }
}
