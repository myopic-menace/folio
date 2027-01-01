package com.ev.folio;

import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.*;
import java.util.*;

/** Every screen, sheet and message, on a normal and a small phone, sideways, and with larger text. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LooksTest {
    static final String SMALL = "w360dp-h640dp-xhdpi", WIDE = "w915dp-h412dp-land-xhdpi";

    Looks looks;
    android.app.Activity a;
    void open(String name) throws Exception { Rig.idle(1500); looks.check(name); ends(name); shut(); }
    /** The same sheet closed, and with everything that folds open. */
    void folds(String name, Runnable sheet) throws Exception {
        sheet.run(); open(name);
        sheet.run(); Rig.idle(1500);
        List<View> all = StuckTest.all(Sheet.current.panel, v -> v instanceof Sheet.Fold, new ArrayList<>());
        Assert.assertFalse(name + " has nothing that folds", all.isEmpty());
        for (View f : all) ((Sheet.Fold) f).open(true);
        open(name + "-open");
    }
    /** The rest of a sheet that scrolls. */
    void ends(String name) throws Exception {
        if (Sheet.current == null) return;
        View s = Rig.find(Sheet.current.panel, v -> v instanceof ScrollView && v.canScrollVertically(1));
        for (int i = 1; s != null && s.canScrollVertically(1) && i < 12; i++) { s.scrollBy(0, (int) (s.getHeight() * .8f)); Rig.idle(200); looks.check(name + "-" + i); }
    }
    void shut() { for (int i = 0; i < 4 && Sheet.current != null; i++) { Sheet.current.dismiss(); Rig.idle(1200); } }
    void done() {
        System.out.println("looked at " + looks.screens + " screens");
        for (String s : looks.found) System.out.println("LOOK " + s);
        Assert.assertTrue(looks.found.size() + " things look wrong:\n" + String.join("\n", looks.found), looks.found.isEmpty());
    }

    void library(String set) throws Exception {
        LibraryActivity a = Rig.lib().get(); this.a = a; looks = new Looks(a, set);
        Store st = Store.get(a);
        looks.check("library");
        for (int i = 1; i <= 3; i++) { a.list.scrollListBy(Ui.dp(260)); Rig.idle(400); looks.check("library-" + i); }
        a.list.setSelection(0); Rig.idle(300);
        for (String sort : LibraryActivity.SORT_KEYS) { st.put("sort2", sort); a.refresh(true); Rig.idle(500); looks.check("sort-" + sort); }
        st.put("sort2", "recent"); st.put("group", true); a.refresh(true); Rig.idle(500); looks.check("grouped"); st.put("group", false);
        a.startSelection(st.byId("tall")); Rig.idle(1000); looks.check("selected"); a.toggleSelect(st.byId("whale")); Rig.idle(500); looks.check("selected-two"); a.endSelection(); Rig.idle(900);
        a.toggleSearch(); Rig.idle(900); looks.check("search"); a.searchField.setText("zzz"); Rig.idle(700); looks.check("search-none"); a.toggleSearch(); Rig.idle(900);
        Ui.toast(a, "Added 14 · optimized 12 · 2 need attention — reports are in each book's menu"); Rig.idle(900); looks.check("message"); Rig.idle(8000);
        a.showUndoBar("2 books marked as finished", () -> {}); Rig.idle(900); looks.check("undo"); Rig.idle(10000);
        a.showUndo("Removed 2 books"); Rig.idle(900); looks.check("undo-remove"); a.hideUndo(); Rig.idle(900);
        a.showBusy("Checking folders…"); Rig.idle(900); looks.check("busy"); a.hideBusy(); Rig.idle(900);
        LibraryActivity.OptRun run = a.new OptRun(14); a.optRun = run; run.showCard(); run.k = 1; run.title = "Dracula"; run.what = "Pictures, 12 of 40"; run.done = .3f; run.update.run(); Rig.idle(1200); looks.check("optimizing"); run.card.performClick(); Rig.idle(600); looks.check("optimizing-details"); run.hideCard(); a.optRun = null; Rig.idle(900);
        a.filterKey = "pdfs"; for (Store.Book b : st.books) if ("pdf".equals(b.fmt)) b.hidden = true; a.refresh(true); Rig.idle(600); looks.check("nothing-here");
        for (Store.Book b : st.books) b.opened = 0; a.filterKey = "all"; a.refresh(true); Rig.idle(900); looks.check("nothing-started");
        st.books.clear(); a.refresh(true); Rig.idle(900); looks.check("no-books");
        done();
    }

    void librarySheets(String set) throws Exception {
        LibraryActivity a = Rig.lib().get(); this.a = a; looks = new Looks(a, set);
        Store st = Store.get(a);
        Store.Book whale = st.byId("whale"), white = st.byId("white");
        white.optReport = "Removed 3 pages: copyright, also by, newsletter\nSize: 4.6 MB → 1.5 MB"; white.optTime = System.currentTimeMillis();
        for (String id : new String[]{"whale", "drac", "white", "drm", "pdf", "note"}) folds("book-" + id, () -> a.bookActions(st.byId(id)));
        folds("settings", a::settingsSheet);
        folds("view", a::viewSheet);
        a.addSheet(); open("add");
        folds("shelves", a::shelvesSheet);
        a.collectionSheet(Collections.singletonList(whale)); open("collections");
        a.newCollectionSheet(null); open("new-collection");
        a.newCollectionSheet(st.collections().get(0).id); open("edit-collection");
        folds("edit-details", () -> a.showEditor(whale, whale.details(), whale.details()));
        List<Store.Book> disc = new ArrayList<>(); for (int i = 1; i <= 4; i++) disc.add(st.byId("disc" + i));
        a.seriesSheet("Discworld", null, disc); open("series");
        a.seriesSubSheet("Discworld", disc); open("series-subtitle");
        a.confirmDeleteFiles(disc); open("delete-files");
        a.confirmDeleteFiles(Collections.singletonList(whale)); open("delete-file");
        whale.opt = 0; a.confirmOptimizeAll(); open("optimize-all");
        whale.opt = 99; a.reportSheet(Arrays.asList(white), new HashSet<>(Arrays.asList("white"))); open("report");
        Store.Book drm = st.byId("drm"), drac = st.byId("drac"); drm.optReport = "Needs attention: This book has DRM (copy protection)."; drm.attention = "This book has DRM (copy protection)."; drac.optReport = "Already fine";
        folds("report-of-many", () -> a.reportSheet(Arrays.asList(white, drm, drac, whale), new HashSet<>(Arrays.asList("white"))));
        a.moreActions(Arrays.asList(white, whale)); open("more-for-two");
        a.showProblem(whale, "Saved in Folio only", "Folio couldn't write the cover into the file. It is kept in Folio, so you see it here, but other apps won't.", "Open Settings, then Linked folders, and tap “Allow changes”.", "SecurityException: write denied"); open("problem");
        done();
    }

    void reading(String set) throws Exception {
        ReaderActivity r = Rig.reader("epub", null, ""); this.a = r; looks = new Looks(r, set);
        Rig.at(r, 1, 11, .5f, 5, 12); looks.check("page");
        r.toggleBars(); Rig.idle(1200); looks.check("bars");
        r.tocSheet(0); Rig.settle(); open("contents");
        r.tocSheet(1); open("no-bookmarks"); r.tocSheet(2); open("no-highlights");
        r.toggleBookmark(); Rig.idle(900); looks.check("bookmarked"); Rig.idle(5000);
        r.book.highlights.add(Rig.hl("a plain sort of day, and nobody in the house expected anything", "Remember this one before Monday's meeting, and tell Sam", "y", 0, 9)); r.book.highlights.add(Rig.hl("nobody in the house", "", "b", 1, 60));
        r.tocSheet(1); open("bookmarks"); r.tocSheet(2); open("highlights");
        r.highlightSheet(r.book.highlights.get(0), false); open("highlight");
        r.settingsSheet(); open("text-and-page"); r.moreSheet(); open("more-settings");
        r.searchSheet(); Rig.idle(900); ((EditText) Rig.find(Sheet.current.content, v -> v instanceof EditText)).setText("nobody"); Rig.settle(); open("search");
        r.goToHit(1); Rig.idle(1500); looks.check("result-and-bars"); r.toggleBars(); Rig.idle(1200); looks.check("result");
        r.jumped(); Rig.idle(1200); looks.check("jumped"); r.toggleBars(); Rig.idle(1200); looks.check("jumped-and-bars"); r.toggleBars(); r.jumps.hide(); Rig.idle(900);
        Store.get(r).put("foottime", 1); r.pace = new Pace("900:30"); r.updateFooter(); Rig.settle(); looks.check("time-left");
        r.leave(); r.openSection(2, 0, "c5"); Rig.at(r, 0, 5, 0, 0, 12); Rig.idle(900); looks.check("after-a-link");
        done();
    }

    void pdf(String set) throws Exception {
        Rig.fonts(); LibraryActivity l = org.robolectric.Robolectric.buildActivity(LibraryActivity.class).get(); Rig.library(l);
        org.robolectric.android.controller.ActivityController<PdfActivity> c = Rig.start(PdfActivity.class, new android.content.Intent(l, PdfActivity.class).putExtra("id", "pdf")); c.setup();
        PdfActivity p = c.get(); this.a = p; looks = new Looks(p, set); Rig.edges(p, 0, 0); Rig.idle(100); p.count = 33;
        p.onTap(); Rig.idle(1200); looks.check("bars");
        p.jumped(); Rig.idle(1200); looks.check("jumped"); p.jumps.hide(); Rig.idle(900);
        p.outline = new ArrayList<>();
        for (int i = 0; i < 8; i++) { PdfOutline.Item it = new PdfOutline.Item(); it.title = "Section " + (i + 1) + (i == 2 ? ". A rather long heading that needs two lines to fit in the list" : ""); it.page = i * 4; it.depth = i % 3 == 1 ? 1 : 0; p.outline.add(it); }
        p.tocSheet(0); open("contents"); p.tocSheet(1); open("no-bookmarks"); p.tocSheet(2); open("no-highlights");
        Store.Bookmark m = new Store.Bookmark(); m.pos = "11:0"; m.label = "Page 12"; p.book.bookmarks.add(m); p.tocSheet(1); open("bookmarks");
        folds("settings", p::settingsSheet);
        String[] printed = new String[33]; for (int i = 0; i < 33; i++) printed[i] = i < 12 ? PdfNumbers.roman(i + 1) : String.valueOf(i + 138);
        p.numbers = new PdfNumbers(printed, 33); p.onPage(20, 33); Rig.idle(300); looks.check("printed-number");
        p.tocSheet(0); open("contents-printed-numbers");
        GoPage.sheet(p, p.root, p.pdf, p.numbers, x -> {}); Rig.settle(); Rig.idle(900); TextTest.type("999"); open("go-to-page");
        PdfPass.ask(p, p.root, p.book, () -> {}, () -> {}); open("password");
        PdfPass.ask(p, p.root, p.book, () -> {}, () -> {}); Rig.settle(); Rig.idle(900);
        ((EditText) Rig.find(Sheet.current.panel, v -> v instanceof EditText)).setText("a wrong one"); Rig.click(Rig.find(Sheet.current.panel, v -> v instanceof TextView && "Open".equalsIgnoreCase(((TextView) v).getText().toString())));
        for (int i = 0; i < 20; i++) { Thread.sleep(20); Rig.idle(20); } open("password-wrong");
        done();
    }

    void pdfText(String set) throws Exception {
        ReaderActivity r = Rig.text(null).get(); this.a = r; looks = new Looks(r, set);
        Rig.seen(r, TextTest.words(r).indexOf("Paragraph 200.") + 1); r.savePos(); Rig.idle(900); looks.check("page");
        r.toggleBars(); Rig.idle(1200); looks.check("bars");
        r.toggleBookmark(); Rig.idle(6000); r.book.highlights.add(Rig.hl("Paragraph 200. It was a plain sort of day", "Remember", "y", r.section, TextTest.words(r).indexOf("Paragraph 200."))); Store.get(r).save();
        r.tocSheet(0); open("contents"); r.tocSheet(1); open("bookmarks"); r.tocSheet(2); open("highlights");
        r.settingsSheet(); open("text-and-page"); r.moreSheet(); open("more-settings");
        r.barPct.performClick(); open("go-to-page");
        r.searchSheet(); Rig.idle(900); ((EditText) Rig.find(Sheet.current.content, v -> v instanceof EditText)).setText("140"); Rig.settle(); open("search-a-page");
        r.toggleBars(); Rig.idle(1200); r.waitForText().setText("Turning the pages into text  ·  42%"); Rig.idle(300); looks.check("turning-into-text");
        done();
    }

    @Test public void library() throws Exception { library("normal"); }
    @Test public void librarySheets() throws Exception { librarySheets("normal"); }
    @Test public void reading() throws Exception { reading("normal"); }
    @Test public void pdf() throws Exception { pdf("normal-pdf"); }
    @Test public void pdfText() throws Exception { pdfText("normal-pdf-text"); }
    @Test @Config(qualifiers = SMALL, fontScale = 1.3f) public void smallLibrary() throws Exception { library("small"); }
    @Test @Config(qualifiers = SMALL, fontScale = 1.3f) public void smallLibrarySheets() throws Exception { librarySheets("small"); }
    @Test @Config(qualifiers = SMALL, fontScale = 1.3f) public void smallReading() throws Exception { reading("small"); }
    @Test @Config(qualifiers = SMALL, fontScale = 1.3f) public void smallPdf() throws Exception { pdf("small-pdf"); }
    @Test @Config(qualifiers = SMALL, fontScale = 1.3f) public void smallPdfText() throws Exception { pdfText("small-pdf-text"); }
    @Test @Config(fontScale = 2f) public void largeLibrary() throws Exception { library("large"); }
    @Test @Config(fontScale = 2f) public void largeLibrarySheets() throws Exception { librarySheets("large"); }
    @Test @Config(fontScale = 2f) public void largeReading() throws Exception { reading("large"); }
    @Test @Config(fontScale = 2f) public void largePdf() throws Exception { pdf("large-pdf"); }
    @Test @Config(fontScale = 2f) public void largePdfText() throws Exception { pdfText("large-pdf-text"); }
    @Test @Config(qualifiers = WIDE) public void wideLibrary() throws Exception { library("wide"); }
    @Test @Config(qualifiers = WIDE) public void wideLibrarySheets() throws Exception { librarySheets("wide"); }
    @Test @Config(qualifiers = WIDE) public void wideReading() throws Exception { reading("wide"); }
    @Test @Config(qualifiers = WIDE) public void widePdf() throws Exception { pdf("wide-pdf"); }
    @Test @Config(qualifiers = WIDE) public void widePdfText() throws Exception { pdfText("wide-pdf-text"); }
    @Test @Config(qualifiers = SMALL, fontScale = 2f) public void tightLibrary() throws Exception { library("tight"); }
    @Test @Config(qualifiers = SMALL, fontScale = 2f) public void tightLibrarySheets() throws Exception { librarySheets("tight"); }
    @Test @Config(qualifiers = SMALL, fontScale = 2f) public void tightReading() throws Exception { reading("tight"); }
    @Test @Config(qualifiers = SMALL, fontScale = 2f) public void tightPdf() throws Exception { pdf("tight-pdf"); }
    @Test @Config(qualifiers = SMALL, fontScale = 2f) public void tightPdfText() throws Exception { pdfText("tight-pdf-text"); }
}
