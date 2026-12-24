package com.ev.folio;

import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.*;
import java.util.*;
import java.util.regex.*;
import static org.junit.Assert.*;

/** One book, one answer: how far you are, the page, the chapter and how many books there are read the same wherever they are written. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class NumbersTest {
    static int percentIn(CharSequence s) {
        Matcher m = Pattern.compile("(\\d+)%").matcher(s == null ? "" : s);
        assertTrue("no percent in \"" + s + "\"", m.find());
        return Integer.parseInt(m.group(1));
    }
    static List<String> texts(View v, List<String> out) {
        if (v.getVisibility() != View.VISIBLE) return out;
        if (v instanceof TextView) out.add(((TextView) v).getText().toString());
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) texts(((ViewGroup) v).getChildAt(i), out);
        return out;
    }
    static LibraryActivity.Cell cell(View v, String id) {
        return (LibraryActivity.Cell) Rig.find(v, x -> x instanceof LibraryActivity.Cell && ((LibraryActivity.Cell) x).book != null && ((LibraryActivity.Cell) x).book.id.equals(id));
    }

    /** The card at the top, the cover on the shelf and the book's own sheet, for places from the first page to the last. */
    @Test public void howFar() throws Exception {
        LibraryActivity a = Rig.lib().get();
        Store.Book b = Store.get(a).byId("whale");
        for (float p : new float[]{.0004f, .004f, .015f, .5f, .876f, .994f, .996f, .9989f, 1f}) for (boolean fin : new boolean[]{false, true}) {
            b.progress = p; b.finished = fin; b.opened = System.currentTimeMillis();
            a.refresh(true); Rig.idle(600);
            int want = fin || p == 1f ? 100 : Math.min(99, Math.round(p * 100));
            String what = p + (fin ? " finished" : "");
            LibraryActivity.Cell c = cell(a.list, "whale");
            assertNotNull(c);
            if (!fin && p > .001f) assertEquals("cover, " + what, want, percentIn(c.getContentDescription()));
            assertEquals("Finished under the cover, " + what, fin, c.done.getVisibility() == View.VISIBLE);
            assertEquals("bar under the cover, " + what, !fin && p > .001f, c.bar.getVisibility() == View.VISIBLE);
            for (View r : rings(a.list, new ArrayList<>())) if (!fin) assertEquals("card, " + what, want, percentIn(r.getContentDescription()));
            a.bookActions(b); Rig.idle(900);
            assertEquals("sheet, " + what, want, percentIn(rings(Sheet.current.panel, new ArrayList<>()).get(0).getContentDescription()));
            assertFalse("it was opened, so not \"Not started\", " + what, texts(Sheet.current.panel, new ArrayList<>()).contains("Not started"));
            Sheet.current.dismiss(); Rig.idle(900);
        }
    }
    static List<View> rings(View v, List<View> out) {
        if (v.getVisibility() != View.VISIBLE) return out;
        if (v instanceof Ui.Ring) out.add(v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) rings(((ViewGroup) v).getChildAt(i), out);
        return out;
    }

    /** The count at the top, the sections and the series lines against the books themselves, with books that are gone, hidden, finished or half known. */
    @Test public void howMany() throws Exception {
        LibraryActivity a = Rig.lib().get();
        Store st = Store.get(a);
        st.byId("note").opened = 0;                         // a place from an old backup, which didn't say when it was read
        int shown = 0, done = 0;
        for (Store.Book b : st.books) if (b.shown()) { shown++; if (b.finished) done++; }
        assertEquals(shown, a.visible().size());
        assertTrue(String.valueOf(texts(a.list, new ArrayList<>())), texts(a.list, new ArrayList<>()).toString().toLowerCase().contains(shown + " books"));
        st.put("group", true); a.refresh(true); Rig.idle(600);
        int sum = 0;
        for (LibraryActivity.Row r : a.adapter.rows) if (r.type == LibraryActivity.T_SECTION) {
            int n = Integer.parseInt(r.sub.split(" ")[0]), k = 0;
            for (int i = a.adapter.rows.indexOf(r) + 1; i < a.adapter.rows.size() && a.adapter.rows.get(i).type == LibraryActivity.T_BOOKS; i++) for (Store.Book b : a.adapter.rows.get(i).books) {
                k++;
                assertEquals(b.title + " under " + r.label, b.finished ? "Finished" : b.opened > 0 || b.progress > .001f ? "Reading" : "Unread", r.label);
            }
            assertEquals(r.label, n, k); sum += n;
        }
        assertEquals(shown, sum);
        st.put("group", false); st.put("sort2", "series");
        for (boolean hide : new boolean[]{false, true}) {
            st.put("hide_finished", hide); a.refresh(true); Rig.idle(600);
            assertEquals(hide ? shown - done : shown, a.visible().size());
            for (LibraryActivity.Row r : a.adapter.rows) if (r.type == LibraryActivity.T_SHELF) { assertEquals("Terry Pratchett · 1/4 read", r.sub); assertEquals(hide ? 3 : 4, r.books.size()); }
        }
    }

    /** The foot of the page, the bars, the bookmark, the highlight, the contents and what the library is told. */
    @Test public void inABook() throws Exception {
        ReaderActivity r = Rig.reader("epub", null, "");
        float last = -1;
        for (int sec = 0; sec < 3; sec++) {
            if (sec > 0) { r.openSection(sec, 0, null); Rig.idle(300); }
            for (int page = 0; page < 12; page++) {
                Rig.at(r, page < 6 ? 0 : 1, page < 6 ? 5 : 11, page / 12f, page, 12);
                String at = "file " + sec + " page " + page;
                String chapter = "Chapter " + (sec * 2 + (page < 6 ? 1 : 2)), foot = r.footRight.getText().toString();
                r.updateBars(); r.keepPos();
                int pct = percentIn(foot);
                assertEquals(at, pct, percentIn(r.barPct.getText()));
                assertEquals(at, pct, Ui.pct(r.book.progress));
                assertTrue(at, r.footLeft.getText().toString().startsWith(chapter));
                assertEquals(at, r.footLeft.getText().toString(), r.barChapter.getText().toString());
                assertEquals(at, r.footLeft.getText().toString(), r.book.where);
                assertTrue(at + " goes back", r.book.progress >= last); last = r.book.progress;
                assertEquals(at, sec == 2 && page == 11, pct == 100);
                int left = (page < 6 ? 5 : 11) - page;
                assertEquals(at, left > 0, r.barPct.getText().toString().contains(left + (left == 1 ? " page left" : " pages left")));
                if (page == 7) {
                    r.toggleBookmark();
                    Store.Bookmark b = r.currentBookmark();
                    assertEquals(at, pct, Ui.pct(b.progress)); assertEquals(at, r.book.where, b.label);
                    r.tocSheet(0); Rig.settle();
                    assertTrue(at, texts(Sheet.current.panel, new ArrayList<>()).contains(left + " pages left"));
                    r.tocSheet(1); Rig.idle(900);
                    boolean same = false; for (String s : texts(Sheet.current.panel, new ArrayList<>())) same |= s.startsWith(pct + "% · ");
                    assertTrue(at, same);
                    Sheet.current.dismiss(); Rig.idle(900);
                }
            }
        }
    }

    /** Closing a book again before its page has come leaves the place and the number alone. */
    @Test public void closedAtOnce() throws Exception {
        ReaderActivity r = Rig.reader("epub", null, "2:0.9166667");
        r.book.progress = 1f; r.book.where = "Chapter 6"; r.turningAt = android.os.SystemClock.uptimeMillis();
        r.savePos();
        assertEquals(1f, r.book.progress, 0); assertEquals("Chapter 6", r.book.where); assertEquals("2:0.9166667", r.book.pos);
    }

    /** A library with holes in it: no author, no size, no title, a place that can't be, a number that isn't one. */
    @Test public void holes() throws Exception {
        LibraryActivity a = Rig.lib().get();
        Store st = Store.get(a);
        Store.Book b = st.byId("whale");
        b.author = null; b.where = null; b.size = 0; b.series = "Alone"; b.seriesIndex = 0;
        for (float p : new float[]{Float.NaN, -1, 7}) {
            b.progress = p; a.refresh(true); Rig.idle(400); a.bookActions(b); Rig.idle(900);
            int n = percentIn(rings(Sheet.current.panel, new ArrayList<>()).get(0).getContentDescription());
            assertTrue(p + " reads " + n, n >= 0 && n <= 100);
            for (String s : texts(Sheet.current.panel, new ArrayList<>())) assertFalse(s, s.contains("null") || s.contains("NaN"));
            Sheet.current.dismiss(); Rig.idle(900);
        }
        for (String pos : new String[]{"9:0.5", "x:y", "1:7", "-1:0"}) { ReaderActivity r = Rig.reader("epub", null, pos); assertTrue(pos, r.section >= 0 && r.section < 3); r.finish(); }
    }
}
