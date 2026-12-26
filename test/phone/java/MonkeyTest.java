package com.ev.folio;

import android.app.Activity;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import java.util.*;
import static org.junit.Assert.*;

/** Somebody who presses anything: hundreds of taps, long presses, typed words, scrolls, turns of the phone and Backs, in an order that is the same every time. Nothing may crash, stay busy or trap them. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MonkeyTest {
    static final int STEPS = Integer.getInteger("steps", 400);
    /** -Dmore=100: other orders than the usual ones. */
    static final int MORE = Integer.getInteger("more", 0);
    final List<String> did = new ArrayList<>();

    static List<View> pressable(View v, List<View> out) {
        if (v.getVisibility() != View.VISIBLE || v.getWidth() == 0) return out;
        android.graphics.Rect r = new android.graphics.Rect();
        if ((v.isClickable() || v.isLongClickable()) && v.isEnabled() && v.getGlobalVisibleRect(r)) out.add(v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) pressable(((ViewGroup) v).getChildAt(i), out);
        return out;
    }
    static String name(View v) {
        if (v.getContentDescription() != null) return v.getContentDescription().toString();
        TextView t = (TextView) Rig.find(v, x -> x instanceof TextView);
        return t == null ? v.getClass().getSimpleName() : t.getText().toString();
    }

    void run(Activity a, long seed, Runnable each) throws Exception {
        Random z = new Random(seed);
        String[] typed = {"", "whale", "  ", "\u201cx\u201d \\ % _", "a very long line of words that goes on and on and does not stop where it should", "3.5", "\uD83D\uDC33", "[(*"};
        for (int i = 0; i < STEPS; i++) {
            View top = Sheet.current != null ? Sheet.current.panel : a.getWindow().getDecorView();
            List<View> all = pressable(top, new ArrayList<>());
            int k = z.nextInt(100);
            String what;
            try {
                if (k < 8 || all.isEmpty()) { what = "Back"; did.add(what); StuckTest.back(a); }
                else if (k < 14) { did.add(what = "scroll"); View s = Rig.find(top, v -> v instanceof ScrollView || v instanceof ListView); if (s instanceof ListView) ((ListView) s).scrollListBy(z.nextInt(1200) - 400); else if (s != null) s.scrollBy(0, z.nextInt(1200) - 400); }
                else if (k < 17) { did.add(what = "turn the phone"); RuntimeEnvironment.setQualifiers(z.nextBoolean() ? "w915dp-h412dp-land-xhdpi" : "w412dp-h915dp-port-xhdpi"); a.onConfigurationChanged(a.getResources().getConfiguration()); }
                else {
                    View v = all.get(z.nextInt(all.size()));
                    if (v instanceof EditText) { String s = typed[z.nextInt(typed.length)]; did.add("type \"" + s + "\" into " + name(v)); ((EditText) v).setText(s); }
                    else if (k > 90 && v.isLongClickable()) { did.add("hold " + name(v)); v.performLongClick(); }
                    else { did.add("press " + name(v)); v.performClick(); }
                }
                Rig.idle(z.nextInt(4) == 0 ? 40 : 700);
                if (z.nextInt(10) == 0) Thread.sleep(30);
                each.run();
            } catch (Throwable t) {
                throw new AssertionError("seed " + seed + ", step " + i + ", after: " + String.join(" > ", did.subList(Math.max(0, did.size() - 12), did.size())), t);
            }
        }
        // and then the way out
        for (int i = 0; i < 12 && StuckTest.back(a); i++) {
            Rig.idle(900);
            View no = Rig.find(a.getWindow().getDecorView(), v -> v instanceof TextView && "Discard".equalsIgnoreCase(((TextView) v).getText().toString()));
            if (no != null) { no.performClick(); Rig.idle(1500); }        // Back alone keeps what was typed
        }
        assertFalse("Back never gets out: " + String.join(" > ", did.subList(Math.max(0, did.size() - 12), did.size())), StuckTest.back(a));
        assertNull(Sheet.current);
    }

    void library(long seed) throws Exception {
        LibraryActivity a = Rig.lib().get();
        Store st = Store.get(a);
        java.io.File f = new java.io.File(st.booksDir(), "own.epub"); Rig.epub(f);
        for (String id : new String[]{"whale", "sq"}) { Store.Book b = st.byId(id); b.file = f.getPath(); b.uri = null; b.folder = null; b.opt = 0; }
        run(a, seed + MORE, () -> { while (Shadows.shadowOf(a).getNextStartedActivity() != null); a.openedAt = 0; });
        for (int i = 0; i < 300 && (a.busy != null || a.optRun != null); i++) { Thread.sleep(20); Rig.idle(100); }
        assertNull("still busy", a.busy);
        OutsideTest.wrote();
        new org.json.JSONArray(Store.readText(new java.io.File(a.getFilesDir(), "library.json")));
    }
    void reader(long seed, String fmt, String text) throws Exception {
        ReaderActivity r = Rig.reader(fmt, text, "");
        Random z = new Random(seed);
        Rig.at(r, 0, 5, .2f, 2, 12);
        run(r, seed + MORE, () -> {
            if (z.nextInt(4) == 0 && !r.sections.isEmpty()) { int p = z.nextInt(12); Rig.at(r, p < 6 ? 0 : 1, p < 6 ? 5 : 11, p / 12f, p, 12); }
            if (z.nextInt(9) == 0) r.toggleBars();
            if (z.nextInt(9) == 0) r.next();
            if (z.nextInt(9) == 0) r.prev();
        });
    }

    /** A PDF as text, and afterwards its entry in the library is still whole. */
    @Test public void pdfText() throws Exception {
        ReaderActivity r = Rig.text(null).get();
        Store st = Store.get(r);
        Random z = new Random(7);
        int all = TextTest.words(r).length();
        did.add("(a PDF as text)");
        run(r, 7 + MORE, () -> {
            while (Shadows.shadowOf(r).getNextStartedActivity() != null);
            if (r.isFinishing()) return;
            if (z.nextInt(3) == 0) Rig.seen(r, z.nextInt(all));
            if (z.nextInt(9) == 0) r.toggleBars();
            if (z.nextInt(12) == 0) { int at = z.nextInt(all - 300); r.book.highlights.add(Rig.hl(TextTest.words(r).substring(at, at + 5 + z.nextInt(290)), null, "y", 0, at)); st.save(); }
        });
        st.save();
        Store.Book b = st.byId("pdf");
        int page = (int) FlowBook.read(b.pos)[0];
        assertTrue("the place is a page of the PDF: " + b.pos, page >= 0 && page < 24);
        assertNull(st.byId("pdf_t"));
        for (Store.Highlight h : b.highlights) { assertTrue(h.sec >= 0 && h.sec < 24); assertTrue("a highlight without its place on the page", h.rects != null && h.rects.length > 3); }
        for (Store.Bookmark m : b.bookmarks) assertTrue(m.pos, m.label.startsWith("Page "));
    }

    @Test public void library1() throws Exception { library(1); }
    @Test public void library2() throws Exception { library(2); }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2f) public void library3() throws Exception { library(3); }
    @Test public void book() throws Exception { reader(4, "epub", null); }
    @Test public void note() throws Exception { reader(5, "md", "# One\n\nHello [x](#two)\n\n## Two\n\n- a\n- b\n\n| a | b |\n|---|---|\n| 1 | 2 |\n"); }
    @Test public void plainText() throws Exception { reader(6, "txt", "CHAPTER 1\n\n" + Rig.LINE + "\n\nCHAPTER 2\n\n" + Rig.LINE); }
}
