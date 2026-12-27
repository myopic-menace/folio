package com.ev.folio;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowLooper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Folio's real screens on a pretend phone, with a made-up library. What the tests here share. */
final class Rig {
    static final File REPO = new File(System.getProperty("repo", "."));
    static final String OUT = System.getProperty("shots", "");

    /** The reader with its page files read from the repo (the pretend phone has no assets). */
    public static class Reader extends ReaderActivity {
        @Override String asset(String n) throws IOException { return new String(Files.readAllBytes(new File(REPO, "assets/" + n).toPath()), StandardCharsets.UTF_8); }
    }

    static void fonts() {
        String f = REPO + "/assets/fonts/Jost-";
        Ui.LIGHT = Typeface.createFromFile(f + "Light.ttf"); Ui.REG = Typeface.createFromFile(f + "Regular.ttf");
        Ui.MED = Typeface.createFromFile(f + "Medium.ttf"); Ui.SEMI = Typeface.createFromFile(f + "SemiBold.ttf");
        Ui.DISPLAY = Ui.REG; Ui.MONO = Ui.SEMI; Ui.WIDE = Ui.REG;
        Ui.fontsLoaded = true;
    }

    // ---- time and the edges of the screen ----
    static void idle(long ms) { ShadowLooper.idleMainLooper(ms, java.util.concurrent.TimeUnit.MILLISECONDS); for (View v : new ArrayList<>(EDGES.keySet())) root(v); }
    /** Lets work on other threads finish as well. */
    static void settle() throws Exception { for (int i = 0; i < 12; i++) { Thread.sleep(25); idle(150); } }

