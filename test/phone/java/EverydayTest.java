package com.ev.folio;

import android.app.Activity;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import java.util.*;
import static org.junit.Assert.*;

/** Small things of every day that went wrong once: a second tap, a wrong tap, a search in another order, a key held down. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class EverydayTest {
    @Test public void oneTapTooMany() throws Exception {
        ActivityController<LibraryActivity> c = Rig.lib();
        LibraryActivity a = c.get();
        Store.Book b = Store.get(a).byId("whale");
        org.robolectric.shadows.ShadowActivity s = Shadows.shadowOf(a);
        while (s.getNextStartedActivity() != null);
        a.open(b, null); a.open(b, null);
        assertNotNull(s.getNextStartedActivity());
        assertNull("opened twice", s.getNextStartedActivity());
        c.pause(); c.resume();
        a.open(b, null);
        assertNotNull("opens again after coming back", s.getNextStartedActivity());
    }

    @Test public void undo() throws Exception {
        LibraryActivity a = Rig.lib().get();
        Store.Book b = Store.get(a).byId("whale"), c = Store.get(a).byId("sq");
        b.pos = "3:0.25"; b.where = "Chapter 4"; b.finished = true;
        float p = b.progress; long o = b.opened;
        a.bookActions(b); Rig.idle(900); Rig.click(Rig.words(a, "Mark as unread")); Rig.idle(900);
        assertEquals("", b.pos); assertFalse(b.finished);
        Rig.click(Rig.words(a, "Undo")); Rig.idle(400);
        assertEquals("3:0.25", b.pos); assertEquals("Chapter 4", b.where); assertTrue(b.finished); assertEquals(p, b.progress, 0); assertEquals(o, b.opened);
        a.startSelection(b); a.selected.add(c.id); a.refreshSelection(); Rig.idle(600);
        float cp = c.progress;
        Rig.click(Rig.find(a.selBottom, v -> v instanceof TextView && "Finished".contentEquals(((TextView) v).getText()))); Rig.idle(600);
        assertTrue(c.finished); assertNotNull(Rig.words(a, "2 books marked as finished"));
        Rig.click(Rig.words(a, "Undo")); Rig.idle(400);
        assertFalse(c.finished); assertEquals(cp, c.progress, 0); assertTrue(b.finished);
    }

    static String ids(LibraryActivity a, String q) {
        a.query = q;
        List<String> l = new ArrayList<>(); for (Store.Book b : a.visible()) l.add(b.id);
        a.query = ""; Collections.sort(l);
        return l.toString();
    }
    @Test public void search() throws Exception {
        LibraryActivity a = Rig.lib().get();
        assertEquals("[whale]", ids(a, "melville whale")); assertEquals("[whale]", ids(a, "moby-dick ")); assertEquals("[disc1]", ids(a, "pratchett  magic"));
        assertEquals("[]", ids(a, "melville magic")); assertEquals("[drac]", ids(a, "stoker"));
    }

    @Test public void heldKey() {
        int n = 0;
        for (int i = 0; i < 60; i++) if (!ReaderActivity.held(key(i, 1000 + i * 50))) n++;
        assertTrue("pages turned in 3 seconds: " + n, n >= 5 && n <= 7);
        for (int i = 0; i < 4; i++) assertFalse("quick presses all count", ReaderActivity.held(key(0, 9000 + i * 90)));
    }
    static KeyEvent key(int rep, long at) { return new KeyEvent(0, at, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, rep); }

    /** The change of details goes into the right author, whichever way the two fields stand. */
    @Test public void editAuthor() throws Exception { editAuthor(Rig.lib().get()); }
    @Test @Config(fontScale = 2f) public void editAuthorLargeText() throws Exception { editAuthor(Rig.lib().get()); }
    void editAuthor(LibraryActivity a) throws Exception {
        Store.Book b = Store.get(a).byId("note");
        b.author = "Old Name";
        a.showEditor(b, b.details(), b.details()); Rig.idle(1200);
        EditText n = (EditText) Rig.find(Sheet.current.panel, v -> v instanceof EditText && "Name".contentEquals(String.valueOf(((EditText) v).getHint())));
        n.setText("Jane Doe");
        Rig.click(Rig.find(Sheet.current.panel, v -> v instanceof TextView && !(v instanceof EditText) && "Save".equalsIgnoreCase(((TextView) v).getText().toString()))); Rig.settle();
        assertEquals("Jane Doe", b.author); assertEquals(1, b.authors.size());
        assertEquals("the hidden sort name goes along", "Doe, Jane", b.authors.get(0)[1]);
    }
}
