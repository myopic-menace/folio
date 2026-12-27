package com.ev.folio;

import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import java.util.*;
import static org.junit.Assert.*;

/** A PDF read as text is the same book: its place, highlights, notes and bookmarks are the ones its pages have, both ways. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class TextTest {
    static final String THREE = "Paragraph 43.";       // the fourth paragraph on the fifth page, which says 131

    static String words(ReaderActivity r) { return TextIndex.ofHtml(r.sections.get(r.section).html); }

    @Test public void marksGoBothWays() throws Exception {
        ActivityController<Rig.Reader> c = Rig.text(null);
        ReaderActivity r = c.get();
        Store st = Store.get(r);
        Store.Book b = st.byId("pdf");
        assertNotNull("the text opened", r.flow);
        assertNull("the stand-in is not in the library", st.byId("pdf_t"));
        String t = words(r);
        int at = t.indexOf(THREE);
        assertTrue(at > 0);
        Rig.seen(r, at);

        // a highlight made in the text is on its page, in the colour used last, and in the kept library
        st.put("hlcolor", "b");
        Store.Highlight h = Rig.hl(THREE, "Ask Sam", Marks.color(st), r.section, at);
        r.book.highlights.add(h); st.save();
        assertEquals(1, b.highlights.size());
        Store.Highlight on = b.highlights.get(0);
        assertEquals(4, on.sec); assertEquals(THREE, on.text); assertEquals("Ask Sam", on.note); assertEquals("b", on.color);
        assertEquals("one line", 4, on.rects.length);
        assertTrue("where that line is on the page", on.rects[1] > 170 && on.rects[3] < 205 && on.rects[0] > 50 && on.rects[2] < 140);
        // one over two pages is two there, and one here
        int foot = t.indexOf("Paragraph 49.");
        Store.Highlight two = Rig.hl(t.substring(foot, t.indexOf("Paragraph 51.")), null, "g", r.section, foot);
        r.book.highlights.add(two); st.save();
        assertEquals(3, b.highlights.size()); assertEquals(4, b.highlights.get(1).sec); assertEquals(5, b.highlights.get(2).sec);
        // a changed note and colour, and one taken away
        h.note = "Asked"; h.color = "p"; st.save();
        assertEquals("Asked", b.highlights.get(0).note); assertEquals("p", b.highlights.get(0).color);
        r.book.highlights.remove(two); st.save();
        assertEquals("taken away here, gone from both pages", 1, b.highlights.size());
        r.toggleBookmark(); Rig.idle(500);
        assertEquals(1, b.bookmarks.size()); assertEquals(4, (int) FlowBook.read(b.bookmarks.get(0).pos)[0]);
        // closed for good and opened again
        c.pause(); c.stop(); c.destroy(); Rig.idle(1500);
        String kept = new String(java.nio.file.Files.readAllBytes(new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "library.json").toPath()), "UTF-8");
        assertTrue("written down", kept.contains("Asked")); assertFalse("the stand-in never is", kept.contains("pdf_t"));
        // marked on the pages meanwhile
        Store.Highlight p = new Store.Highlight(); p.id = "p1"; p.sec = 4; p.rects = on.rects.clone(); p.rects[1] += 28; p.rects[3] += 28; p.text = "Paragraph 44."; p.color = "y"; p.raw = p.text; b.highlights.add(p); st.save();
        r = Rig.textAgain(r).get();
        assertEquals("opens at the letter it was closed at", at, r.flow.seenAt);
        assertEquals(2, r.book.highlights.size());
        assertEquals(at, r.book.highlights.get(0).start); assertEquals(at + THREE.length(), r.book.highlights.get(0).end);
        assertEquals("Paragraph 44.", t.substring(r.book.highlights.get(1).start, r.book.highlights.get(1).end));
        assertNotNull("the bookmark is on this screen", r.currentBookmark());
        // a bookmark knows its letter, not only the line on the page, also after it was written down and read again
        Store.Bookmark m = Store.Book.fromJson(b.toJson()).bookmarks.get(0);
        assertArrayEquals(new int[]{r.section, at}, r.flow.letter(m.at, m.pos));
        assertNull("not when the text is made in another way", r.flow.letter("0" + m.at, m.pos));
        assertNull("nor when that letter is on another page now", r.flow.letter(m.at, "9:0.1"));
        assertNull("nor when there is no such letter", r.flow.letter(PdfFlow.VERSION + "|0:99999999", m.pos));
    }

    /** What stands on no page, here the space between two words, is still kept when it is marked. */
    @Test public void markedNothing() throws Exception {
        ActivityController<Rig.Reader> c = Rig.text(null);
        ReaderActivity r = c.get();
        Store st = Store.get(r);
        int at = words(r).indexOf(THREE) + 9;
        assertTrue(r.flow.flow.marks(r.section, at, at + 1, words(r)).isEmpty());
        r.book.highlights.add(Rig.hl(" ", "My note", "y", r.section, at)); st.save();
        assertEquals(1, st.byId("pdf").highlights.size());
        assertEquals("My note", st.byId("pdf").highlights.get(0).note); assertEquals(4, st.byId("pdf").highlights.get(0).sec);
        c.pause(); c.stop(); c.destroy(); Rig.idle(1500);
        r = Rig.textAgain(r).get();
        assertEquals("My note", r.book.highlights.get(0).note);
        assertTrue("beside where it was", Math.abs(r.book.highlights.get(0).start - at) < 12);
    }

    /** A PDF's password is nowhere that a backup looks, and goes with the book. */
    @Test public void passwordStaysHere() throws Exception {
        LibraryActivity a = Rig.lib().get();
        Store st = Store.get(a);
        Store.Book b = st.byId("pdf");
        PdfPass.keep(a, b, "caf\u00e9 secret");
        assertEquals("caf\u00e9 secret", PdfPass.of(a, b));
        for (Object v : st.prefs.getAll().values()) assertFalse(String.valueOf(v).contains("secret"));
        List<java.io.File> at = new ArrayList<>();
        try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.walk(a.getDataDir().toPath())) {
            for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) all::iterator) if (java.nio.file.Files.isRegularFile(p) && new String(java.nio.file.Files.readAllBytes(p), "UTF-8").contains("secret")) at.add(p.toFile());
        }
        assertEquals("only in the one file", 1, at.size());
        assertTrue(at.get(0).getPath(), at.get(0).getPath().startsWith(a.getNoBackupFilesDir().getPath()));
        st.dropExtras(b);
        assertNull(PdfPass.of(a, b)); assertFalse(at.get(0).exists());
    }

    @Test public void pageNumbers() throws Exception {
        ReaderActivity r = Rig.text(null).get();
        Store.Book b = Store.get(r).byId("pdf");
        String t = words(r);
        int[] page = {0, 2, 3, 9, 23};
        String[] says = {"Page i (1 of 24)", "Page iii (3 of 24)", "Page 130 (4 of 24)", "Page 136 (10 of 24)", "Page 150 (24 of 24)"};
        r.toggleBars(); Rig.idle(1200);
        for (int i = 0; i < page.length; i++) {
            Rig.seen(r, t.indexOf("Paragraph " + page[i] * 10 + ".") + (page[i] == 0 ? 0 : 1)); r.savePos(); Rig.idle(200);
            assertEquals("in the library", says[i], b.where);
            assertEquals("the page the pages open at", page[i], (int) FlowBook.read(b.pos)[0]);
            assertTrue("in the bar: " + r.barPct.getText(), r.barPct.getText().toString().startsWith(says[i]));
        }
        // the number printed on the page is the one to type
        int before = r.section;
        r.barPct.performClick(); Rig.settle(); Rig.idle(900);
        assertNotNull(Sheet.current);
        type("999"); assertNotNull(Rig.words(r, "There is no page 999")); assertNotNull(Sheet.current);
        type("137"); Rig.idle(1500);
        assertNull("the sheet closed", Sheet.current);
        assertEquals("10:0", r.flow.asked.replace(".0", ""));
        // and it says where that led, also when the screen begins a little earlier
        Rig.seen(r, t.indexOf("Paragraph 100.") - 30); r.savePos(); Rig.idle(200);
        assertEquals("Page 137 (11 of 24)", b.where);
    }
    static void type(String s) {
        EditText e = (EditText) Rig.find(Sheet.current.panel, v -> v instanceof EditText);
        e.setText(s); Rig.click(Rig.find(Sheet.current.panel, v -> v instanceof TextView && "Go".equalsIgnoreCase(((TextView) v).getText().toString()))); Rig.idle(300);
    }

    /** A damaged PDF says so and goes to its pages; one without words too. Neither loses anything. */
    /** Several screens of text are one page of the PDF: each can have its bookmark. */
    @Test public void bookmarksByScreen() throws Exception {
        ReaderActivity r = Rig.text(null).get();
        Store.Book b = Store.get(r).byId("pdf");
        int at = words(r).indexOf("Paragraph 42.");
        Rig.seen(r, at);
        r.toggleBookmark(); assertNotNull(r.currentBookmark());
        Rig.seen(r, at + 400);
        assertEquals("still the same page of the PDF", (int) FlowBook.read(b.bookmarks.get(0).pos)[0], r.flow.page());
        assertNull("the next screen has none", r.currentBookmark());
        r.toggleBookmark();
        assertEquals("the first one stays", 2, b.bookmarks.size());
        Rig.seen(r, at + 100);
        assertSame("a little further back it is the second", r.book.bookmarks.get(1), r.currentBookmark());
        r.toggleBookmark();
        assertEquals(1, b.bookmarks.size());
        Rig.seen(r, at); assertNotNull(r.currentBookmark());
        // one made on the pages, with the end of the page before still at the top, is for its page
        Store.Bookmark p = new Store.Bookmark(); p.pos = "7:-0.3"; p.label = "Page 8"; r.book.bookmarks.add(p);
        Rig.seen(r, r.flow.inText("7:0")[1]); assertSame(p, r.currentBookmark());
    }

    /** The PDF view may name the same place by the page after it: back in the text it is the same screen. */
    @Test public void thereAndBack() throws Exception {
        ActivityController<Rig.Reader> c = Rig.text(null);
        ReaderActivity r = c.get();
        Store.Book b = Store.get(r).byId("pdf");
        int at = words(r).indexOf("Paragraph 48.");
        Rig.seen(r, at); r.savePos();
        float[] p = FlowBook.read(b.pos);
        assertTrue("low on the page: " + b.pos, p[1] > 0.5f);
        float[] d = r.flow.down((int) (p[0] + 1) + ":" + (p[1] - 1));
        assertEquals(p[0], d[0], 0); assertEquals(p[1], d[1], 0.001f);
        int[] in = r.flow.inText((int) (p[0] + 1) + ":" + (p[1] - 1));
        assertTrue("never further on than it was: " + in[1] + " for " + at, in[1] <= at && in[1] > at - 200);
        c.pause(); c.stop(); c.destroy(); Rig.idle(1500);
        b.pos = (int) (p[0] + 1) + ":" + (p[1] - 1.015f);      // the gap between the pages is in it as well
        r = Rig.textAgain(r).get();
        assertEquals("the very letter", at, r.flow.seenAt);
    }

    /** One digit in search is a page to go to, not a word that is too short. */
    @Test public void aDigitInSearch() throws Exception {
        ReaderActivity r = Rig.text(null).get();
        String page = r.flow.numbers.name(4).substring(5);
        assertEquals(4, GoPage.find(r.flow.numbers, page));
        assertEquals(-1, GoPage.find(r.flow.numbers, "x")); assertEquals(-1, GoPage.find(null, "1"));
    }

    @Test public void noWords() throws Exception {
        for (String s : new String[]{"not a pdf", "%PDF-1.4\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n2 0 obj\n<< /Type /Pages /Count 1 /Kids [3 0 R] >>\nendobj\n3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 600] >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF"}) {
            ActivityController<Rig.Reader> c = Rig.text(b -> { try { java.nio.file.Files.write(java.nio.file.Paths.get(b.file), s.getBytes()); } catch (java.io.IOException e) { throw new RuntimeException(e); } b.pos = "3:0.5"; });
            ReaderActivity r = c.get();
            for (int i = 0; i < 200 && !r.isFinishing(); i++) { Thread.sleep(20); Rig.idle(20); }
            assertTrue("left for the pages", r.isFinishing());
            assertEquals("PdfActivity", Shadows.shadowOf(r).getNextStartedActivity().getComponent().getClassName().replaceAll(".*\\.", ""));
            assertEquals("the place stays", "3:0.5", Store.get(r).byId("pdf").pos);
            assertFalse("and next time it opens its pages", FlowBook.on(Store.get(r), Store.get(r).byId("pdf")));
            c.pause(); c.stop(); c.destroy();
        }
    }
}
