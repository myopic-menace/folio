package com.ev.folio;

import android.app.Activity;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.*;
import java.util.*;
import static org.junit.Assert.*;

/** Nobody gets stuck: Back closes what is on top, everything scrolls to its end, and each setting is still set when its sheet is opened again. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class StuckTest {
    /** Presses Back the way the phone does: whoever asked for it last and highest gets it. True if that was something inside Folio. */
    static boolean back(Activity a) throws Exception {
        Object d = a.getOnBackInvokedDispatcher();
        java.lang.reflect.Field f = d.getClass().getDeclaredField("mActualDispatcher"); f.setAccessible(true);
        Object real = f.get(d);
        assertNotNull("the window has nobody to tell about Back", real);
        java.lang.reflect.Method m = real.getClass().getMethod("getTopCallback"); m.setAccessible(true);
        android.window.OnBackInvokedCallback c = (android.window.OnBackInvokedCallback) m.invoke(real);
        boolean ours = c != null && c.getClass().getName().startsWith("com.ev.folio.");
        if (ours) { c.onBackInvoked(); Rig.idle(1500); }
        return ours;
    }
    static boolean shows(Activity a, String s) { return Rig.find(a.getWindow().getDecorView(), v -> v instanceof TextView && s.equalsIgnoreCase(((TextView) v).getText().toString())) != null; }

    interface Open { void run() throws Exception; }
    /** Opens a sheet, goes to its end, and leaves it with Back. */
    static void sheet(Activity a, String name, Open o) throws Exception {
        o.run(); Rig.settle(); Rig.idle(1500);
        assertNotNull(name + " didn't open", Sheet.current);
        View panel = Sheet.current.panel;
        View s = Rig.find(panel, v -> (v instanceof ScrollView || v instanceof ListView) && v.canScrollVertically(1));
        if (s != null) {
            assertFalse(name + " doesn't open at its top", s.canScrollVertically(-1));
            for (int i = 0; i < 60 && s.canScrollVertically(1); i++) { if (s instanceof ListView) ((ListView) s).scrollListBy(s.getHeight() / 2); else s.scrollBy(0, s.getHeight() / 2); Rig.idle(50); }
            assertFalse(name + " doesn't reach its end", s.canScrollVertically(1));
        }
        // the last words are above the edge of the screen and the bar at its foot
        int[] low = {0}; int[] at = new int[2];
        Rig.find(panel, v -> { if (v instanceof TextView && ((TextView) v).length() > 0 && v.isShown()) { v.getLocationInWindow(at); low[0] = Math.max(low[0], at[1] + v.getHeight() - v.getPaddingBottom()); } return false; });
        assertTrue(name + " ends under the foot of the screen", low[0] <= a.getWindow().getDecorView().getHeight() - Ui.dp(Rig.NAV));
        assertTrue(name + " has no way back", back(a));
        assertNull(name + " stays after Back", Sheet.current);
    }

    @Test public void library() throws Exception {
        LibraryActivity a = Rig.lib().get();
        Store st = Store.get(a);
        assertFalse("Back leaves Folio from the library", back(a));
        for (String id : new String[]{"whale", "drac", "drm", "pdf", "note", "disc2"}) sheet(a, "menu of " + id, () -> a.bookActions(st.byId(id)));
        List<Store.Book> disc = new ArrayList<>(); for (int i = 1; i <= 4; i++) disc.add(st.byId("disc" + i));
        sheet(a, "settings", a::settingsSheet); sheet(a, "view", a::viewSheet); sheet(a, "add", a::addSheet); sheet(a, "shelves", a::shelvesSheet);
        sheet(a, "collections", () -> a.collectionSheet(disc)); sheet(a, "new collection", () -> a.newCollectionSheet(null));
        sheet(a, "editor", () -> a.showEditor(disc.get(0), disc.get(0).details(), disc.get(0).details()));
        sheet(a, "series", () -> a.seriesSheet("Discworld", null, disc)); sheet(a, "series subtitle", () -> a.seriesSubSheet("Discworld", disc));
        sheet(a, "delete", () -> a.confirmDeleteFiles(disc)); st.byId("whale").opt = 0; sheet(a, "optimize all", a::confirmOptimizeAll);
        a.startSelection(st.byId("whale")); Rig.idle(900); assertTrue(back(a)); assertFalse(a.selecting);
        a.toggleSearch(); Rig.idle(900); assertTrue(back(a)); assertFalse(a.searching);
        a.toggleSearch(); Rig.idle(600); a.startSelection(st.byId("whale")); Rig.idle(600); assertTrue(back(a)); assertFalse(a.selecting); assertTrue(a.searching); assertTrue(back(a)); assertFalse(a.searching);
        assertFalse("something still waits for Back", back(a));
        // the shelf: to its end, with the last title above the foot of the screen, and back at the top after a new order
        a.list.scrollListBy(1);
        for (int i = 0; i < 80 && a.list.canScrollVertically(1); i++) { a.list.scrollListBy(Ui.dp(200)); Rig.idle(30); }
        assertFalse(a.list.canScrollVertically(1));
        int[] at = new int[2]; View last = a.list.getChildAt(a.list.getChildCount() - 1); last.getLocationInWindow(at);
        assertTrue(at[1] + last.getHeight() - last.getPaddingBottom() <= a.getWindow().getDecorView().getHeight() - Ui.dp(Rig.NAV));
    }

    /** What was typed is not lost to a stray Back: it asks, and Back again keeps on editing. */
    @Test public void typedText() throws Exception {
        LibraryActivity a = Rig.lib().get();
        Store.Book b = Store.get(a).byId("whale");
        a.showEditor(b, b.details(), b.details()); Rig.idle(1200);
        EditText t = (EditText) Rig.find(Sheet.current.panel, v -> v instanceof EditText);
        t.setText("Another title"); Rig.idle(300);
        assertTrue(back(a));
        assertTrue(shows(a, "Discard changes?"));
        assertTrue(back(a));
        assertFalse(shows(a, "Discard changes?"));
        assertTrue("still editing", t.isShown() && "Another title".contentEquals(t.getText()));
        back(a); Rig.click(Rig.find(a.getWindow().getDecorView(), v -> v instanceof TextView && "DISCARD".equalsIgnoreCase(((TextView) v).getText().toString()))); Rig.idle(1500);
        assertFalse(t.isShown()); assertFalse(back(a)); assertEquals(Rig.LONG, b.title);
    }

    @Test public void reading() throws Exception {
        ReaderActivity r = Rig.reader("epub", null, "");
        Rig.at(r, 0, 5, .2f, 2, 12);
        assertFalse(back(r));
        r.book.highlights.add(Rig.hl("a plain sort of day", "Remember", "y", 0, 9));
        r.toggleBookmark(); Rig.idle(5000);
        for (int k = 0; k < 3; k++) { int tab = k; sheet(r, "contents " + k, () -> r.tocSheet(tab)); }
        sheet(r, "text and page", r::settingsSheet); sheet(r, "more settings", r::moreSheet); sheet(r, "highlight", () -> r.highlightSheet(r.book.highlights.get(0), false)); sheet(r, "search", r::searchSheet);
        // more highlights than fit on the screen
        for (int i = 1; i < 30; i++) r.book.highlights.add(Rig.hl("a plain sort of day " + i, i % 2 == 0 ? "Remember" : null, "y", 0, 9 + i));
        sheet(r, "a long list of highlights", () -> r.tocSheet(2));
        // a link: Back returns to where it was followed, and then leaves the book
        r.leave(); r.openSection(2, 0, "c5"); Rig.at(r, 0, 5, 0, 0, 12); Rig.idle(900);
        assertTrue(back(r)); assertEquals(0, r.section); assertEquals(.2f, r.secFrac, 1e-4);
        assertFalse(back(r));
        // a jump: the bar goes back to where you started, also after a second jump, and leaves by itself
        Rig.at(r, 0, 5, .2f, 2, 12); r.jumped(); r.goTo(2, 0); Rig.at(r, 0, 5, .5f, 6, 12); r.jumped(); r.goTo(1, 0); Rig.at(r, 0, 5, .1f, 1, 12); Rig.idle(900);
        Rig.click(Rig.find(r.root, v -> v instanceof TextView && ((TextView) v).getText().toString().equals("Go back"))); Rig.idle(900);
        assertEquals(0, r.section); assertNull(r.root.findViewWithTag("jumpbar"));
        // so does the phone's Back while the bar is up, and then it closes the book again
        Rig.at(r, 0, 5, .2f, 2, 12); r.jumped(); r.goTo(2, 0); Rig.at(r, 0, 5, .5f, 6, 12); Rig.idle(900);
        assertTrue(back(r)); Rig.idle(900); assertEquals(0, r.section); assertEquals(.2f, r.secFrac, 1e-4); assertFalse(back(r));
        Rig.at(r, 0, 5, .2f, 2, 12); r.jumped(); Rig.idle(11000); assertNull(r.root.findViewWithTag("jumpbar"));
    }

    /** A PDF as text, and what asks for a page or a password. */
    @Test public void pdfAsText() throws Exception {
        ReaderActivity r = Rig.text(null).get();
        Rig.seen(r, 200); assertFalse(back(r));
        r.toggleBars(); Rig.idle(1200);
        for (int k = 0; k < 3; k++) { int tab = k; sheet(r, "contents " + k, () -> r.tocSheet(tab)); }
        sheet(r, "go to page", () -> r.barPct.performClick()); sheet(r, "search", r::searchSheet);
        boolean[] left = {false};
        sheet(r, "password", () -> PdfPass.ask(r, r.root, r.flow.real, () -> {}, () -> left[0] = true));
        assertTrue("closed without a password, it goes back to the library", left[0]);
        // a jump to a page: the bar says the printed number, and Back returns to the place, also before the page came
        for (boolean came : new boolean[]{true, false}) {
            String t = TextTest.words(r); int at = t.indexOf("Paragraph 41.");
            Rig.seen(r, at); r.toPage.page(20);
            if (came) Rig.seen(r, t.indexOf("Paragraph 200.") + 1);
            assertTrue("where it was", shows(r, "You were on page 131"));
            assertTrue(back(r)); Rig.seen(r, at); r.savePos(); assertEquals("Page 131 (5 of 24)", r.flow.real.where);
            assertFalse(back(r));
        }
        // to its pages, and it stays that way
        Rig.click(Rig.named(r, "See the pages")); Rig.idle(900);
        assertTrue(r.isFinishing()); assertFalse(FlowBook.on(Store.get(r), Store.get(r).byId("pdf")));
        // closed while the words are still being taken out: nothing is left behind, nothing crashes
        FlowBook.set(Store.get(r), Store.get(r).byId("pdf"), true);
        String was = Store.get(r).byId("pdf").pos;
        org.robolectric.android.controller.ActivityController<Rig.Reader> c = Rig.start(Rig.Reader.class, new android.content.Intent(r, Rig.Reader.class).putExtra("id", "pdf")); c.setup();
        assertFalse("Back leaves", back(c.get())); c.get().finish(); c.pause(); c.stop(); c.destroy();
        for (int i = 0; i < 40; i++) { Thread.sleep(20); Rig.idle(20); }
        assertNull(Store.get(r).before); assertEquals("the place stays", was, Store.get(r).byId("pdf").pos);
    }

    // ---- settings ----
    static List<View> all(View v, Rig.Test t, List<View> out) { if (t.ok(v)) out.add(v); if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) all(((ViewGroup) v).getChildAt(i), t, out); return out; }
    static List<View> switches() { return all(Sheet.current.panel, v -> v instanceof Sheet.Switch, new ArrayList<>()); }
    static List<View> choices() { return all(Sheet.current.panel, v -> v instanceof Ui.Seg, new ArrayList<>()); }
    static String label(View v) { return ((TextView) Rig.find((View) v.getParent(), x -> x instanceof TextView)).getText().toString(); }
    /** Every switch both ways and every choice, each time closing the sheet and looking again. skip: ones that open something else. */
    static void settings(Activity a, String name, Open o, String... skip) throws Exception {
        o.run(); Rig.idle(1200);
        int n = switches().size(), m = choices().size();
        assertTrue(name, n + m > 0);
        for (int i = 0; i < n; i++) for (int turn = 0; turn < 2; turn++) {
            Sheet.Switch s = (Sheet.Switch) switches().get(i);
            String l = label(s);
            if (Arrays.asList(skip).contains(l)) continue;
            boolean want = !s.on;
            Rig.click(s); Rig.idle(900);
            if (Sheet.current != null) back(a);
            o.run(); Rig.idle(1200);
            assertEquals(name + ": " + l, want, ((Sheet.Switch) switches().get(i)).on);
        }
        for (int i = 0; i < m; i++) {
            int was = ((Ui.Seg) choices().get(i)).chosen, k = ((Ui.Seg) choices().get(i)).getChildCount();
            for (int c = 0; c <= k; c++) {
                int pick = c == k ? was : c;
                Ui.Seg seg = (Ui.Seg) choices().get(i);
                String l = ((TextView) seg.getChildAt(pick)).getText().toString();
                seg.getChildAt(pick).performClick(); Rig.idle(900);
                if (Sheet.current != null) back(a);
                o.run(); Rig.idle(1200);
                assertEquals(name + ": " + l, pick, ((Ui.Seg) choices().get(i)).chosen);
            }
        }
        back(a);
        System.out.println(name + ": " + n + " switches, " + m + " choices");
    }
    @Test public void settingsHold() throws Exception {
        LibraryActivity a = Rig.lib().get();
        settings(a, "view", a::viewSheet); settings(a, "settings", a::settingsSheet, "Daily auto-backup");
    }
    @Test public void pdfSettingsHold() throws Exception {
        Rig.fonts(); LibraryActivity l = org.robolectric.Robolectric.buildActivity(LibraryActivity.class).get(); Rig.library(l);
        org.robolectric.android.controller.ActivityController<PdfActivity> c = Rig.start(PdfActivity.class, new android.content.Intent(l, PdfActivity.class).putExtra("id", "pdf")); c.setup();
        PdfActivity p = c.get(); Rig.edges(p, 0, 0); Rig.idle(900); p.count = 33;
        settings(p, "pdf settings", p::settingsSheet);
    }

    static boolean there(String words) { return Rig.find(Sheet.current.panel, v -> v instanceof TextView && v.isShown() && ((TextView) v).getText().toString().startsWith(words)) != null; }
    static void press(String words) { Rig.click(Rig.find(Sheet.current.panel, v -> v instanceof TextView && v.isShown() && words.contentEquals(((TextView) v).getText()))); Rig.idle(900); }

    /** What is folded away is one tap further, and nothing is missing. */
    @Test public void foldsOpen() throws Exception {
        LibraryActivity a = Rig.lib().get();
        Store st = Store.get(a);
        a.settingsSheet(); Rig.idle(1200);
        assertFalse(there("Link a folder"));
        press("Linked folders"); for (String s : new String[]{"Link a folder", "Unlink"}) assertTrue(s, there(s));
        press("Backup"); for (String s : new String[]{"Back up now", "Daily auto-backup", "Restore from a backup"}) assertTrue(s, there(s));
        press("Linked folders"); assertFalse(there("Link a folder"));
        // the line says what was chosen under it
        press("Keep originals for Undo"); press("Until I clear");
        assertEquals(0, st.keepOriginals());
        assertEquals("Until I clear", ((Sheet.Fold) Rig.find(Sheet.current.panel, v -> v instanceof Sheet.Fold)).value.getText().toString());
        back(a);
        a.viewSheet(); Rig.idle(1200);
        press("More"); for (String s : new String[]{"Filters & shelves", "Re-read all books", "Optimize whole library"}) assertTrue(s, there(s));
        press("Author"); assertEquals("author", st.prefs.getString("sort2", "")); assertNull(Sheet.current);
        // choosing one book: More is the book's menu with all of it showing
        a.startSelection(st.byId("whale")); Rig.idle(900);
        Rig.click(Rig.find(a.selBottom, v -> v instanceof TextView && "More".contentEquals(((TextView) v).getText()))); Rig.idle(1500);
        assertFalse(a.selecting);
        for (String s : new String[]{"Edit details", "Collections", "Hide", "Optimize", "Reload from file", "Delete file from folder"}) assertTrue(s, there(s));
        back(a);
    }

    /** A chip dragged by its handle, or moved with a screen reader, stays where it was put. */
    @Test public void shelfOrder() throws Exception {
        LibraryActivity a = Rig.lib().get();
        Store st = Store.get(a);
        a.shelvesSheet(); Rig.idle(1500);
        List<String> was = new ArrayList<>(); for (LibraryActivity.Chip c : a.allChips()) was.add(c.key);
        View grip = Rig.find(Sheet.current.panel, v -> v.getContentDescription() != null && v.getContentDescription().toString().startsWith("Move "));
        View row = (View) grip.getParent(), deco = a.getWindow().getDecorView();
        ViewGroup rows = (ViewGroup) row.getParent();
        int[] at = new int[2]; grip.getLocationInWindow(at);
        float x = at[0] + grip.getWidth() / 2f, y = at[1] + grip.getHeight() / 2f; int h = row.getHeight();
        long t = android.os.SystemClock.uptimeMillis();
        deco.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0));
        for (int i = 1; i <= 20; i++) {
            deco.dispatchTouchEvent(MotionEvent.obtain(t, t + i * 16, MotionEvent.ACTION_MOVE, x, y + i * h * 2.2f / 20, 0)); Rig.idle(16);
            int[] r = new int[2]; row.getLocationInWindow(r);
            assertEquals("under the finger", y + i * h * 2.2f / 20, r[1] + row.getHeight() / 2f, Ui.dp(12));
        }
        deco.dispatchTouchEvent(MotionEvent.obtain(t, t + 400, MotionEvent.ACTION_UP, x, y + h * 2.2f, 0)); Rig.idle(900);
        assertNotNull("the sheet stays", Sheet.current);
        assertEquals(2, rows.indexOfChild(row)); assertEquals(0, row.getTranslationY(), 0);
        List<String> want = new ArrayList<>(was); want.add(2, want.remove(0));
        List<String> now = new ArrayList<>(); for (LibraryActivity.Chip c : a.allChips()) now.add(c.key);
        assertEquals(want, now); assertEquals(want, st.strList("chips_order"));
        // the same with a screen reader, back to the start and no further
        assertTrue(grip.performAccessibilityAction(android.R.id.button1, null)); assertTrue(grip.performAccessibilityAction(android.R.id.button1, null));
        assertFalse(grip.performAccessibilityAction(android.R.id.button1, null));
        assertEquals(was, st.strList("chips_order"));
        // where Folio opens
        press("Folio opens on");
        Sheet.Fold f = (Sheet.Fold) Rig.find(Sheet.current.panel, v -> v instanceof Sheet.Fold);
        LibraryActivity.Chip last = a.visibleChips().get(a.visibleChips().size() - 1);
        Rig.click(Rig.find(f.inside, v -> v instanceof TextView && last.label.contentEquals(((TextView) v).getText()))); Rig.idle(900);
        assertEquals(last.key, st.prefs.getString("chip_default", "")); assertEquals(last.key, a.filterKey);
        assertTrue(last.label.startsWith(f.value.getText().toString().replace("…", "")));
    }
    @Test public void pageSettingsHold() throws Exception {
        ReaderActivity r = Rig.reader("epub", null, "");
        Rig.at(r, 0, 5, .2f, 2, 12);
        settings(r, "text and page", r::settingsSheet); settings(r, "more settings", r::moreSheet);
    }

    /** What the settings are for: each one changes the shelf or the page. */
    @Test public void settingsWork() throws Exception {
        LibraryActivity a = Rig.lib().get();
        Store st = Store.get(a);
        String[] first = {"recent:whale", "title:pdf", "author:sq", "series:disc1", "progress:disc1", "year:disc1", "added:tall"};
        for (String f : first) { st.put("sort2", f.split(":")[0]); a.refresh(true); assertEquals(f, f.split(":")[1], a.visible().get(0).id); }
        ReaderActivity r = Rig.reader("epub", null, "");
        Rig.at(r, 0, 5, .2f, 2, 12);
        for (String[] p : new String[][]{{"font_book", "1"}, {"lhi", "2"}, {"margin", "2"}, {"justify", "x"}, {"warm", "60"}}) {
            st.prefs.edit().remove(p[0]).commit(); String was = r.css();
            if (p[1].equals("x")) st.put(p[0], !st.justify()); else st.put(p[0], Integer.parseInt(p[1]));
            assertNotEquals(p[0] + " changes nothing", was, r.css());
        }
        assertFalse(r.footRight.getText().toString().contains(":"));
        st.put("clock", true); r.updateFooter(); assertTrue(r.footRight.getText().toString(), r.footRight.getText().toString().contains(":"));
    }
}
