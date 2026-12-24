package com.ev.folio;

import android.app.Application;
import android.content.*;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowToast;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import static org.junit.Assert.*;

/** What happens outside Folio: files from other apps, a full phone, a damaged file, a folder that is gone, being closed by Android, and a library from an older version. Nothing fails without saying so. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class OutsideTest {
    /** Another app's files, by name. "locked" ones are refused. */
    static final Map<String, byte[]> FILES = new HashMap<>();
    public static class Other extends ContentProvider {
        public boolean onCreate() { return true; }
        public Cursor query(Uri u, String[] p, String s, String[] a, String o) {
            String n = u.getLastPathSegment();
            if (n.startsWith("locked")) throw new SecurityException("not yours");
            MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            if (FILES.containsKey(n)) c.addRow(new Object[]{n, (long) FILES.get(n).length});
            return c;
        }
        public String getType(Uri u) { return "application/octet-stream"; }
        public ParcelFileDescriptor openFile(Uri u, String m) throws FileNotFoundException {
            String n = u.getLastPathSegment();
            if (n.startsWith("locked")) throw new SecurityException("not yours");
            if (!FILES.containsKey(n)) throw new FileNotFoundException(n);
            try { File f = File.createTempFile("other", "x"); Files.write(f.toPath(), FILES.get(n)); return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY); } catch (IOException e) { throw new FileNotFoundException(); }
        }
        public Uri insert(Uri u, ContentValues v) { return null; }
        public int delete(Uri u, String s, String[] a) { return 0; }
        public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
    }

    Application app;
    LibraryActivity a;
    @Before public void up() throws Exception {
        app = RuntimeEnvironment.getApplication();
        ProviderInfo i = new ProviderInfo(); i.authority = "other"; i.exported = true; i.grantUriPermissions = true;
        Robolectric.buildContentProvider(Other.class).create(i);
        FILES.clear();
        File f = File.createTempFile("plain", ".epub"); Rig.epub(f);
        FILES.put("plain.epub", Files.readAllBytes(f.toPath()));
        FILES.put("note.md", "# A note\n\nHello".getBytes()); FILES.put("list.txt", "one\n\ntwo".getBytes());
        FILES.put("broken.epub", "not a book".getBytes()); FILES.put("empty.epub", new byte[0]); FILES.put("song.mp3", new byte[4000]);
        ShadowToast.reset();
    }
    static Uri uri(String n) { return Uri.parse("content://other/" + n); }
    /** Sends files to Folio and gives back what it says about them. */
    String send(String... names) throws Exception {
        if (a == null) a = Rig.lib().get();
        quiet();
        Intent i = new Intent(names.length > 1 ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND);
        if (names.length > 1) { ArrayList<Uri> l = new ArrayList<>(); for (String n : names) l.add(uri(n)); i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, l); }
        else if (names.length == 1) i.putExtra(Intent.EXTRA_STREAM, uri(names[0]));
        a.onNewIntent(i);
        for (int k = 0; k < 200 && (a.busy != null || k < 3); k++) { Thread.sleep(20); Rig.idle(30); }
        return says(a);
    }
    void quiet() { FrameLayout c = a.findViewById(android.R.id.content); View t = c.findViewWithTag("sk-toast"); if (t != null) c.removeView(t); }
    static String says(android.app.Activity a) {
        View t = a.findViewById(android.R.id.content).findViewWithTag("sk-toast");
        return t == null ? "" : String.join(" ", NumbersTest.texts(t, new ArrayList<>()));
    }

    @Test public void filesFromOtherApps() throws Exception {
        a = Rig.lib().get();
        int had = Store.get(a).books.size();
        while (Shadows.shadowOf(a).getNextStartedActivity() != null);
        assertEquals("", send("plain.epub"));
        Intent open = Shadows.shadowOf(a).getNextStartedActivity();
        assertNotNull("one book opens", open);
        assertEquals("Plain Days", Store.get(a).byId(open.getStringExtra("id")).title);
        assertEquals(had + 1, Store.get(a).books.size());
        a.openedAt = 0;
        send("plain.epub");
        assertEquals("the same one again opens too, and isn't added twice", open.getStringExtra("id"), Shadows.shadowOf(a).getNextStartedActivity().getStringExtra("id"));
        assertEquals(had + 1, Store.get(a).books.size());
        for (String bad : new String[]{"song.mp3", "locked.epub", "gone.epub", "empty.epub", "broken.epub"}) {
            String s = send(bad);
            assertTrue(bad + " says: " + s, s.length() > 10 && !s.startsWith("Added"));
            assertNull(bad + " opened", Shadows.shadowOf(a).getNextStartedActivity());
            assertEquals(bad + " was added", had + 1, Store.get(a).books.size());
            assertNull("still says it is busy", a.busy);
        }
        String s = send("note.md", "song.mp3", "list.txt", "locked.epub");
        assertTrue(s, s.startsWith("Added 2 books. 2 files couldn't be added: “song.mp3”, “locked.epub”"));
        assertEquals(had + 3, Store.get(a).books.size());
        assertTrue(send().startsWith("Share a file"));
    }

    /** The phone is full: Folio says that it can't save, once, and saves everything as soon as it can again. */
    @Test public void fullPhone() throws Exception {
        a = Rig.lib().get();
        Store st = Store.get(a);
        wrote();
        File stop = new File(app.getFilesDir(), "library.json.tmp");
        assertTrue(stop.mkdir());
        st.byId("whale").pos = "2:0.5"; st.save(); wrote(); st.save(); wrote();
        assertEquals(1, ShadowToast.shownToastCount());
        assertTrue(ShadowToast.getTextOfLatestToast(), ShadowToast.getTextOfLatestToast().contains("Couldn't save your place"));
        assertTrue(stop.delete());
        st.save(); wrote();
        Rig.fresh();
        assertEquals("2:0.5", Store.get(app).byId("whale").pos);
        assertEquals(1, ShadowToast.shownToastCount());
    }
    static void wrote() throws Exception { Thread.sleep(500); Rig.idle(100); }

    @Test public void damagedLibrary() throws Exception {
        a = Rig.lib().get();
        wrote();
        File f = new File(app.getFilesDir(), "library.json"), bak = new File(app.getFilesDir(), "library.json.bak");
        int n = new JSONArray(Store.readText(f)).length();
        Rig.fresh(); assertEquals(n, Store.get(app).books.size());        // makes the good copy
        assertNull(Store.get(app).trouble);
        Files.write(f.toPath(), "[{\"id\":\"wha".getBytes());
        Rig.fresh();
        LibraryActivity b = Rig.start(LibraryActivity.class, null).setup().get(); Rig.idle(300);
        assertEquals(n, Store.get(app).books.size());
        assertTrue(says(b), says(b).contains("damaged"));
        Files.write(f.toPath(), "x".getBytes()); Files.write(bak.toPath(), "x".getBytes());
        Rig.fresh();
        b = Rig.start(LibraryActivity.class, null).setup().get(); Rig.idle(300);
        assertTrue(says(b), says(b).contains("couldn't read its library"));
        int kept = 0; for (String s : app.getFilesDir().list()) if (s.startsWith("library.json.bad-")) kept++;
        assertTrue("the damaged file is kept", kept > 0);
    }

    @Test public void backupFolderGone() throws Exception {
        a = Rig.lib().get();
        Store st = Store.get(a);
        st.prefs.edit().putString("backup_dir", "content://gone/tree/x").putString("backup_dir_name", "Backups").commit();
        Backup.maybeAuto(a); wrote(); Backup.maybeAuto(a); wrote();
        assertEquals(1, ShadowToast.shownToastCount());
        assertTrue(ShadowToast.getTextOfLatestToast().contains("daily backup"));
        assertEquals(0, st.prefs.getLong("last_backup", 0));
    }

    /** Another app opens, the screen goes off, or Android closes Folio: the page read last is the one it opens on. */
    @Test public void closedByAndroid() throws Exception {
        ReaderActivity r = Rig.reader("epub", null, "");
        r.openSection(1, 0, null); Rig.idle(200);
        Rig.at(r, 1, 11, .75f, 9, 12);
        Rig.idle(5000); wrote();                       // a few seconds on the page, and no goodbye
        Rig.fresh();
        Store.Book b = Store.get(app).byId("whale");
        assertEquals("1:0.75", b.pos); assertEquals("Chapter 4", b.where); assertTrue(b.progress > .5f);
    }
    @Test public void screenOff() throws Exception {
        ReaderActivity r = Rig.reader("epub", null, "");
        Rig.at(r, 1, 11, .75f, 9, 12);
        r.onPause(); wrote();
        Rig.fresh();
        assertEquals("0:0.75", Store.get(app).byId("whale").pos);
        assertEquals("nothing is said about it", 0, ShadowToast.shownToastCount());
    }

    /** A book whose file went away says so instead of closing or showing an empty page. */
    @Test public void bookGone() throws Exception {
        LibraryActivity l = Robolectric.buildActivity(LibraryActivity.class).get();
        Rig.fonts(); Store st = Rig.library(l);
        for (String fmt : new String[]{"epub", "md", "txt", "docx", "xlsx", "pptx"}) {
            Store.Book b = st.byId("whale");
            b.fmt = fmt; b.folder = null; b.uri = null; b.file = app.getFilesDir() + "/books/none." + fmt;
            ShadowToast.reset();
            ActivityController<Rig.Reader> c = Rig.start(Rig.Reader.class, new Intent(l, Rig.Reader.class).putExtra("id", "whale")); c.setup();
            for (int i = 0; i < 100 && !c.get().isFinishing(); i++) { Thread.sleep(20); Rig.idle(20); }
            assertTrue(fmt, c.get().isFinishing());
            assertTrue(fmt + ": " + ShadowToast.getTextOfLatestToast(), String.valueOf(ShadowToast.getTextOfLatestToast()).startsWith("Couldn't open this file"));
        }
    }

    /** Libraries written by older versions open with every place, bookmark and highlight, and are written back whole. */
    @Test public void olderVersions() throws Exception {
        File[] old = new File(Rig.REPO, "test/phone/old").listFiles();
        assertTrue(old != null && old.length > 0);
        for (File o : old) {
            File f = new File(app.getFilesDir(), "library.json");
            Files.copy(o.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Rig.fresh();
            Store st = Store.get(app);
            JSONArray was = new JSONArray(Store.readText(o));
            assertNull(st.trouble);
            assertEquals(o.getName(), was.length(), st.books.size());
            st.save(); wrote();
            JSONArray now = new JSONArray(Store.readText(f));
            for (int i = 0; i < was.length(); i++) for (Iterator<String> k = was.getJSONObject(i).keys(); k.hasNext(); ) {
                String key = k.next();
                if (key.equals("srcSize")) continue;        // filled in on loading
                assertEquals(o.getName() + " book " + i + " " + key, String.valueOf(was.getJSONObject(i).get(key)), String.valueOf(now.getJSONObject(i).opt(key)));
            }
            Rig.fonts();
            LibraryActivity b = Rig.start(LibraryActivity.class, null).setup().get(); Rig.settle();
            assertTrue(b.adapter.items.size() > 0);
        }
    }
}