    static final int TOP = 44, NAV = 24;
    static final Map<View, WindowInsets> EDGES = new WeakHashMap<>();
    static void edges(Activity a, int keyboard, int left) {
        WindowInsets in = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, Ui.dp(TOP), 0, 0)).setInsetsIgnoringVisibility(WindowInsets.Type.statusBars(), Insets.of(0, Ui.dp(TOP), 0, 0))
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, Ui.dp(NAV))).setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, Ui.dp(NAV)))
                .setInsets(WindowInsets.Type.displayCutout(), Insets.of(Ui.dp(left), 0, 0, 0)).setInsetsIgnoringVisibility(WindowInsets.Type.displayCutout(), Insets.of(Ui.dp(left), 0, 0, 0))
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, Ui.dp(keyboard))).setVisible(WindowInsets.Type.ime(), keyboard > 0).build();
        View decor = a.getWindow().getDecorView();
        EDGES.put(decor, in);
        decor.setOnApplyWindowInsetsListener((v, ignored) -> EDGES.get(decor));       // the pretend phone keeps sending empty ones of its own
        root(decor); decor.dispatchApplyWindowInsets(in); idle(50); root(decor);
    }
    private static void root(View decor) {
        try {
            Object r = View.class.getMethod("getViewRootImpl").invoke(decor);
            if (r == null) return;
            java.lang.reflect.Field f = r.getClass().getDeclaredField("mLastWindowInsets"); f.setAccessible(true); f.set(r, EDGES.get(decor));
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    // ---- a library ----
    static void fresh() throws Exception {
        java.lang.reflect.Field f = Store.class.getDeclaredField("inst"); f.setAccessible(true); f.set(null, null);
        if (Sheet.current != null) { f = Sheet.class.getDeclaredField("current"); f.setAccessible(true); f.set(null, null); }
    }
    static Store.Book book(String id, String title, String author, float progress, boolean finished, String where) {
        Store.Book b = new Store.Book();
        b.id = id; b.title = title; b.author = author; b.fmt = "epub"; b.uri = "content://x/" + id; b.folder = FOLDER;
        b.progress = progress; b.finished = finished; b.where = where == null ? "" : where;
        b.added = System.currentTimeMillis() - 86400000L * 30; b.opened = progress > 0 ? System.currentTimeMillis() - 3600000L * (id.hashCode() & 7) : 0;
        b.srcName = id + ".epub"; b.size = 300000; b.meta = 99; b.opt = 99; b.genre = "fiction"; b.sub = "Classics";
        return b;
    }
    static final String FOLDER = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FBooks%20and%20papers";
    static final String LONG = "Moby-Dick; or, The Whale: With the Original Illustrations";

    static Store library(Context c) throws Exception {
        fresh();
        Store st = Store.get(c);
        st.books.clear();
        long now = System.currentTimeMillis();
        Store.Book b;
        st.books.add(b = book("whale", LONG, "Herman Melville", .371f, false, "Chapter 42. The Whiteness of the Whale")); b.opened = now;
        st.books.add(b = book("drac", "Dracula", "Bram Stoker", 1f, true, null)); b.opened = now - 3600000L;
        st.books.add(b = book("sq", "Square Cover Book", "Various Artists and Very Many Contributors", .02f, false, null)); b.opened = now - 7200000L;
        st.books.add(b = book("tall", "Tall", "", 0, false, null)); b.fresh = true; b.added = now;
        st.books.add(book("white", "White Cover", "Jane Roe", .998f, false, null));
        String[] disc = {"The Colour of Magic", "The Light Fantastic", "Equal Rites", "Mort"};
        for (int i = 1; i <= 4; i++) { st.books.add(b = book("disc" + i, disc[i - 1], "Terry Pratchett", i == 1 ? 1f : i == 2 ? .4f : 0, i == 1, null)); b.series = "Discworld"; b.seriesIndex = i; b.year = 1982 + i; b.sub = "Fantasy"; }
        st.books.add(b = book("note", "Weekly meeting notes and long follow-up list", "", .3f, false, null)); b.fmt = "md"; b.srcName = "note.md"; b.genre = null;
        st.books.add(b = book("pdf", "Annual Report 2025", "", .12f, false, "Page 4 of 33")); b.fmt = "pdf"; b.srcName = "report.pdf"; b.genre = null;
        st.books.add(b = book("gone", "A Moved Book", "Somebody", 0, false, null)); b.missing = true;
        st.books.add(b = book("drm", "Locked Book", "Big Publisher", 0, false, null)); b.attention = "This book has DRM (copy protection)."; b.opt = EpubOptimizer.VERSION;
        st.saveCollections(new ArrayList<Store.Collection>());
        st.books.get(3).cols.add(st.addCollection("To Read This Winter").id);
        List<Store.Folder> fs = new ArrayList<>();
        Store.Folder f = new Store.Folder(); f.uri = FOLDER; f.name = "Books and papers"; f.scanned = true; fs.add(f);
        st.saveFolders(fs);
        st.save();
        return st;
    }

    static <A extends Activity> ActivityController<A> start(Class<A> k, Intent i) {
        try {       // the pretend phone doesn't read the manifest, which asks for Back to come to Folio this way
            android.content.pm.ApplicationInfo.class.getMethod("setEnableOnBackInvokedCallback", boolean.class).invoke(RuntimeEnvironment.getApplication().getApplicationInfo(), true);
        } catch (Exception e) { throw new RuntimeException(e); }
        ActivityController<A> c = i == null ? Robolectric.buildActivity(k) : Robolectric.buildActivity(k, i);
        c.get().setTheme(android.R.style.Theme_DeviceDefault_NoActionBar);
        return c;
    }
    static ActivityController<LibraryActivity> lib() throws Exception {
        fonts();
        ActivityController<LibraryActivity> c = start(LibraryActivity.class, null);
        library(c.get());
        c.setup();
        edges(c.get(), 0, 0);
        settle();
        return c;
    }

    static final String LINE = "It was a plain sort of day, and nobody in the house expected anything of it at all.";
    /** An EPUB with two chapters in each of three files. */
    static void epub(File f) throws IOException {
        StringBuilder man = new StringBuilder(), spine = new StringBuilder(), nav = new StringBuilder();
        Map<String, String> files = new LinkedHashMap<>();
        for (int i = 0; i < 3; i++) {
            StringBuilder s = new StringBuilder("<html xmlns='http://www.w3.org/1999/xhtml'><head><title>x</title></head><body>");
            for (int k = 1; k <= 2; k++) {
                int n = i * 2 + k;
                s.append("<h2 id='c").append(n).append("'>Chapter ").append(n).append("</h2>");
                for (int p = 0; p < 30; p++) s.append("<p>").append(LINE).append("</p>");
                nav.append("<li><a href='f").append(i).append(".xhtml#c").append(n).append("'>Chapter ").append(n).append(n == 3 ? ". A long heading that needs more than one line of the contents" : "").append("</a></li>");
            }
            files.put("f" + i + ".xhtml", s + "</body></html>");
            man.append("<item id='f").append(i).append("' href='f").append(i).append(".xhtml' media-type='application/xhtml+xml'/>");
            spine.append("<itemref idref='f").append(i).append("'/>");
        }
        files.put("META-INF/container.xml", "<container xmlns='urn:oasis:names:tc:opendocument:xmlns:container'><rootfiles><rootfile full-path='c.opf'/></rootfiles></container>");
        files.put("c.opf", "<package xmlns='http://www.idpf.org/2007/opf' version='3.0' xmlns:dc='http://purl.org/dc/elements/1.1/'><metadata><dc:title>Plain Days</dc:title><dc:creator>A Writer</dc:creator></metadata><manifest>"
                + man + "<item id='n' href='nav.xhtml' properties='nav' media-type='application/xhtml+xml'/></manifest><spine>" + spine + "</spine></package>");
        files.put("nav.xhtml", "<html xmlns='http://www.w3.org/1999/xhtml' xmlns:epub='http://www.idpf.org/2007/ops'><body><nav epub:type='toc'><ol>" + nav + "</ol></nav></body></html>");
        try (ZipOutputStream o = new ZipOutputStream(new FileOutputStream(f))) {
            for (Map.Entry<String, String> e : files.entrySet()) { o.putNextEntry(new ZipEntry(e.getKey())); o.write(e.getValue().getBytes(StandardCharsets.UTF_8)); o.closeEntry(); }
        }
    }

    /** Opens a book in the reader: fmt "epub" makes one, anything else is opened with this text in it. */
    static ReaderActivity reader(String fmt, String text, String pos) throws Exception {
        fonts();
        LibraryActivity l = Robolectric.buildActivity(LibraryActivity.class).get();
        Store st = library(l);
        Store.Book b = st.byId("whale");
        File f = new File(st.booksDir(), "whale." + fmt);
        if (fmt.equals("epub")) epub(f); else Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
        b.fmt = fmt; b.uri = null; b.folder = null; b.file = f.getPath(); b.pos = pos; b.where = "";
        ActivityController<Reader> c = start(Reader.class, new Intent(l, Reader.class).putExtra("id", "whale"));
        c.setup();
        ReaderActivity r = c.get();
        edges(r, 0, 0);
        for (int i = 0; i < 200 && r.sections.isEmpty(); i++) { Thread.sleep(20); idle(20); }
        settle();
        return r;
    }
    static final String[] WHO = {"Sam", "The baker", "Aunt Rose", "A lodger", "Our teacher", "The sisters", "He"}, WHAT = {"sort of day", "way of talking", "coat", "wish", "supper", "old car", "answer", "face", "little shop", "letter", "Monday"}, WHERE = {"house", "street", "village", "kitchen", "harbour"};
    /** A PDF of 24 pages in six chapters; the first three pages have Roman numbers, the fourth is page 130. */
    static void pdf(File f) throws IOException {
        List<String> o = new ArrayList<>();
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < 24; i++) kids.append(4 + i * 2).append(" 0 R ");
        o.add("<< /Type /Catalog /Pages 2 0 R /PageLabels << /Nums [0 << /S /r >> 3 << /S /D /St 130 >>] >> >>");
        o.add("<< /Type /Pages /Count 24 /Kids [" + kids + "] >>");
        o.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>");
        for (int i = 0; i < 24; i++) {
            StringBuilder s = new StringBuilder();
            float y = 540;
            if (i % 4 == 0) { s.append("BT /F1 18 Tf 40 540 Td (Chapter ").append(i / 4 + 1).append(") Tj ET\n"); y = 500; }
            for (int n = 0; n < 10; n++) {
                s.append("BT /F1 11 Tf 54 ").append(y).append(" Td (Paragraph ").append(i * 10 + n).append(". ").append(WHO[(i * 10 + n) % 7]).append(" had a plain ").append(WHAT[(i * 10 + n) % 11]).append(", and nobody in) Tj ET\n");
                s.append("BT /F1 11 Tf 40 ").append(y - 14).append(" Td (the ").append(WHERE[(i + n) % 5]).append(" expected anything of it at all.) Tj ET\n");
                y -= 28;
            }
            o.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 600] /Resources << /Font << /F1 3 0 R >> >> /Contents " + (5 + i * 2) + " 0 R >>");
            o.add("<< /Length " + s.length() + " >>\nstream\n" + s + "\nendstream");
        }
        StringBuilder all = new StringBuilder("%PDF-1.4\n"), table = new StringBuilder();
        for (int i = 0; i < o.size(); i++) { table.append(String.format("%010d 00000 n \n", all.length())); all.append(i + 1).append(" 0 obj\n").append(o.get(i)).append("\nendobj\n"); }
        int at = all.length();
        all.append("xref\n0 ").append(o.size() + 1).append("\n0000000000 65535 f \n").append(table).append("trailer\n<< /Size ").append(o.size() + 1).append(" /Root 1 0 R >>\nstartxref\n").append(at).append("\n%%EOF");
        Files.write(f.toPath(), all.toString().getBytes(StandardCharsets.ISO_8859_1));
    }
    /** That PDF, opened as text; before may change the book first. */
    static ActivityController<Reader> text(java.util.function.Consumer<Store.Book> before) throws Exception {
        fonts();
        LibraryActivity l = Robolectric.buildActivity(LibraryActivity.class).get();
        Store st = library(l);
        Store.Book b = st.byId("pdf");
        File f = new File(st.booksDir(), "report.pdf"); pdf(f);
        b.uri = null; b.folder = null; b.file = f.getPath(); b.pos = "0:0"; b.where = "";
        if (before != null) before.accept(b);
        FlowBook.set(st, b, true);
        return textAgain(l);
    }
    static ActivityController<Reader> textAgain(Context c) throws Exception {
        ActivityController<Reader> k = start(Reader.class, new Intent(c, Reader.class).putExtra("id", "pdf"));
        k.setup();
        ReaderActivity r = k.get();
        edges(r, 0, 0);
        for (int i = 0; i < 400 && r.sections.isEmpty() && !r.isFinishing(); i++) { Thread.sleep(20); idle(20); }
        settle();
        if (!r.sections.isEmpty()) seen(r, Math.max(0, r.flow.seenAt));
        return k;
    }
    /** The page says which letter is its first, as folio.js does. */
    static void seen(ReaderActivity r, int letter) {
        float f = letter / (float) r.flow.flow.sections.get(r.section).length;
        ReaderActivity.Bridge b = r.new Bridge();
        b.ready(); b.onHead(0, 1); b.onPos(f, f, Math.round(f * 99), 100); idle(20); b.onSeen(letter, letter + 400, f, false, null); idle(50);
    }

    /** The page says where it is, as folio.js does. */
    static void at(ReaderActivity r, int head, int headEnd, float frac, int page, int pages) {
        ReaderActivity.Bridge b = r.new Bridge();
        b.ready(); b.onHead(head, headEnd); b.onPos(frac, pages > 0 ? (page + 1f) / pages : frac, page, pages); idle(50);
    }
    static Store.Highlight hl(String t, String note, String color, int sec, int at) {
        Store.Highlight h = new Store.Highlight();
        h.id = "h" + at; h.text = t; h.note = note; h.color = color; h.sec = sec; h.start = at; h.end = at + t.length(); h.time = System.currentTimeMillis();
        return h;
    }

    // ---- looking around ----
    interface Test { boolean ok(View v); }
    static View find(View v, Test t) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (t.ok(v)) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) { View r = find(((ViewGroup) v).getChildAt(i), t); if (r != null) return r; }
        return null;
    }
    static View words(Activity a, String s) { return find(a.getWindow().getDecorView(), v -> v instanceof TextView && s.contentEquals(((TextView) v).getText())); }
    static View named(Activity a, String s) { return find(a.getWindow().getDecorView(), v -> v.getContentDescription() != null && s.contentEquals(v.getContentDescription())); }
    static void click(View v) { for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (((View) p).performClick()) return; throw new AssertionError("nothing to press"); }

    static Bitmap picture(Activity a) {
        View d = a.getWindow().getDecorView();
        still(d);
        Bitmap b = Bitmap.createBitmap(d.getWidth(), d.getHeight(), Bitmap.Config.ARGB_8888);
        d.draw(new Canvas(b));
        return b;
    }
    private static void still(View v) {
        if (v.getAnimation() != null) v.clearAnimation();
        if (v instanceof ViewGroup) { ((ViewGroup) v).setLayoutAnimation(null); for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) still(((ViewGroup) v).getChildAt(i)); }
    }
}
