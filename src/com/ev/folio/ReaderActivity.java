package com.ev.folio;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import org.json.JSONObject;

/** Reader for EPUB, Markdown, plain text and Office files, rendered in a paginated WebView. */
public class ReaderActivity extends Activity implements Ui.Floor {
    static final String HOST = "folio.local";
    static final String BASE = "https://" + HOST + "/";

    // theme: bg, text, secondary, link, rule, codebg
    static final String[][] THEMES = {
            {"#070B1A", "#DCE4F2", "#A9B5CA", "#9FE8D2", "rgba(220,228,242,.14)", "rgba(255,255,255,.06)", "#131A33"},
            {"#000000", "#C4CCD6", "#7D8A9C", "#A8E4F2", "rgba(196,204,214,.14)", "rgba(255,255,255,.07)", "#121417"},
            {"#F4ECDD", "#43341F", "#86745C", "#0E7C99", "rgba(67,52,31,.16)", "rgba(67,52,31,.07)", "#FBF5EA"},
            {"#FBFBF8", "#1F242B", "#6B7480", "#0A7EA4", "rgba(31,36,43,.13)", "rgba(31,36,43,.05)", "#FFFFFF"},
    };
    static final String[] THEME_NAMES = {"Night", "Black", "Sepia", "Paper"};
    static final String[] FONTS = {
            "\"Noto Serif\", \"Source Serif 4\", Georgia, serif",
            "\"Google Sans Text\", \"Google Sans\", Roboto, \"Noto Sans\", sans-serif",
            null};
    static final String[] FONT_NAMES = {"Serif", "Sans", "Original"};
    static final int[] MARGINS = {16, 24, 36};
    static final int[] LINE = {14, 16, 19};

    static final class Section { String path; String html; long size; String title; String cls;
        /** How many pages it had when it was last on the screen, 0 before that. */
        int pages;
        /** The contents entries that point into this file, in order: one file often holds several chapters. */
        int[] entries = {};
        /** Where each of them starts, 0 to 1 of the file; null until {@link #findHeads} has looked. */
        volatile float[] at;
        /** Letters of text in it, known with {@link #at}. */
        volatile int length = 1;
    }

    /** Current theme colours with the warm tint applied (bg, text, secondary, link, rule, codebg, popup). */
    String[] theme() {
        String[] t = THEMES[st.theme()].clone();
        float w = st.prefs.getInt("warm", 0) / 100f;
        if (w > 0) for (int i : new int[]{0, 1, 2, 6}) t[i] = Ui.hex(warm(Color.parseColor(t[i]), w));
        return t;
    }

    /** Pull blue (and a little green) out of a colour: the "night light" look, keeping blacks black. */
    static int warm(int c, float w) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        g = (int) (g * (1 - 0.10f * w));
        b = (int) (b * (1 - 0.42f * w));
        r = Math.min(255, (int) (r + (255 - r) * 0.04f * w));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    Store st;
    Store.Book book;
    Epub epub;
    Docs.Handle epubFile;
    final List<Section> sections = new ArrayList<>();
    final List<Epub.Toc> toc = new ArrayList<>();
    long[] cum;
    long total = 1;
    boolean isDoc;      // generated html (md / txt / office)
    boolean note;       // "document" settings group: markdown and office files
    boolean md;         // markdown (folding headings)
    boolean office, sheet, deck;
    Docs.Handle offFile;
    java.util.zip.ZipFile offZip;
    View loading;
    /** Set while a PDF is read as text; book is then its stand-in. */
    FlowBook flow;
    boolean asText;

    int section = 0;
    float secFrac = 0, secEnd = 0;
    int page, pages;
    /** The entry of the open file the reader is in, as the page tells it: -1 before the first one. And the last page of it. */
    int head, headEnd = -1;
    /** When the chapter now loading was asked for; 0 once it shows. */
    long turningAt;
    volatile String paramsJson = "{}";
    String cssTemplate, js;

    FrameLayout root;
    WebView web;
    LinearLayout topBar, bottomBar;
    View footFade;
    TextView footLeft, footRight, barTitle, barChapter, barPct;
    Slider slider;
    View bookmarkBtn;
    boolean barsShown;
    int cutTop, cutLeft, cutRight, sysTop, sysBottom;
    final Handler h = new Handler(Looper.getMainLooper());
    /** Not once the book is being left: that saved the place already, and it may be open again by now. */
    final Runnable saveLater = new Runnable() { public void run() { if (!isFinishing() && !isDestroyed() && keepPos()) st.savePlace(flow != null ? flow.real : book); } };
    // search
    String lastQuery = "";
    final List<TextIndex.Hit> hits = new ArrayList<>();
    int hitIdx = -1, searchSeq;
    final Map<Integer, String[]> textCache = new HashMap<>();
    /** For each section in textCache, where a new line starts without a space in the file. */
    final Map<Integer, int[]> breakCache = new HashMap<>();
    LinearLayout hitPill;
    TextView hitText;
    // jump targets consumed by the next openSection
    JSONObject pendingFind;
    int pendingOffset = -1;
    String pendingHl;
    // clock / battery in the footer
    android.content.BroadcastReceiver tick;
    Object imageBack;
    Awake awake;
    FrameLayout imageOverlay;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.init(this);
        Ui.edgeToEdge(this);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        st = Store.get(this);
        awake = new Awake(this, st);
        applyRotation(this, st);
        book = st.byId(getIntent().getStringExtra("id"));
        if (book != null) { OPEN_ID = book.id; opener = ++openers; }
        if (book == null) { finish(); return; }
        md = book.isNote();
        office = Office.is(book.fmt);
        sheet = "xlsx".equals(book.fmt);
        deck = "pptx".equals(book.fmt);
        note = md || office;
        asText = "pdf".equals(book.fmt);
        try {
            cssTemplate = asset("reader.css");
            js = asset("folio.js");
            if (!office && !asText) loadBook();
        } catch (Throwable e) {
            e.printStackTrace();
            // the system's own message: one drawn in this screen would close with it
            Ui.toast(getApplicationContext(), book.linked() ? "Couldn't open this file — it may have been moved or deleted" : "Couldn't open this file");
            if (epub != null) epub.close();
            if (epubFile != null) epubFile.close();
            finish();
            return;
        }
        buildUi();
        if (office) loadOffice();
        else if (asText) loadText();
        else { opened(); restorePosition(); }
    }

    /** The book did open: it is now the one to continue reading. */
    void opened() {
        if (!st.prefs.contains("tap_told")) {
            boolean first = true;
            synchronized (st) { for (Store.Book b : st.books) if (b != book && b.opened > 0 || b.progress > 0.001f) first = false; }
            st.put("tap_told", true);
            if (first) h.postDelayed(new Runnable() { public void run() {
                if (isFinishing() || isDestroyed() || barsShown) return;
                int t = st.prefs.getInt("tapmode", 0);
                Ui.toast(ReaderActivity.this, !paged() || sheet || t != 0 ? "Tap the middle of the page for the menu" : "Tap the middle for the menu, the right edge for the next page, the left edge to go back");
            } }, 1200);
        }
        book.opened = System.currentTimeMillis();
        st.save();
    }

    /** Word / Excel / PowerPoint are converted off the main thread; a spinner shows meanwhile. */
    void loadOffice() {
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        loading = pb;
        root.addView(pb, new FrameLayout.LayoutParams(Ui.dp(40), Ui.dp(40), Gravity.CENTER));
        final Store.Book b = book;
        new Thread(new Runnable() { public void run() {
            Docs.Handle hd = null;
            java.util.zip.ZipFile zf = null;
            try {
                hd = Docs.file(ReaderActivity.this, b);
                zf = new java.util.zip.ZipFile(hd.file);
                final Office.Doc d = Office.convert(zf, b.fmt);
                final Docs.Handle fh = hd;
                final java.util.zip.ZipFile fz = zf;
                h.post(new Runnable() { public void run() {
                    if (isFinishing() || isDestroyed()) { closeQuietly(fz, fh); return; }
                    offFile = fh;
                    offZip = fz;
                    applyOffice(d);
                    if (loading != null) { root.removeView(loading); loading = null; }
                    opened();
                    restorePosition();
                } });
            } catch (final Throwable e) {
                e.printStackTrace();
                closeQuietly(zf, hd);
                h.post(new Runnable() { public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    Ui.toast(getApplicationContext(), e instanceof java.util.zip.ZipException || e instanceof java.io.FileNotFoundException
                            ? "Couldn't open this file — it may be damaged or password-protected" : "Couldn't open this file");
                    finish();
                } });
            }
        } }).start();
    }

    /** The wait while a PDF's words are taken out; its text is still empty. */
    TextView waitForText() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        c.addView(pb, new LinearLayout.LayoutParams(Ui.dp(40), Ui.dp(40)));
        TextView t = Ui.text(this, "", 14.5f, Color.parseColor(theme()[2]), Ui.REG);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(32), Ui.dp(18), Ui.dp(32), 0);
        c.addView(t, new LinearLayout.LayoutParams(-1, -2));
        loading = c;
        root.addView(c, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        return t;
    }

    /** A PDF's words are taken out off the main thread; the first time that takes a moment for a long one, so it says how far it is. */
    void loadText() {
        final TextView t = waitForText();
        final Store.Book b = book;
        new Thread(new Runnable() { public void run() {
            try {
                final long began = SystemClock.elapsedRealtime();
                final FlowBook f = FlowBook.open(ReaderActivity.this, st, b, new PdfFlow.Progress() {
                    int said = -1;
                    public boolean at(float x) {
                        final int pct = Math.round(x * 100);
                        if (pct != said && SystemClock.elapsedRealtime() - began > 400) {
                            said = pct;
                            h.post(new Runnable() { public void run() { Ui.setTextSteady(t, "Turning the pages into text  ·  " + pct + "%"); } });
                        }
                        return !isFinishing() && !isDestroyed();
                    }
                });
                h.post(new Runnable() { public void run() {
                    if (isFinishing() || isDestroyed()) { f.close(); return; }
                    flow = f;
                    f.take();
                    book = f.shown;
                    st.before = give;
                    pace = new Pace(st.prefs.getString("pace_" + book.id, ""));
                    applyText(f.flow);
                    root.removeView(loading);
                    loading = null;
                    opened();
                    int[] at = f.start();
                    f.seenSec = at[0]; f.seenAt = at[1];
                    if (f.bare < 0) pendingOffset = at[1];
                    atTop = true;
                    Object[] top = f.kept ? null : f.top(f.real.pos);
                    if (top != null) { pendingOffset = -1; f.seenSec = (Integer) top[0]; openSection(f.seenSec, 0, (String) top[1]); }
                    else openSection(at[0], Math.max(0, f.bare), null);
                } });
            } catch (final Throwable e) {
                if (!(e instanceof FlowBook.No) && !(e instanceof PdfFlow.Stopped)) e.printStackTrace();
                h.post(new Runnable() { public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    Ui.toast(getApplicationContext(), e instanceof FlowBook.No ? e.getMessage() : e instanceof java.io.FileNotFoundException ? "Couldn't open this PDF — it may have been moved or deleted" : "This PDF can't be read as text");
                    asPages();
                } });
            }
        } }).start();
    }

    final Runnable give = new Runnable() { public void run() { if (flow != null) flow.give(); } };

    void applyText(PdfFlow f) {
        isDoc = true;
        for (int i = 0; i < f.sections.size(); i++) {
            Section s = new Section();
            s.html = f.sections.get(i).html;
            // counted in pages of the PDF, so that the percent here is the one the pages show
            float[] a = f.onPage(i, 0), z = i + 1 < f.sections.size() ? f.onPage(i + 1, 0) : new float[]{f.w.length, 0};
            s.size = Math.max(1, Math.round(((z[0] - a[0]) + (z[1] / f.h[Math.min(f.w.length - 1, (int) z[0])]) - a[1] / f.h[(int) a[0]]) * 1000));
            s.cls = "folio-doc folio-flow" + (f.indented ? " fl-novel" : "");
            s.path = "__doc/" + i + ".html";
            sections.add(s);
        }
        for (PdfFlow.Toc x : f.toc) {
            Epub.Toc t = new Epub.Toc();
            t.title = x.title; t.frag = x.frag; t.depth = x.depth; t.spine = x.sec;
            t.path = "__doc/" + x.sec + ".html";
            toc.add(t);
        }
        indexSections();
    }

    /** Back to the pages of the PDF, at the same place. */
    void asPages() {
        savePos();
        FlowBook.set(st, flow != null ? flow.real : book, false);
        startActivity(new Intent(this, PdfActivity.class).putExtra("id", flow != null ? flow.real.id : book.id));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    static void closeQuietly(java.util.zip.ZipFile z, Docs.Handle hd) {
        try { if (z != null) z.close(); } catch (Exception ignored) {}
        if (hd != null) hd.close();
    }

    void applyOffice(Office.Doc d) {
        isDoc = true;
        for (int i = 0; i < d.sections.size(); i++) {
            Office.Section os = d.sections.get(i);
            Section s = new Section();
            s.html = os.html;
            s.size = os.size;
            s.cls = os.cls;
            s.path = "__doc/" + i + ".html";
            sections.add(s);
        }
        for (Office.Toc ot : d.toc) {
            Epub.Toc t = new Epub.Toc();
            t.title = ot.title; t.frag = ot.frag; t.depth = ot.depth; t.spine = ot.sec;
            t.path = "__doc/" + ot.sec + ".html";
            toc.add(t);
        }
        indexSections();
    }

    String asset(String n) throws IOException {
        try (InputStream in = getAssets().open(n)) { return new String(Store.readAll(in), StandardCharsets.UTF_8); }
    }

    // ---------------- content ----------------
    void loadBook() throws Exception {
        if (book.fmt.equals("epub")) {
            epubFile = Docs.file(this, book);
            epub = new Epub(epubFile.file);
            for (Epub.Chapter c : epub.spine) {
                Section s = new Section(); s.path = c.path; s.size = c.size;
                sections.add(s);
            }
            toc.addAll(epub.toc);
        } else {
            isDoc = true;
            String text;
            try (InputStream in = Docs.stream(this, book)) { text = Store.readText(in); }
            if (book.fmt.equals("md")) {
                List<String> out = new ArrayList<>();
                Md m = Md.parse(text, out);
                Section s = new Section();
                s.html = out.get(0);
                s.size = Math.max(1, text.length());
                s.path = "__doc/0.html";
                sections.add(s);
                for (Md.Heading hd : m.headings) {
                    if (hd.level > 3) continue;
                    Epub.Toc t = new Epub.Toc();
                    t.title = hd.text; t.frag = hd.id; t.depth = hd.level - 1; t.spine = 0; t.path = s.path;
                    toc.add(t);
                }
                int minDepth = 9;
                for (Epub.Toc t : toc) minDepth = Math.min(minDepth, t.depth);
                for (Epub.Toc t : toc) t.depth -= minDepth;
            } else {
                splitText(text);
            }
        }
        if (sections.isEmpty()) throw new IOException("empty");
        indexSections();
    }

    /** Running sizes for progress, and a title for every section. */
    void indexSections() {
        cum = new long[sections.size() + 1];
        for (int i = 0; i < sections.size(); i++) cum[i + 1] = cum[i] + sections.get(i).size;
        total = Math.max(1, cum[sections.size()]);
        // title per section from TOC: the first entry pointing into it, or else the last one before it
        for (int i = 0; i < toc.size(); i++) {
            int sp = toc.get(i).spine;
            if (sp < 0 || sp >= sections.size()) continue;
            Section s = sections.get(sp);
            s.entries = Arrays.copyOf(s.entries, s.entries.length + 1);
            s.entries[s.entries.length - 1] = i;
        }
        String last = null;
        for (Section s : sections) {
            int n = s.entries.length;
            // a part and its first chapter often lead to the same spot: the chapter's name says more
            s.title = n == 0 ? last : toc.get(s.entries[split(s) ? 0 : n - 1]).title;
            if (n > 0) last = toc.get(s.entries[n - 1]).title;
        }
    }

    /** Is there more than one place in this file that the contents point at, or one that isn't its start? */
    boolean split(Section s) {
        if (deck || sheet) return false;
        for (int e : s.entries) if (toc.get(e).frag != null && !toc.get(e).frag.isEmpty()) return true;
        return false;
    }

    /** The contents entry the reader is in, or -1. */
    int entryNow() {
        Section s = sections.get(section);
        if (!split(s)) return s.entries.length > 0 ? s.entries[s.entries.length - 1] : entryBefore(section);
        return head >= 0 && head < s.entries.length ? s.entries[head] : entryBefore(section);
    }

    /** The last entry of the files before this one, or -1. */
    int entryBefore(int sec) {
        for (int i = Math.min(sec, sections.size()) - 1; i >= 0; i--) { int[] e = sections.get(i).entries; if (e.length > 0) return e[e.length - 1]; }
        return -1;
    }

    /** The chapter at a place in a file (0 to 1), or null when there is none. */
    String titleAt(int sec, float f) {
        Section s = sections.get(sec);
        float[] at = s.at;
        if (!split(s) || at == null) return s.title;
        int best = -1;
        for (int i = 0; i < at.length; i++) if (at[i] >= 0 && at[i] <= f + 1e-6f && (best < 0 || at[i] >= at[best])) best = i;
        int e = best >= 0 ? s.entries[best] : entryBefore(sec);
        return e >= 0 ? toc.get(e).title : s.title;
    }

    /** Which entry the page about to open belongs to, until it tells itself. */
    int guessHead(int idx, float frac, String anchor) {
        int[] e = sections.get(idx).entries;
        for (int i = 0; anchor != null && i < e.length; i++) if (anchor.equals(toc.get(e[i]).frag)) return i;
        if (frac >= 1f) return e.length - 1;
        if (frac > 0 && book.where != null) for (int i = 0; i < e.length; i++) if (book.where.equals(toc.get(e[i]).title)) return i;
        return 0;
    }

    boolean headsAsked;
    /** Redraws the list that shows where chapters start, once that is known. */
    Runnable headsFound;

    /** Finds out in the background where the chapters start in files that hold several. */
    void findHeads() {
        if (headsAsked) return;
        headsAsked = true;
        final List<Integer> todo = new ArrayList<>();
        for (int i = 0; i < sections.size(); i++) if (sections.get(i).entries.length > 1 && split(sections.get(i))) todo.add(i);
        if (todo.isEmpty()) return;
        Thread t = new Thread(new Runnable() { public void run() {
            for (int i : todo) {
                if (isDestroyed()) return;
                Section s = sections.get(i);
                try {
                    List<String> ids = new ArrayList<>();
                    for (int e : s.entries) { String g = toc.get(e).frag; ids.add(g == null ? "" : g); }
                    String html = sectionHtml(s);
                    int[] at = TextIndex.anchors(html, ids);
                    boolean coded = false;      // a contents list may write them with % codes
                    for (int k = 0; k < at.length; k++) if (at[k] < 0 && ids.get(k).indexOf('%') >= 0) { ids.set(k, Uri.decode(ids.get(k))); coded = true; }
                    if (coded) at = TextIndex.anchors(html, ids);
                    s.length = Math.max(1, TextIndex.ofHtml(html).length());
                    float[] f = new float[at.length];
                    for (int k = 0; k < f.length; k++) f[k] = at[k] < 0 ? -1 : at[k] / (float) s.length;
                    s.at = f;
                } catch (Exception ignored) {}
            }
            h.post(new Runnable() { public void run() { if (headsFound != null) headsFound.run(); } });
        } });
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    void splitText(String text) {
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] paras = text.split("\n\\s*\n");
        int width = TextHead.width(text);       // lines cut at a fixed width are joined again
        boolean oldWrapped = TextHead.oldWrapped(text);
        boolean caps = TextHead.byCapitals(text);
        StringBuilder cur = new StringBuilder();
        int idCount = 0, cutCount = 0, was = 0;       // was: how long the part would be with the headings of 3.2.1 and the line breaks of 3.2.2
        for (String p : paras) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            boolean cut = t.length() < 80 && TextHead.CUT.matcher(t).matches();
            if (cut) {
                if (was > 60000) { flushText(cur); was = 0; }
                was += Md.esc(t).length() + 17 + String.valueOf(cutCount++).length();
            }
            if (cut && TextHead.HEAD.matcher(t).matches() || TextHead.titled(t) || caps && TextHead.capitals(t)) {
                // the letters stay the same whether it is a heading or not: highlights count them
                textHead(cur, "c" + (idCount++), t, Md.esc(TextHead.flow(t, width)).replace("\n", "<br>"));
                cur.append('\n');
                if (cut) continue;
            } else if (width == 0 && t.indexOf('\n') > 0) idCount = textLines(cur, t, idCount, caps);
            else cur.append("<p>").append(Md.esc(TextHead.flow(t, width)).replace("\n", "<br>")).append("</p>\n");
            if (cut) continue;
            String body = Md.esc(t);
            was += (oldWrapped ? body.replaceAll("\\s*\n\\s*", " ") : body.replace("\n", "<br>")).length() + 8;
            if (was > 120000) { flushText(cur); was = 0; }
        }
        if (cur.length() > 0 || sections.isEmpty()) flushText(cur);
    }

    /** Starts a chapter in a plain text book, on the page and in the contents. */
    void textHead(StringBuilder cur, String id, String name, String html) {
        cur.append("<h2 id=\"").append(id).append("\">").append(html).append("</h2>");
        Epub.Toc tc = new Epub.Toc();
        String t = name.replaceAll("\\s+", " ").trim();
        tc.title = t.length() > 80 ? t.substring(0, 80) : t; tc.frag = id; tc.spine = sections.size();
        tc.path = "__doc/" + sections.size() + ".html";
        toc.add(tc);
    }

    /** Text whose lines are the writer's own, without empty lines between them: a line that names a chapter starts one. Nothing is added between the lines, so highlights stay where they were. */
    int textLines(StringBuilder cur, String t, int ids, boolean caps) {
        boolean open = false;
        for (String l : t.split("\n")) {
            String x = l.trim();
            if (x.length() < 80 && (TextHead.HEAD.matcher(x).matches() || caps && TextHead.capitals(x))) {
                if (open) cur.append("</p>");
                open = false;
                textHead(cur, "c" + (ids++), x, Md.esc(l));
            } else {
                cur.append(open ? "<br>" : "<p>").append(Md.esc(l));
                open = true;
            }
        }
        if (open) cur.append("</p>");
        cur.append('\n');
        return ids;
    }

    void flushText(StringBuilder cur) {
        Section s = new Section();
        s.html = cur.toString();
        s.size = Math.max(1, cur.length());
        s.path = "__doc/" + sections.size() + ".html";
        sections.add(s);
        cur.setLength(0);
    }

    String docHtml(Section s) {
        String cls = s.cls != null ? s.cls : md ? "folio-doc" : "folio-doc folio-txt";
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1,user-scalable=no\">"
                + "<script src=\"" + BASE + "__folio.js\"></script></head><body class=\"" + cls + "\">" + s.html + "</body></html>";
    }

    static final Pattern SELF_CLOSE = Pattern.compile("<(a|div|span|p|title|script|iframe|td|th|i|b|u|s|em|strong|h[1-6]|section|article|li|ul|ol|style|textarea|video|audio|object|canvas|table|tr|tbody|thead|sup|sub|small|label|aside|nav|header|footer|figure|figcaption|blockquote|pre|code|dt|dd|dl|cite|q|abbr|font|center|big|tt|strike|del|ins|mark|kbd|samp|var|dfn|acronym|address|main|caption|time|bdo|bdi|ruby|rb|rt|rtc|rp|form|fieldset|legend|button|select|details|summary|noscript|tfoot|colgroup|map)(\\s[^<>]*?)?\\s*/>", Pattern.CASE_INSENSITIVE);
    /** XHTML may write a line break as a pair, which a browser would take for two. */
    static final Pattern BR_PAIR = Pattern.compile("<br(\\s[^<>]*)?>\\s*</br\\s*>", Pattern.CASE_INSENSITIVE);
    static final Pattern HEAD_END = Pattern.compile("</head\\s*>", Pattern.CASE_INSENSITIVE);
    static final Pattern HTML_START = Pattern.compile("<html[^>]*>", Pattern.CASE_INSENSITIVE);

    String chapterHtml(String path) throws IOException {
        String s;
        try (InputStream in = epub.entry(path)) { s = Store.readText(in); }
        s = s.replaceFirst("^\\s*<\\?xml[^>]*\\?>", "");
        s = SELF_CLOSE.matcher(s).replaceAll("<$1$2></$1>");
        s = BR_PAIR.matcher(s).replaceAll("<br$1>");
        s = BookCss.html(s);
        String inject = "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,user-scalable=no\"><script src=\"" + BASE + "__folio.js\"></script>";
        Matcher m = HEAD_END.matcher(s);
        if (m.find()) return s.substring(0, m.start()) + inject + s.substring(m.start());
        m = HTML_START.matcher(s);
        if (m.find()) return s.substring(0, m.end()) + "<head>" + inject + "</head>" + s.substring(m.end());
        return "<head>" + inject + "</head>" + s;
    }

    static String mime(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".jpg") || p.endsWith(".jpeg")) return "image/jpeg";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".gif")) return "image/gif";
        if (p.endsWith(".webp")) return "image/webp";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".ttf")) return "font/ttf";
        if (p.endsWith(".otf")) return "font/otf";
        if (p.endsWith(".woff")) return "font/woff";
        if (p.endsWith(".woff2")) return "font/woff2";
        if (p.endsWith(".js")) return "application/javascript";
        if (p.endsWith(".mp3")) return "audio/mpeg";
        if (p.endsWith(".m4a") || p.endsWith(".aac")) return "audio/mp4";
        if (p.endsWith(".ogg") || p.endsWith(".oga") || p.endsWith(".opus")) return "audio/ogg";
        if (p.endsWith(".mp4") || p.endsWith(".m4v")) return "video/mp4";
        if (p.endsWith(".webm")) return "video/webm";
        if (p.endsWith(".xhtml") || p.endsWith(".html") || p.endsWith(".htm") || p.endsWith(".xml")) return "text/html";
        return "application/octet-stream";
    }

    WebResourceResponse serve(String path, boolean mainFrame) {
        try {
            if (path.equals("__folio.js")) return resp("application/javascript", js.getBytes(StandardCharsets.UTF_8));
            if (path.startsWith("__doc/")) {
                int i = Integer.parseInt(path.substring(6, path.indexOf('.')));
                return resp("text/html", docHtml(sections.get(i)).getBytes(StandardCharsets.UTF_8));
            }
            if (path.startsWith("__z/")) return offZip == null ? resp("text/plain", new byte[0], 404) : resp(mime(path), Ooxml.bytes(offZip, path.substring(4)));
            if (path.startsWith("__pdf/")) return flow == null ? resp("text/plain", new byte[0], 404) : resp(mime(path), flow.picture(path.substring(6), getResources().getDisplayMetrics().widthPixels));
            if (epub == null) return resp("text/plain", new byte[0], 404);
            String m = mime(path);
            if (mainFrame && m.startsWith("image/") && !m.equals("image/svg+xml")) {
                // a picture that is a page of its own
                Section s = new Section();
                s.cls = "";
                s.html = "<p><img alt=\"\" src=\"" + BASE + Uri.encode(path, "/") + "\"></p>";
                return resp("text/html", docHtml(s).getBytes(StandardCharsets.UTF_8));
            }
            if (mainFrame || (m.equals("text/html") && epub.spineIndexOf(path) >= 0))
                return resp("text/html", chapterHtml(path).getBytes(StandardCharsets.UTF_8));
            byte[] data;
            try (InputStream in = epub.entry(path)) { data = Store.readAll(in); }
            if (m.equals("text/css")) {
                // read byte for byte, so that a style sheet in any encoding comes out as it went in
                String css = new String(data, StandardCharsets.ISO_8859_1), calm = BookCss.css(css);
                if (!calm.equals(css)) data = calm.getBytes(StandardCharsets.ISO_8859_1);
            }
            return resp(m, data);
        } catch (Exception e) {
            if (!mainFrame) return resp("text/plain", new byte[0], 404);
            // a chapter that is missing or can't be read says so; an empty page would never show, nor answer a tap
            Section s = new Section();
            s.cls = "folio-doc";
            s.html = "<p class=\"empty-doc\">This part of the book can't be read.</p>";
            return resp("text/html", docHtml(s).getBytes(StandardCharsets.UTF_8));
        }
    }

    static WebResourceResponse resp(String mime, byte[] data) { return resp(mime, data, 200); }

    static WebResourceResponse resp(String mime, byte[] data, int code) {
        Map<String, String> hd = new HashMap<>();
        hd.put("Cache-Control", "no-store");
        hd.put("Access-Control-Allow-Origin", "*");
        return new WebResourceResponse(mime, "utf-8", code, code == 200 ? "OK" : "Not Found", hd, new ByteArrayInputStream(data));
    }

    // ---------------- css ----------------
    int fontIdx() { return deck ? 2 : st.prefs.getInt(note ? "font_note" : "font_book", note ? 1 : 0); }
    boolean paged() { return !sheet && !deck && st.paged(note); }
    int topPad() { return Math.round(Math.max(cutTop, sysTop) / Ui.density) + 30; }
    int bottomPad() { return 48; }

    String css() {
        String[] t = theme();
        // the accent is nearly white: light pages use their own deep teal for links, selected text and search hits
        String link = st.theme() >= 2 ? t[3] : Ui.hex(Ui.readableOnDark(Ui.ACCENT));
        String acc = Ui.rgb(st.theme() >= 2 ? Color.parseColor(t[3]) : Ui.ACCENT);
        int m = MARGINS[st.margin()] + Math.round(Math.max(cutLeft, cutRight) / Ui.density);
        String family = FONTS[fontIdx()];
        String fontRule = family == null ? "" : "font-family: " + family + " !important;";
        String lh = String.valueOf(LINE[Math.min(2, Math.max(0, lineIdx()))] / 10f);
        return cssTemplate
                .replace("{BG}", t[0]).replace("{TEXT}", t[1]).replace("{TEXT2}", t[2]).replace("{LINK}", link).replace("{ACC}", acc)
                .replace("{RULE}", t[4]).replace("{CODEBG}", t[5])
                .replace("{CALLOUTBG}", t[5]).replace("{CALLOUTBORDER}", t[4])
                // a search result: dark letters on the bright accent on dark pages, a teal wash on light ones
                .replace("{HITA}", st.theme() >= 2 ? "0.32" : "0.9").replace("{HITTEXT}", st.theme() >= 2 ? "inherit" : Ui.hex(Ui.INK))
                .replace("{HLA}", st.theme() >= 2 ? "0.42" : "0.30").replace("{POPBG}", t[6]).replace("{POPBOTTOM}", "18")
                .replace("{IMGFILTER}", st.prefs.getInt("warm", 0) > 0 ? "sepia(" + (st.prefs.getInt("warm", 0) * 0.004f) + ")" : "none")
                .replace("{INKFILTER}", st.theme() >= 2 ? (st.prefs.getInt("warm", 0) > 0 ? "sepia(" + (st.prefs.getInt("warm", 0) * 0.004f) + ")" : "none") : "invert(0.86) hue-rotate(180deg)")
                .replace("{SIZE}", String.valueOf(st.fontSize())).replace("{LH}", lh)
                .replace("{BODYFONT}", fontRule).replace("{FONT}", fontRule).replace("{HFONT}", fontRule).replace("{DOCFONT}", "")
                .replace("{JUSTIFY}", st.justify() ? "text-align: justify !important; hyphens: auto; -webkit-hyphens: auto;" : "")
                .replace("{CD}", st.theme() >= 2 ? "rgb(var(--c))" : "inherit").replace("{CL}", st.theme() >= 2 ? "inherit" : "rgb(var(--c))")
                // the coloured callout titles are dark enough to read on the light pages
                .replace("{COWARN}", st.theme() >= 2 ? "#855200" : "#F5B94A").replace("{COSTOP}", st.theme() >= 2 ? "#B3261E" : "#FF6B7A")
                .replace("{COGOOD}", st.theme() >= 2 ? "#14693A" : "#4FE3A2").replace("{COSAID}", st.theme() >= 2 ? "#5F3FC0" : "#A98BFF")
                .replace("{FILLA}", st.theme() >= 2 ? "0.55" : "0.28").replace("{LMIN}", st.theme() >= 2 ? "0" : "0.69").replace("{LMAX}", st.theme() >= 2 ? "0.5" : "1")
                .replace("{HEADBG}", Ui.hex(blend(Color.parseColor(t[0]), Color.parseColor(t[1]), 0.07f)))
                .replace("{CUT}", String.valueOf(Math.round(Math.max(cutLeft, cutRight) / Ui.density)))
                .replace("{T}", String.valueOf(topPad())).replace("{B}", String.valueOf(bottomPad()))
                .replace("{M2}", String.valueOf(m * 2)).replace("{M}", String.valueOf(m));
    }

    int lineIdx() { return st.prefs.getInt("lhi", 1); }

    static int blend(int a, int b, float t) {
        int r = Math.round(Color.red(a) * (1 - t) + Color.red(b) * t), g = Math.round(Color.green(a) * (1 - t) + Color.green(b) * t);
        int bl = Math.round(Color.blue(a) * (1 - t) + Color.blue(b) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    /** How long the rest takes, learned from this book's own pages. */
    Pace pace = new Pace("");
    /** What the footer adds: 0 nothing, 1 the time left in the chapter, 2 in the book. */
    int footTime() { return st.prefs.getInt("foottime", 0); }

    /** "12 min", or null while it can't be told. */
    String timeLeft(boolean ofBook) {
        if (cum == null || sections.isEmpty() || deck || sheet) return null;
        double at = cum[section] + secFrac * sections.get(section).size, end = total;
        if (!ofBook) {
            int last = section;
            if (paged() && pages > 0) {
                Section s = sections.get(section);
                if (headEnd >= 0 && headEnd < pages - 1 && split(s)) end = cum[section] + (headEnd + 1) / (double) pages * s.size;
                else end = -1;
            } else end = -1;
            if (end < 0) {
                while (last + 1 < sections.size() && entryNow() >= 0 && sections.get(last + 1).entries.length == 0 && samePart(sections.get(section).path, sections.get(last + 1).path)) last++;
                end = cum[last + 1];
            }
        }
        int m = pace.minutes(Math.max(0, end - at));
        return m < 0 ? null : Pace.say(m);
    }

    void learnPace() {
        if (cum == null || deck || sheet || Sheet.current != null) { pace.stop(); return; }
        long size = sections.get(section).size;
        double seenNow = (paged() && pages > 0 ? 1.0 / pages : Math.max(0, secEnd - secFrac)) * size;
        pace.at(cum[section] + secFrac * size, seenNow, SystemClock.elapsedRealtime());
    }

    // ---------------- ui ----------------
    void buildUi() {
        pace = new Pace(st.prefs.getString("pace_" + book.id, ""));
        root = new FrameLayout(this);
        int bg = Color.parseColor(theme()[0]);
        root.setBackgroundColor(bg);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(bg));
        web = new ReaderWeb();
        web.setBackgroundColor(bg);
        web.setAlpha(0f);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setSupportZoom(false);
        ws.setBuiltInZoomControls(false);
        ws.setTextZoom(100);
        ws.setMediaPlaybackRequiresUserGesture(true);
        ws.setBlockNetworkLoads(true);   // books are served in-app; Folio has no internet permission
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(new Bridge(), "Folio");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) {
                    String p = u.getPath() == null ? "" : u.getPath();
                    if (p.startsWith("/")) p = p.substring(1);
                    return serve(p, r.isForMainFrame());         // getPath() has decoded it; twice would break "100% true.html"
                }
                // never touch the network
                return resp("text/plain", new byte[0], 404);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) {
                    String p = u.getPath() == null ? "" : u.getPath();
                    if (p.startsWith("/")) p = p.substring(1);
                    int idx = -1;
                    for (int i = 0; i < sections.size(); i++) if (sections.get(i).path.equals(p)) idx = i;
                    for (int i = 0; idx < 0 && i < sections.size(); i++) if (sections.get(i).path.equalsIgnoreCase(p)) idx = i;
                    if (idx >= 0) { if (r.hasGesture()) leave(); openSection(idx, 0, u.getFragment()); }
                    return true;
                }
                String scheme = u.getScheme() == null ? "" : u.getScheme();
                // only a tap opens another app, never a page by itself
                if (r.hasGesture() && (scheme.equals("http") || scheme.equals("https") || scheme.equals("mailto"))) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, u)); }
                    catch (Exception e) { Ui.toast(ReaderActivity.this, "No app here can open this link"); }
                }
                return true;
            }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                // Android stopped the process that draws pages (usually to free memory). Without this Folio would close too.
                if (v != web) return true;
                root.removeView(web);
                web.destroy();
                if (isFinishing() || isDestroyed()) return true;
                long now = android.os.SystemClock.elapsedRealtime();
                if (lastGone > 0 && now - lastGone < 15000) {
                    Ui.toast(getApplicationContext(), "This phone couldn't show that page");
                    finish();
                } else {
                    lastGone = now;
                    recreate();     // comes back at the same place
                }
                return true;
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));

        // footer
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        footLeft = Ui.text(this, "", 11.5f, 0, Ui.REG);
        footLeft.setSingleLine(true);
        footLeft.setEllipsize(TextUtils.TruncateAt.END);
        footRight = Ui.text(this, "", 11.5f, 0, Ui.MED);
        foot.addView(footLeft, new LinearLayout.LayoutParams(0, -2, 1f));
        foot.addView(footRight);
        FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        fl.leftMargin = fl.rightMargin = footSide();
        fl.bottomMargin = Ui.dp(16);
        foot.setTag("foot");
        // while scrolling, the text runs on underneath: the page's own colour comes up behind the footer
        footFade = new View(this);
        root.addView(footFade, new FrameLayout.LayoutParams(-1, Ui.dp(32) + footRight.getLineHeight() * 2, Gravity.BOTTOM));   // solid up to the top of its words
        root.addView(foot, fl);
        applyThemeColors();

        // top: a glass back button in the left corner and the book's title in a glass pill on the right
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout back = new FrameLayout(this);
        back.setBackground(Ui.readerBar());
        ImageView bi = new ImageView(this);
        bi.setImageDrawable(new Ic(Ic.BACK, Ui.TEXT));
        back.addView(bi, new FrameLayout.LayoutParams(Ui.dp(20), Ui.dp(20), Gravity.CENTER));
        back.setContentDescription("Back");
        back.setClickable(true);
        Ui.pressable(back);
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { if ((jumps == null || !jumps.back()) && (way == null || !way.back())) finish(); } });
        topBar.addView(back, new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(44)));
        topBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        barTitle = Ui.heading(this, book.title, 15);
        barTitle.setSingleLine(true);
        barTitle.setEllipsize(TextUtils.TruncateAt.END);
        barTitle.setGravity(Gravity.CENTER);
        barTitle.setPadding(Ui.dp(18), 0, Ui.dp(18), 0);
        barTitle.setBackground(Ui.readerBar());
        barTitle.setMaxWidth(asText ? Ui.titleBetween(this) : Math.round(getResources().getDisplayMetrics().widthPixels * 0.62f));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, Ui.dp(44));
        tl.leftMargin = Ui.dp(12);
        topBar.addView(barTitle, tl);
        if (asText) topBar.addView(Ui.roundTool(this, Ic.PDF, "See the pages", new View.OnClickListener() { public void onClick(View v) { asPages(); } }));
        root.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // bottom: one glass dock with the place, the slider and the four tools
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.VERTICAL);
        dock.setBackground(Ui.readerBar());
        dock.setElevation(Ui.dp(12));
        dock.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(6));
        LinearLayout info = new LinearLayout(this);
        info.setGravity(Gravity.CENTER_VERTICAL);
        barChapter = Ui.text(this, "", 14.5f, Ui.TEXT, Ui.SEMI);
        barChapter.setSingleLine(true);
        barChapter.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(barChapter, new LinearLayout.LayoutParams(0, -2, 1f));
        barPct = Ui.text(this, "", 13, Ui.TEXT2, Ui.REG);
        barPct.setSingleLine(true);
        barPct.setPadding(Ui.dp(10), 0, 0, 0);
        info.addView(barPct);
        if (asText) GoPage.button(barPct, new Runnable() { public void run() { if (flow != null) GoPage.sheet(ReaderActivity.this, root, web, flow.numbers, toPage); } });
        info.setPadding(Ui.dp(6), 0, Ui.dp(6), 0);
        dock.addView(info);
        if (asText) GoPage.tall(barPct, dock);
        slider = new Slider();
        slider.setContentDescription("Place in book");
        dock.addView(slider, new LinearLayout.LayoutParams(-1, Ui.dp(44)));
        View line = new View(this);
        line.setBackgroundColor(Ui.DIVIDER);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(1)));
        ll.topMargin = Ui.dp(2);
        dock.addView(line, ll);
        LinearLayout tools = new LinearLayout(this);
        tools.setPadding(0, Ui.dp(4), 0, 0);
        View tocBtn = Ui.barButton(this, Ic.TOC, Ui.TEXT);
        tocBtn.setContentDescription("Contents");
        tocBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { tocSheet(0); } });
        View searchBtn = Ui.barButton(this, Ic.SEARCH, Ui.TEXT);
        searchBtn.setContentDescription("Search");
        searchBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { searchSheet(); } });
        bookmarkBtn = Ui.barButton(this, Ic.BOOKMARK, Ui.TEXT);
        bookmarkBtn.setContentDescription("Bookmark");
        bookmarkBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toggleBookmark(); } });
        View aa = Ui.barButton(this, Ic.TEXT, Ui.TEXT);
        aa.setContentDescription("Text and page");
        aa.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { settingsSheet(); } });
        for (View t : new View[]{tocBtn, searchBtn, bookmarkBtn, aa}) {
            FrameLayout cell = new FrameLayout(this);
            cell.addView(t, new FrameLayout.LayoutParams(Ui.dp(52), Ui.dp(48), Gravity.CENTER));
            tools.addView(cell, new LinearLayout.LayoutParams(0, Ui.dp(52), 1f));
        }
        dock.addView(tools);
        bottomBar.addView(dock, new LinearLayout.LayoutParams(-1, -2));
        root.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        topBar.setVisibility(View.INVISIBLE);
        bottomBar.setVisibility(View.INVISIBLE);
        setContentView(root);

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                android.graphics.Insets cut = in.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout());
                android.graphics.Insets sys = in.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars());
                boolean changed = cut.top != cutTop || cut.left != cutLeft || cut.right != cutRight;
                cutTop = cut.top; cutLeft = cut.left; cutRight = cut.right;
                sysTop = sys.top; sysBottom = sys.bottom;
                int left = Math.max(sys.left, cut.left), right = Math.max(sys.right, cut.right);    // the camera is at the side when the phone is turned
                topBar.setPadding(Ui.dp(20) + left, Math.max(sys.top, cut.top) + Ui.dp(10), Ui.dp(20) + right, Ui.dp(6));
                bottomBar.setPadding(Ui.dp(20) + left, 0, Ui.dp(20) + right, sys.bottom + Ui.dp(14));
                placeFooter();
                placeHitPill();
                if (changed && web.getUrl() != null) pushCss();
                return in;
            }
        });
        hideSystemBars();
    }

    /** When the page process last died, so a page that kills it again closes instead of going round for ever. */
    static long lastGone;

    /** The footer's side margin: the same as the text above it. */
    int footSide() { return Ui.dp(MARGINS[st.margin()]) + Math.max(cutLeft, cutRight); }

    void placeFooter() {
        View foot = root.findViewWithTag("foot");
        if (foot == null) return;
        FrameLayout.LayoutParams fl = (FrameLayout.LayoutParams) foot.getLayoutParams();
        if (fl.leftMargin == footSide()) return;
        fl.leftMargin = fl.rightMargin = footSide();
        foot.setLayoutParams(fl);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration cf) {
        super.onConfigurationChanged(cf);
        if (barTitle != null) barTitle.setMaxWidth(asText ? Ui.titleBetween(this) : Math.round(getResources().getDisplayMetrics().widthPixels * 0.62f));
        if (root != null) root.requestApplyInsets();
    }

    /** What the bottom of the page is taken up by: the dock while it is shown, and the search pill when it sits there. */
    @Override public int floor() {
        int f = barsShown && bottomBar != null ? bottomBar.getHeight() : 0;
        if (hitPill != null && hitLow && hitPill.getHeight() > 0) f = Math.max(f, root.getHeight() - hitPill.getTop());
        return f;
    }

    @Override public void onBackPressed() {
        if (Sheet.dismissCurrent()) return;
        if (imageOverlay != null) { closeImage(); return; }
        if (jumps != null && jumps.back()) return;
        if (way != null && way.back()) return;
        super.onBackPressed();
    }

    /** WebView whose text-selection menu gets Highlight, Note and Look up. */
    class ReaderWeb extends WebView {
        ReaderWeb() { super(ReaderActivity.this); }
        @Override public ActionMode startActionMode(ActionMode.Callback cb, int type) { return super.startActionMode(new SelMenu(cb), type); }
        @Override public ActionMode startActionMode(ActionMode.Callback cb) { return super.startActionMode(new SelMenu(cb)); }
    }

    static final int M_HL = 0x7f0f01, M_NOTE = 0x7f0f02, M_LOOK = 0x7f0f03, M_FIND = 0x7f0f04;

    class SelMenu extends ActionMode.Callback2 {
        final ActionMode.Callback base;
        SelMenu(ActionMode.Callback b) { base = b; }
        @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            boolean r = base.onCreateActionMode(mode, menu);
            menu.add(Menu.NONE, M_HL, 0, "Highlight");
            menu.add(Menu.NONE, M_NOTE, 1, "Note");
            menu.add(Menu.NONE, M_LOOK, 2, "Look up");
            menu.add(Menu.NONE, M_FIND, 3, note ? "Find in document" : "Find in book");
            return r;
        }
        @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) { return base.onPrepareActionMode(mode, menu); }
        @Override public boolean onActionItemClicked(final ActionMode mode, MenuItem item) {
            final int id = item.getItemId();
            if (id != M_HL && id != M_NOTE && id != M_LOOK && id != M_FIND) return base.onActionItemClicked(mode, item);
            web.evaluateJavascript("window.F&&F.selInfo()", new ValueCallback<String>() { public void onReceiveValue(String v) {
                mode.finish();
                js("F.clearSel()");
                JSONObject info = parseJsJson(v);
                if (info == null) return;
                if (id == M_LOOK) { Marks.lookUp(ReaderActivity.this, info.optString("text")); return; }
                if (id == M_FIND) { searchSheet(Marks.findable(info.optString("text"))); return; }
                Store.Highlight hl = addHighlight(info, Marks.color(st));
                if (id == M_NOTE) highlightSheet(hl, true);
            } });
            return true;
        }
        @Override public void onDestroyActionMode(ActionMode mode) { base.onDestroyActionMode(mode); }
        @Override public void onGetContentRect(ActionMode mode, View view, Rect outRect) {
            if (base instanceof ActionMode.Callback2) ((ActionMode.Callback2) base).onGetContentRect(mode, view, outRect);
            else super.onGetContentRect(mode, view, outRect);
        }
    }

    /** evaluateJavascript returns the JS value JSON-encoded; F.selInfo returns a JSON string, so decode twice. */
    static JSONObject parseJsJson(String v) {
        try {
            Object o = new org.json.JSONTokener(v).nextValue();
            if (o instanceof String) return new JSONObject((String) o);
            if (o instanceof JSONObject) return (JSONObject) o;
        } catch (Exception ignored) {}
        return null;
    }

    void applyThemeColors() {
        String[] t = theme();
        int sec = Color.parseColor(t[2]);
        footLeft.setTextColor(sec);
        footRight.setTextColor(sec);
        int bg = Color.parseColor(t[0]);
        root.setBackgroundColor(bg);
        web.setBackgroundColor(bg);
        footFade.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{bg, bg, bg, Ui.alpha(bg, 0xB0), Ui.alpha(bg, 0)}));
        footFade.setVisibility(paged() ? View.GONE : View.VISIBLE);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(bg));
        boolean light = st.theme() >= 2;
        WindowInsetsController ic = Ui.insets(this);
        if (ic != null) {
            int flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            ic.setSystemBarsAppearance(light && !barsShown ? flags : 0, flags);
        }
    }

    void hideSystemBars() {
        WindowInsetsController ic = Ui.insets(this);
        if (ic == null) return;
        ic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        ic.hide(WindowInsets.Type.systemBars());
    }

    void toggleBars() {
        barsShown = !barsShown;
        WindowInsetsController ic = Ui.insets(this);
        if (barsShown) {
            findHeads();
            if (ic != null) ic.show(WindowInsets.Type.systemBars());
            updateBars();
            show(topBar, -1);
            show(bottomBar, 1);
        } else {
            hideSystemBars();
            hide(topBar, -1);
            hide(bottomBar, 1);
        }
        applyThemeColors();
        View foot = root.findViewWithTag("foot");
        foot.animate().alpha(barsShown ? 0 : 1).setDuration(180).start();
        placeHitPill();
    }

    void show(final View v, int dir) {
        v.setVisibility(View.VISIBLE);
        v.setAlpha(0);
        v.setTranslationY(dir * Ui.dp(24));
        v.animate().alpha(1).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).withEndAction(null).start();
    }

    void hide(final View v, int dir) {
        v.animate().alpha(0).translationY(dir * Ui.dp(24)).setDuration(Ui.SLIDE / 2 + 100).setInterpolator(Ui.floaty())
                .withEndAction(new Runnable() { public void run() { v.setVisibility(View.INVISIBLE); } }).start();
    }

    /** Title of the slide in view (decks), else the section's title. */
    String placeTitle() {
        Section s = sections.get(section);
        if (deck && pages > 0 && page < toc.size()) return toc.get(page).title.replaceFirst("^\\d+\\.\\s+", "");
        if (!split(s)) return s.title != null ? s.title : book.title;
        int e = entryNow();
        return e >= 0 ? toc.get(e).title : book.title;
    }

    /** Pages after this one in the chapter. */
    int pagesLeft() {
        Section s = sections.get(section);
        boolean ends = headEnd >= 0 && headEnd < pages - 1 && split(s);
        int left = Math.max(0, (headEnd >= 0 && split(s) ? headEnd : pages - 1) - page);
        if (ends || deck || sheet || pages <= 0 || entryNow() < 0) return left;
        // a long chapter is often kept in several files, and only the first is in the contents: the others count by their size,
        // measured by those already read (the last page of a file is half empty on average)
        if (s.pages != pages) { if (s.pages > 0) for (Section x : sections) x.pages = 0; s.pages = pages; }     // other letters, another margin: all counts are old
        float read = 0; long size = 0;
        for (Section x : sections) if (x.pages > 0) { read += Math.max(0.5f, x.pages - 0.5f); size += x.size; }
        for (int i = section + 1; i < sections.size() && sections.get(i).entries.length == 0 && samePart(s.path, sections.get(i).path); i++)
            left += sections.get(i).pages > 0 ? sections.get(i).pages : Math.max(1, Math.round(read * sections.get(i).size / Math.max(1, size) + 0.5f));
        return left;
    }

    /** Two files with the same name but for its last number: book_split_003.html and book_split_004.html. */
    static boolean samePart(String a, String b) { return a != null && b != null && a.replaceFirst("[0-9]+(\\.\\w+)?$", "").equals(b.replaceFirst("[0-9]+(\\.\\w+)?$", "")); }

    void updateBars() {
        if (sections.isEmpty()) return;
        Ui.setTextSteady(barChapter, placeTitle());
        float g = globalProgress();
        String extra = deck && pages > 0 ? "Slide " + (page + 1) + " of " + pages + "   " : "";
        if (paged() && pages > 0) {
            int left = pagesLeft();
            if (flow != null) extra = pdfPage() + (left > 0 && sections.size() > 1 ? "   ·   " + left + (left == 1 ? " page" : " pages") + " left   " : "   ");
            else if (sections.size() == 1) extra = "Page " + (page + 1) + " of " + pages + "   ";
            else if (left > 0) extra = left + (left == 1 ? " page" : " pages") + " left   ";
        }
        else if (flow != null) extra = pdfPage() + "   ";
        // with very large letters the chapter's name gets the room; the page stands at the foot of the screen
        if (flow != null && getResources().getConfiguration().fontScale > 1.5f) extra = "";
        String time = timeLeft(sections.size() == 1 && toc.isEmpty());
        if (time != null && Ui.pct(g) < 100) extra = (sections.size() == 1 ? extra : "") + time + " left   ";      // the pages left are in Contents
        if (sections.size() > 1 && !deck && getResources().getConfiguration().fontScale > 1.6f) extra = "";        // the chapter's name needs the room
        Ui.setTextSteady(barPct, extra + Ui.pct(g) + "%");
        slider.setValue(g);
        boolean marked = currentBookmark() != null;
        ImageView bi = (ImageView) bookmarkBtn.findViewWithTag("icon");
        if (!Boolean.valueOf(marked).equals(bi.getTag(R_MARKED))) {
            bi.setTag(R_MARKED, marked);
            bi.setImageDrawable(new Ic(marked ? Ic.BOOKMARK_ON : Ic.BOOKMARK, marked ? Ui.ACCENT : Ui.TEXT));
        }
    }

    /** Tag key: whether the bookmark button shows the filled bookmark. */
    static final int R_MARKED = 0x7f0f0002;

    /** The page of the PDF these words are printed on. */
    /** The page of the PDF that is on the screen. */
    String pdfPage() {
        if (!turning()) guessSeen();
        return GoPage.name(this, flow.numbers, flow.page());
    }

    float globalProgress() {
        if (section == sections.size() - 1 && secEnd >= 0.999f) return 1f;
        return (cum[section] + secFrac * sections.get(section).size) / (float) total;
    }

    void updateFooter() {
        if (sections.isEmpty()) return;
        Ui.setTextSteady(footLeft, placeTitle());
        int pct = Ui.pct(globalProgress());
        String right = deck && pages > 0 ? (page + 1) + " / " + pages
                : paged() && pages > 1 && sections.size() == 1 ? (page + 1) + " / " + pages + "  ·  " + pct + "%" : pct + "%";
        if (flow != null) { if (!turning()) guessSeen(); right = (flow.numbers.printed == null ? flow.numbers.place(flow.page()) : flow.numbers.name(flow.page())) + "  ·  " + pct + "%"; }
        String time = footTime() == 0 || pct >= 100 ? null : timeLeft(footTime() == 2);
        if (time != null) right = time + " left  ·  " + right;
        if (st.prefs.getBoolean("clock", false)) right = clockText() + "     " + right;
        Ui.setTextSteady(footRight, right);
    }

    // ---------------- navigation ----------------
    void restorePosition() {
        int sec = 0;
        float f = 0;
        try {
            String p = book.pos == null ? "" : book.pos;
            if (p.contains(":")) {
                String[] a = p.split(":");
                sec = Integer.parseInt(a[0]);
                f = Float.parseFloat(a[1]);
            } else if (!p.isEmpty()) f = Float.parseFloat(p);
        } catch (Exception ignored) {}
        if (sec < 0 || sec >= sections.size()) { sec = 0; f = 0; }
        openSection(sec, f, null);
    }

    void openSection(int idx, float frac, String anchor) {
        if (idx < 0 || idx >= sections.size()) return;
        if (idx == section && web.getUrl() != null && anchor != null) {
            js("F.goAnchor(" + JSONObject.quote(anchor) + ")||F.goFrac(0)");
            return;
        }
        section = idx;
        turningAt = SystemClock.uptimeMillis();
        secFrac = frac; secEnd = 0;
        page = 0; pages = 0;
        head = guessHead(idx, frac, anchor); headEnd = -1;
        try {
            JSONObject o = new JSONObject();
            o.put("css", css());
            o.put("paged", paged());
            o.put("frac", (double) frac);
            o.put("anchor", anchor == null ? "" : anchor);
            o.put("top", topPad());
            o.put("bottom", bottomPad());
            o.put("folds", new org.json.JSONArray(st.prefs.getString("folds_" + book.id, "[]")));
            org.json.JSONArray hls = new org.json.JSONArray();
            for (Store.Highlight hl : book.highlights) if (hl.sec == idx) hls.put(hlJson(hl));
            o.put("hls", hls);
            if (split(sections.get(idx))) {
                org.json.JSONArray heads = new org.json.JSONArray();
                for (int e : sections.get(idx).entries) heads.put(toc.get(e).frag == null ? "" : toc.get(e).frag);
                o.put("heads", heads);
            }
            if (flow != null) o.put("seen", true).put("first", atTop);
            atTop = false;
            o.put("tap", st.prefs.getInt("tapmode", 0));
            o.put("turn", st.prefs.getInt("turn", 0));
            o.put("zoom", (double) st.prefs.getFloat("zoom_" + book.id, 1f));
            if (pendingFind != null) o.put("find", pendingFind);
            if (pendingOffset >= 0) o.put("offset", pendingOffset);
            if (pendingHl != null) o.put("goHl", pendingHl);
            pendingFind = null; pendingOffset = -1; pendingHl = null;
            paramsJson = o.toString();
        } catch (Exception ignored) {}
        web.animate().cancel();
        web.setAlpha(0f);
        web.loadUrl(BASE + Uri.encode(sections.get(idx).path, "/"));
        updateFooter();
    }

    /** A chapter is on its way: a second tap must not skip it, and the old page no longer says where you are. */
    boolean turning() { return turningAt > 0 && SystemClock.uptimeMillis() - turningAt < 4000; }

    void next() {
        if (turning()) return;
        if (section < sections.size() - 1) openSection(section + 1, 0, null);
        else if (byJump) byJump = false;        // the slider brought you to the end: that isn't having read it
        else if (!book.finished && globalProgress() >= 0.995f) { book.finished = true; book.progress = 1f; st.save(); Ui.toast(this, "Finished — nice."); }
    }

    void prev() { if (!turning() && section > 0) openSection(section - 1, 1f, null); }

    /** Runs something in the page. While a chapter is only just loading there is no F yet: the page then starts from paramsJson. */
    void js(String code) { web.evaluateJavascript("window.F&&(" + code + ")", null); }

    void pushCss() {
        if (footFade != null) footFade.setVisibility(paged() ? View.GONE : View.VISIBLE);
        // for the page that is loading first, so whichever of the two it sees is up to date
        try {
            JSONObject o = new JSONObject(paramsJson);
            o.put("css", css()); o.put("paged", paged()); o.put("top", topPad()); o.put("bottom", bottomPad());
            paramsJson = o.toString();
        } catch (Exception ignored) {}
        js("F.setCss(" + JSONObject.quote(css()) + "," + paged() + "," + topPad() + "," + bottomPad() + ")");
    }

    /** Returns from a link that was followed. Going on for a good few pages from its target lets go of it (counted as in cum). */
    WayBack way;
    /** A note is being looked up: the book's place stays at its number in the text until Back, or until you read on from there. */
    boolean atNote;
    volatile long notingAt;
    static final double WAY = 15000;

    void leave() {
        if (sections.isEmpty()) return;
        boolean note = SystemClock.uptimeMillis() - notingAt < 1500;
        notingAt = 0;
        if (note && (way == null || !way.going())) { savePos(); atNote = true; }
        else if (!note && (way == null || !way.going())) atNote = false;
        if (way == null) way = new WayBack(this, st, new WayBack.To() { public void back(String pos) {
            String[] a = pos.split(":");
            int idx = Integer.parseInt(a[0]);
            float f = Float.parseFloat(a[1]);
            if (idx == section) js("F.goFrac(" + f + ")");
            else openSection(idx, f, null);
        } });
        if (jumps != null) jumps.hide();        // Back first returns from the link
        way.leave(section + ":" + secFrac, "where you were");
    }

    /** The place before a jump, for the bar that goes back there. */
    JumpBar jumps;
    /** The page on the screen was jumped to; turning one makes it reading again. */
    boolean byJump;

    /** Call before a jump to somewhere else in the book. */
    void jumped() {
        pace.stop();
        byJump = true;
        if (sections.isEmpty() || cum == null || turning()) return;
        if (jumps == null) jumps = new JumpBar(this, root);
        String where = flow != null ? "page " + flow.numbers.name(flow.page()).substring(5) : deck && pages > 0 ? "slide " + (page + 1) : paged() && pages > 0 && sections.size() == 1 ? "page " + (page + 1) : Ui.pct(globalProgress()) + "%";
        jumps.left(section + ":" + secFrac, "You were " + (where.endsWith("%") ? "at " : "on ") + where, new JumpBar.To() { public void back(String pos) {
            String[] a = pos.split(":");
            pace.stop();
            if (flow != null) flow.asked = null;        // the page that was asked for never came
            goTo(Integer.parseInt(a[0]), Float.parseFloat(a[1]));
        } });
    }

    void jumpToGlobal(float g) {
        if (cum == null || sections.isEmpty()) return;
        long target = (long) (g * total);
        int idx = 0;
        while (idx < sections.size() - 1 && cum[idx + 1] <= target) idx++;
        float f = (target - cum[idx]) / (float) Math.max(1, sections.get(idx).size);
        f = Math.max(0, Math.min(0.999f, f));
        if (idx == section) js("F.goFrac(" + f + ")");
        else openSection(idx, f, null);
    }

    /** The place asked for is the first line on the screen, not one to show in the middle of what is around it. */
    boolean atTop;

    /** Where in the section the page was when it told its first letter. */
    float seenFrac = -1;

    /** The page tells its first letter a moment after it settled; until then it is worked out from how far on that is. */
    void guessSeen() {
        int size = flow.flow.sections.get(section).length, was = flow.seenAt, sec = flow.seenSec;
        if (flow.seenSec != section) flow.seenAt = Math.round(secFrac * size);
        else if (seenFrac >= 0 && flow.seenAt >= 0 && Math.abs(secFrac - seenFrac) > 1e-4f) flow.seenAt = (int) Math.max(0, Math.min(size, flow.seenAt + Math.round((secFrac - seenFrac) * size)));
        else if (seenFrac >= 0) return;
        flow.seenEnd = sec == section && was >= 0 && flow.seenEnd > was ? flow.seenEnd + flow.seenAt - was : flow.seenAt + (pages > 0 ? size / pages : 1200);
        flow.bare = -1;
        flow.pic = null;
        flow.seenSec = section; seenFrac = secFrac;
    }

    void savePos() { if (keepPos()) st.save(); }

    /** Puts where you are into the book; saving it is up to the caller. */
    boolean keepPos() {
        if (book == null || sections.isEmpty()) return false;
        if (atNote && way != null && way.going()) return false;
        if (flow != null) {
            if (turning()) return false;
            guessSeen();
            book.pos = section + ":" + secFrac;
            return flow.place(globalProgress());
        }
        String at = section + ":" + secFrac;
        if (turning() && at.equals(book.pos)) return false;       // closed again before the page came: nothing moved, and only the page knows how far down it ends
        book.pos = at;
        String w = placeTitle();
        book.where = w != null && !w.equals(book.title) ? w : "";
        float g = globalProgress();
        book.progress = g;
        if (g >= 0.999f && section == sections.size() - 1) book.finished = book.finished || false;
        book.opened = System.currentTimeMillis();
        return true;
    }

    @Override public void onUserInteraction() { super.onUserInteraction(); if (awake != null) awake.touched(); }

    @Override protected void onPause() {
        super.onPause();
        if (awake != null) awake.pause();
        h.removeCallbacks(saveLater);
        savePos();
        if (pace.seen > 0) st.prefs.edit().putString("pace_" + book.id, pace.keep()).apply();     // not at every page: that wrote all the settings anew
        pace.stop();
        if (tick != null) { try { unregisterReceiver(tick); } catch (Exception ignored) {} tick = null; }
        if (st.before == give) st.before = null;
    }

    @Override protected void onResume() {
        super.onResume();
        if (flow != null) st.before = give;
        if (awake != null) awake.touched();
        updateTick();
        if (footRight != null) updateFooter();
    }

    void updateTick() {
        boolean want = st.prefs.getBoolean("clock", false);
        if (want && tick == null) {
            tick = new android.content.BroadcastReceiver() { public void onReceive(android.content.Context c, Intent i) { if (footRight != null) updateFooter(); } };
            android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_TIME_TICK);
            f.addAction(Intent.ACTION_BATTERY_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(tick, f, android.content.Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(tick, f);
        } else if (!want && tick != null) {
            try { unregisterReceiver(tick); } catch (Exception ignored) {}
            tick = null;
        }
    }

    String clockText() {
        String t = android.text.format.DateFormat.getTimeFormat(this).format(new Date());
        Intent b = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return t;
        int lvl = b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1), sc = b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
        boolean chg = b.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, 0) == android.os.BatteryManager.BATTERY_STATUS_CHARGING;
        if (lvl < 0) return t;
        return t + "  ·  " + (chg ? "\u26a1" : "") + Math.round(lvl * 100f / Math.max(1, sc)) + "%";
    }

    static void applyRotation(Activity a, Store st) {
        int r = st.prefs.getInt("rotation", 0);
        a.setRequestedOrientation(r == 1 ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : r == 2 ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    /** The book on screen right now, so background clean-up never rewrites a file that is being read. */
    static volatile String OPEN_ID;
    /** Which reader set it: closing a book and opening it again at once destroys the old reader after the new one has started. */
    static int openers;
    int opener;

    @Override protected void onDestroy() {
        if (opener == openers) OPEN_ID = null;
        super.onDestroy();
        h.removeCallbacks(saveLater);
        if (web != null) { web.removeJavascriptInterface("Folio"); web.destroy(); }
        if (epub != null) epub.close();
        if (epubFile != null) epubFile.close();
        closeQuietly(offZip, offFile);
        offZip = null; offFile = null;
        if (flow != null) { final FlowBook f = flow; new Thread(new Runnable() { public void run() { f.close(); } }).start(); }
    }

    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f && !barsShown) hideSystemBars(); }

    /** The turn a keyboard, a remote or a page turner asks for: 1 on, -1 back, 0 none. */
    static int turnKey(int code, KeyEvent e) {
        switch (code) {
            case KeyEvent.KEYCODE_PAGE_DOWN: case KeyEvent.KEYCODE_DPAD_RIGHT: return 1;
            case KeyEvent.KEYCODE_PAGE_UP: case KeyEvent.KEYCODE_DPAD_LEFT: return -1;
            case KeyEvent.KEYCODE_SPACE: return e.isShiftPressed() ? -1 : 1;
            default: return 0;
        }
    }

    /** A key held down repeats twenty times a second, which would run through a chapter: it turns a page about twice a second. */
    static boolean held(KeyEvent e) {
        if (e.getRepeatCount() > 0 && e.getEventTime() - heldAt < 450) return true;
        heldAt = e.getEventTime();
        return false;
    }
    static long heldAt;

    /** Before the page sees the key: it would scroll by itself. While the bars are up, the arrows move between buttons. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int t = turnKey(e.getKeyCode(), e);
        if (t != 0 && !sheet && !barsShown && Sheet.current == null && imageOverlay == null && web != null) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && !held(e)) js(t > 0 ? "F.next()" : "F.prev()");
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (st.volumeKeys() && Sheet.current == null && imageOverlay == null && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP)) {
            if (!held(e)) js(code == KeyEvent.KEYCODE_VOLUME_DOWN ? "F.next()" : "F.prev()");
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        if (st.volumeKeys() && Sheet.current == null && imageOverlay == null && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP)) return true;
        return super.onKeyUp(code, e);
    }

    class Bridge {
        @JavascriptInterface public String params() { return paramsJson; }
        @JavascriptInterface public void onPos(final float f, final float end, final int pg, final int pgs) {
            h.post(new Runnable() { public void run() {
                if (turning()) return;
                if (byJump && pages > 0 && pgs == pages && pg == page + 1) byJump = false;
                secFrac = f; secEnd = end; page = pg; pages = pgs;
                if (way != null) way.at(cum[section] + f * sections.get(section).size, WAY);
                learnPace();
                updateFooter();
                if (barsShown) updateBars();
                h.removeCallbacks(saveLater);
                h.postDelayed(saveLater, 1200);
            } });
        }
        /** The first letter on the page, a moment after it settled. */
        @JavascriptInterface public void onSeen(final int at, final int next, final float f, final boolean bare, final String pic) {
            h.post(new Runnable() { public void run() {
                if (flow == null || turning() || Math.abs(f - secFrac) > 1e-3f) return;
                flow.seen(section, at, next); flow.bare = bare ? f : -1; flow.pic = pic == null || pic.isEmpty() ? null : FlowBook.read(pic); seenFrac = f;
                updateFooter();
                if (barsShown) updateBars();
            } });
        }
        /** Which of the file's contents entries is on the page, told before each onPos. */
        @JavascriptInterface public void onHead(final int i, final int end) {
            h.post(new Runnable() { public void run() { if (!turning()) { head = i; headEnd = end; } } });
        }
        @JavascriptInterface public void next() { h.post(new Runnable() { public void run() { ReaderActivity.this.next(); } }); }
        @JavascriptInterface public void prev() { h.post(new Runnable() { public void run() { ReaderActivity.this.prev(); } }); }
        @JavascriptInterface public void toggle() { h.post(new Runnable() { public void run() { toggleBars(); } }); }
        @JavascriptInterface public void onFold(final String id, final boolean collapsed) {
            h.post(new Runnable() { public void run() {
                try {
                    org.json.JSONArray a = new org.json.JSONArray(st.prefs.getString("folds_" + book.id, "[]"));
                    org.json.JSONArray out = new org.json.JSONArray();
                    for (int i = 0; i < a.length(); i++) if (!id.equals(a.optString(i))) out.put(a.optString(i));
                    if (collapsed) out.put(id);
                    st.put("folds_" + book.id, out.toString());
                    rememberFolds(out);
                } catch (Exception ignored) {}
            } });
        }
        @JavascriptInterface public void setFolds(final String json) {
            h.post(new Runnable() { public void run() {
                st.put("folds_" + book.id, json);
                try { rememberFolds(new org.json.JSONArray(json)); } catch (Exception ignored) {}
            } });
        }
        @JavascriptInterface public void hlTap(final String id) {
            h.post(new Runnable() { public void run() {
                for (Store.Highlight hl : book.highlights) if (hl.id.equals(id)) { highlightSheet(hl, false); return; }
            } });
        }
        /** A link to another place in this same chapter is about to be followed. */
        @JavascriptInterface public void leaving() { h.post(new Runnable() { public void run() { leave(); } }); }
        /** The link about to be followed is a note's number. */
        @JavascriptInterface public void noting() { notingAt = SystemClock.uptimeMillis(); }
        /** Where the search result just shown ends, in dp from the top: the pill moves out of its way. */
        @JavascriptInterface public void hitAt(final float bottom) {
            h.post(new Runnable() { public void run() { hitBottom = bottom; placeHitPill(); } });
        }
        @JavascriptInterface public void image(final String src) { h.post(new Runnable() { public void run() { showImage(src); } }); }
        /** Raw html of another chapter, so footnotes that live elsewhere can pop up in place. */
        @JavascriptInterface public String footnote(String path) {
            try {
                if (epub != null) { try (InputStream in = epub.entry(path)) { return Store.readText(in); } }
                for (Section s : sections) if (s.path.equals(path) && s.html != null) return docHtml(s);
            } catch (Exception ignored) {}
            return "";
        }
        @JavascriptInterface public void zoom(float z) { st.prefs.edit().putFloat("zoom_" + book.id, z).apply(); }
        @JavascriptInterface public void ready() { h.post(new Runnable() { public void run() { turningAt = 0; web.animate().alpha(1f).setDuration(160).start(); } }); }
    }

    /** Keep the page params in step so a reload (theme change, rotation) keeps the folds. */
    void rememberFolds(org.json.JSONArray a) {
        try { JSONObject o = new JSONObject(paramsJson); o.put("folds", a); paramsJson = o.toString(); } catch (Exception ignored) {}
    }

    // ---------------- bookmarks ----------------
    Store.Bookmark currentBookmark() {
        if (flow != null) {
            if (!turning()) guessSeen();
            for (Store.Bookmark b : book.bookmarks) if (flow.shows(b)) return b;
            return null;
        }
        float tol = paged() && pages > 0 ? 1f / pages : 0.04f;
        for (Store.Bookmark b : book.bookmarks) {
            String[] a = b.pos.split(":");
            try {
                if (Integer.parseInt(a[0]) == section && Math.abs(Float.parseFloat(a[1]) - secFrac) < tol * 0.99f) return b;
            } catch (Exception ignored) {}
        }
        return null;
    }

    void toggleBookmark() {
        if (sections.isEmpty()) return;
        Store.Bookmark cur = currentBookmark();
        if (cur != null) {
            book.bookmarks.remove(cur);
            Ui.toast(this, "Bookmark removed");
        } else {
            Store.Bookmark b = new Store.Bookmark();
            b.pos = section + ":" + secFrac;
            b.label = placeTitle();
            b.progress = globalProgress();
            if (flow != null) {
                if (!keepPos()) return;
                b.pos = flow.real.pos; b.progress = flow.real.progress; b.label = flow.numbers.name(flow.page()); b.at = flow.letter();
            }
            b.time = System.currentTimeMillis();
            book.bookmarks.add(b);
            Collections.sort(book.bookmarks, new Comparator<Store.Bookmark>() {
                public int compare(Store.Bookmark x, Store.Bookmark y) { return Float.compare(x.progress, y.progress); }
            });
            Ui.toast(this, "Bookmarked");
        }
        st.save();
        updateBars();
    }

    // ---------------- sheets ----------------
    /** The tab the contents sheet is switching from, so its highlight can slide. */
    int tocFrom = -1;

    void tocSheet(final int tab) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        // Contents / Bookmarks / Highlights as one segmented switch; switching swaps the sheet in place and the
        // highlight slides from the old tab to the new one
        final Ui.Seg seg = new Ui.Seg(this);
        String[] names = {"Contents", "Bookmarks" + (book.bookmarks.isEmpty() ? "" : " " + book.bookmarks.size()),
                "Highlights" + (book.highlights.isEmpty() ? "" : " " + book.highlights.size())};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            TextView p = seg.add(names[i]);
            p.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                if (k == tab) return;
                tocFrom = tab;
                Sheet.nextInPlace = true;
                tocSheet(k);
            } });
        }
        final int from = tocFrom;
        tocFrom = -1;
        seg.choose(from >= 0 ? from : tab, false);
        if (from >= 0 && from != tab) seg.post(new Runnable() { public void run() { seg.choose(tab, true); } });
        LinearLayout tabs;
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.setMargins(Ui.dp(20), Ui.dp(2), Ui.dp(20), Ui.dp(10));
        c.addView(seg, tlp);
        if (md && tab == 0 && !toc.isEmpty()) {
            tabs = new LinearLayout(this);
            tabs.setPadding(Ui.dp(10), 0, Ui.dp(20), Ui.dp(8));      // with the labels' own padding they start 20dp in
            TextView fold = Ui.text(this, "Collapse all", 13.5f, Ui.TEXT2, Ui.MED);
            TextView unfold = Ui.text(this, "Expand all", 13.5f, Ui.TEXT2, Ui.MED);
            for (final TextView t : new TextView[]{fold, unfold}) {
                t.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9));
                t.setBackground(Ui.ripple(null, 16));
                final boolean collapse = t == fold;
                t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                    Sheet.dismissCurrent();
                    js("F.foldAll(" + collapse + ")");
                } });
                tabs.addView(t);
            }
            tabs.setGravity(Gravity.CENTER_VERTICAL);
            c.addView(tabs);
        }
        ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setSelector(new android.graphics.drawable.ColorDrawable(0));
        lv.setVerticalScrollBarEnabled(false);
        if (tab == 0) {
            final List<Epub.Toc> items = toc;
            // a part of the book with no entry of its own belongs to the last entry before it
            final int current = deck ? -1 : entryNow();
            final boolean exact = current >= 0 && (items.get(current).spine == section || samePart(sections.get(section).path, sections.get(Math.max(0, items.get(current).spine)).path));
            findHeads();
            if (items.isEmpty()) {
                c.addView(emptyNote(md ? "No headings in this note" : office ? "No headings in this document" : "No table of contents"));
            } else {
                lv.setAdapter(new BaseAdapter() {
                    public int getCount() { return items.size(); }
                    public Object getItem(int p) { return items.get(p); }
                    public long getItemId(int p) { return p; }
                    public View getView(int p, View cv, ViewGroup parent) {
                        Epub.Toc t = items.get(p);
                        TocRow row = cv instanceof TocRow ? (TocRow) cv : new TocRow();
                        int state = current < 0 ? 0 : p < current ? 1 : p == current ? 2 : 0;
                        String right = "";
                        if (p == current && exact && paged() && pages > 0 && !isDoc) {
                            int left = pagesLeft();
                            right = left == 0 ? "Last page" : left + (left == 1 ? " page left" : " pages left");
                            String time = left == 0 ? null : timeLeft(false);
                            if (time != null) right = left + (left == 1 ? " page · " : " pages · ") + time;
                        } else if (!md && !deck && t.spine >= 0 && t.spine < sections.size()) right = Ui.pct((cum[t.spine] + startOf(p) * sections.get(t.spine).size) / (float) total) + "%";
                        row.bind(t.title, t.depth, state, right, p == 0, p == items.size() - 1);
                        return row;
                    }
                });
                lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                    public void onItemClick(AdapterView<?> a, View v, int p, long id) {
                        // a heading over a group of chapters often has no page of its own: go to the first one under it that does
                        int k = p;
                        while (k < items.size() && items.get(k).spine < 0) k++;
                        Sheet.dismissCurrent();
                        if (k < items.size()) jumped();
                        if (k < items.size()) openSection(items.get(k).spine, 0, items.get(k).frag);
                        else Ui.toast(ReaderActivity.this, "This entry doesn't lead to a page");
                    }
                });
                if (current > 2) lv.setSelectionFromTop(current, Ui.dp(80));
                redrawWhenFound(lv);
                c.addView(lv, new LinearLayout.LayoutParams(-1, -2));
            }
        } else if (tab == 2) {
            highlightList(c, lv);
        } else {
            final List<Store.Bookmark> items = book.bookmarks;
            if (items.isEmpty()) {
                c.addView(emptyNote("Tap the bookmark icon while reading to save your place"));
            } else {
                lv.setAdapter(new BaseAdapter() {
                    public int getCount() { return items.size(); }
                    public Object getItem(int p) { return items.get(p); }
                    public long getItemId(int p) { return p; }
                    public View getView(final int p, View cv, ViewGroup parent) {
                        final Store.Bookmark b = items.get(p);
                        LinearLayout row = new LinearLayout(ReaderActivity.this);
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setPadding(Ui.dp(24), Ui.dp(10), Ui.dp(10), Ui.dp(10));
                        ImageView ic = new ImageView(ReaderActivity.this);
                        ic.setImageDrawable(new Ic(Ic.BOOKMARK_ON, Ui.ACCENT));
                        row.addView(ic, new LinearLayout.LayoutParams(Ui.dp(18), Ui.dp(18)));
                        LinearLayout col = new LinearLayout(ReaderActivity.this);
                        col.setOrientation(LinearLayout.VERTICAL);
                        col.setPadding(Ui.dp(16), 0, 0, 0);
                        TextView t = Ui.text(ReaderActivity.this, flow != null ? flow.numbers.name((int) FlowBook.read(b.pos)[0]) : b.label, 15.5f, Ui.TEXT, Ui.REG);
                        t.setSingleLine(true);
                        t.setEllipsize(TextUtils.TruncateAt.END);
                        col.addView(t);
                        TextView s = Ui.text(ReaderActivity.this, Ui.pct(b.progress) + "% · " +
                                android.text.format.DateUtils.getRelativeTimeSpanString(b.time), 12.5f, Ui.TEXT2, Ui.REG);
                        s.setPadding(0, Ui.dp(4), 0, 0);
                        col.addView(s);
                        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
                        View del = Ui.barButton(ReaderActivity.this, Ic.CLOSE, Ui.TEXT3);
                        del.setFocusable(false);
                        del.setContentDescription("Remove bookmark");
                        del.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                            book.bookmarks.remove(b);
                            st.save();
                            updateBars();
                            Sheet.nextInPlace = true;
                            tocSheet(1);
                        } });
                        row.addView(del);
                        return row;
                    }
                });
                lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                    public void onItemClick(AdapterView<?> a, View v, int p, long id) {
                        Store.Bookmark b = items.get(p);
                        Sheet.dismissCurrent();
                        String[] x = b.pos.split(":");
                        if (flow != null) { jumped(); goInText(FlowBook.place(b), b.at == null ? null : flow.letter(b.at, b.pos)); return; }
                        try { jumped(); goTo(Integer.parseInt(x[0]), Float.parseFloat(x[1])); } catch (Exception ignored) {}
                    }
                });
                c.addView(lv, new LinearLayout.LayoutParams(-1, -2));
            }
        }
        Sheet.show(this, root, c, web);
    }

    /**
     * One entry on the contents line: a dot on a vertical line (read = filled soft mint, here = glowing mint,
     * ahead = hollow), the title, and where it starts (or the pages left in the chapter you are in).
     */
    class TocRow extends LinearLayout {
        final TextView title, right;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int state, depth;
        boolean first, last;
        TocRow() {
            super(ReaderActivity.this);
            setWillNotDraw(false);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(Ui.dp(48));
            // the glow is a shadow layer, which the GPU draws since Android 9: no software layer per row while scrolling
            title = Ui.text(ReaderActivity.this, "", 15, Ui.TEXT, Ui.REG);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
            right = Ui.text(ReaderActivity.this, "", 13.5f, Ui.TEXT2, Ui.REG);
            right.setSingleLine(true);
            right.setPadding(Ui.dp(10), 0, 0, 0);
            addView(right);
            setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        }
        void bind(String t, int depth, int state, String r, boolean first, boolean last) {
            this.state = state; this.depth = depth; this.first = first; this.last = last;
            title.setText(t);
            title.setTextColor(state == 2 ? Ui.TEXT : state == 1 ? Ui.TEXT2 : depth == 0 ? Ui.TEXT : Ui.TEXT2);
            title.setTypeface(state == 2 ? Ui.SEMI : depth == 0 ? Ui.MED : Ui.REG);
            right.setText(r);
            right.setTextColor(state == 2 ? Ui.MINT_SOFT : Ui.TEXT2);
            setPadding(Ui.dp(60 + 14 * Math.min(depth, 3)), Ui.dp(12), Ui.dp(24), Ui.dp(12));
            invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            float x = Ui.dp(36), cy = getHeight() / 2f, w = Math.max(1, Ui.dp(2));
            // the line: soft mint up to here, faint white after
            p.setStyle(Paint.Style.FILL);
            p.clearShadowLayer();
            if (!first) { p.setColor(state == 1 || state == 2 ? Ui.alpha(Ui.MINT_SOFT, 0x99) : 0x29FFFFFF); c.drawRect(x - w / 2, 0, x + w / 2, cy, p); }
            if (!last) { p.setColor(state == 1 ? Ui.alpha(Ui.MINT_SOFT, 0x99) : 0x29FFFFFF); c.drawRect(x - w / 2, cy, x + w / 2, getHeight(), p); }
            float r = depth > 0 ? Ui.dp(3) : Ui.dp(4.5f);
            if (state == 2) {
                p.setColor(Ui.MINT);
                p.setShadowLayer(Ui.dp(10), 0, 0, Ui.alpha(Ui.MINT, 0x99));
                c.drawCircle(x, cy, Ui.dp(7), p);
                p.clearShadowLayer();
                p.setColor(Ui.PANEL_RGB);
                c.drawCircle(x, cy, Ui.dp(2.5f), p);
            } else if (state == 1) {
                p.setColor(Ui.MINT_SOFT);
                c.drawCircle(x, cy, r, p);
            } else {
                p.setColor(Ui.PANEL_RGB);
                c.drawCircle(x, cy, r, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1, Ui.dp(1.5f)));
                p.setColor(0x80FFFFFF);
                c.drawCircle(x, cy, r, p);
                p.setStyle(Paint.Style.FILL);
            }
        }
    }

    final GoPage.To toPage = new GoPage.To() { public void page(int p) {
        Sheet.dismissCurrent();
        jumped();
        goInText(p + ":0", null);
    } };

    /** To a place given as a page of the PDF, with its section and letter where they are known. */
    void goInText(String pos, int[] letter) {
        flow.asked = pos;
        Object[] top = letter != null ? null : flow.top(pos);
        if (top != null) { openSection((Integer) top[0], 0, (String) top[1]); return; }
        int[] at = letter != null ? letter : flow.inText(pos);
        if (at[0] == section) js("F.goOffset(" + at[1] + ")");
        else { pendingOffset = at[1]; openSection(at[0], 0, null); }
    }

    void goTo(int sec, float f) {
        if (sec == section) js("F.goFrac(" + f + ")");
        else openSection(sec, f, null);
    }

    View emptyNote(String s) {
        TextView t = Ui.text(this, s, 14.5f, Ui.TEXT2, Ui.REG);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(32), Ui.dp(30), Ui.dp(32), Ui.dp(40));
        return t;
    }

    /** Text & Page: round theme swatches, a − / + text size stepper, then one glass list (Font, Spacing, Margins, Layout, Page Turn, More Settings). */
    void settingsSheet() {
        final LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(8));
        c.addView(themeSwatches());
        // text size: plain − and + around the number
        LinearLayout size = new LinearLayout(this);
        size.setGravity(Gravity.CENTER_VERTICAL);
        size.setBackground(Ui.glassCard(14));
        size.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(12));
        final TextView sizeVal = Ui.tabular(Ui.text(this, String.valueOf(st.fontSize()), 30, Ui.TEXT, Ui.LIGHT));
        sizeVal.setGravity(Gravity.CENTER);
        sizeVal.setIncludeFontPadding(false);
        View minus = Ui.iconButton(this, Ic.MINUS, Ui.TEXT, 0);
        View plus = Ui.iconButton(this, Ic.PLUS, Ui.TEXT, 0);
        minus.setContentDescription("Smaller text");
        plus.setContentDescription("Bigger text");
        Ui.pressable(minus);
        Ui.pressable(plus);
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setGravity(Gravity.CENTER_HORIZONTAL);
        mid.addView(sizeVal);
        TextView sizeLab = Ui.text(this, "Text size", 13.5f, Ui.TEXT2, Ui.REG);
        sizeLab.setGravity(Gravity.CENTER);
        sizeLab.setPadding(0, Ui.dp(4), 0, 0);
        mid.addView(sizeLab);
        size.addView(minus, new LinearLayout.LayoutParams(Ui.dp(48), Ui.dp(48)));
        size.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));
        size.addView(plus, new LinearLayout.LayoutParams(Ui.dp(48), Ui.dp(48)));
        minus.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            st.put("size", Math.max(13, st.fontSize() - 1)); sizeVal.setText(String.valueOf(st.fontSize())); pushCss(); } });
        plus.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            st.put("size", Math.min(34, st.fontSize() + 1)); sizeVal.setText(String.valueOf(st.fontSize())); pushCss(); } });
        c.addView(size, lp(16));
        // one glass list: each row shows its value and opens its choices in place
        LinearLayout list = Ui.glassList(this);
        openChoice = null;
        // font, spacing and margins don't apply to slides (they keep their own) or to the spreadsheet grid
        if (!deck) list.addView(choiceRow("Font", FONT_NAMES, fontIdx(), new Pick() { public void pick(int i) { st.put(note ? "font_note" : "font_book", i); pushCss(); } }));
        if (!sheet && !deck) list.addView(choiceRow("Spacing", new String[]{"Compact", "Normal", "Airy"}, lineIdx(), new Pick() { public void pick(int i) { st.put("lhi", i); pushCss(); } }));
        if (!sheet) list.addView(choiceRow("Margins", new String[]{"Narrow", "Normal", "Wide"}, st.margin(), new Pick() { public void pick(int i) {
            st.put("margin", i);
            placeFooter();
            pushCss();
        } }));
        if (!sheet && !deck) list.addView(choiceRow("Layout", new String[]{"Pages", "Scroll"}, paged() ? 0 : 1, new Pick() { public void pick(int i) {
            st.put(note ? "paged_note" : "paged_book", i == 0); pushCss(); } }));
        if (!sheet) list.addView(choiceRow("Page turn", new String[]{"Slide", "Fade", "Instant"}, st.prefs.getInt("turn", 0), new Pick() { public void pick(int i) { st.put("turn", i); pushOpts(); } }));
        list.addView(linkRow("More settings", sheet || deck ? "Volume keys, warm tint, rotation" : "Justify, tap zones, warm tint, clock", new Runnable() { public void run() { moreSheet(); } }));
        c.addView(list, lp(12));
        if (sheet || deck) {
            TextView zh = Ui.text(this, sheet ? "Pinch the grid to zoom. Tap anywhere for the menu." : "Pinch to zoom into slides.", 12, Ui.TEXT3, Ui.REG);
            zh.setGravity(Gravity.CENTER);
            zh.setPadding(Ui.dp(4), Ui.dp(12), Ui.dp(4), 0);
            c.addView(zh);
        }
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        Sheet.show(this, root, sv, null).lightScrim();
    }

    /** The rest of the reading settings: switches and choices in glass lists. */
    void moreSheet() {
        final LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Sheet.title(this, "More settings"));
        openChoice = null;
        if (!sheet && !deck) c.addView(Sheet.toggleRow(this, "Justify", "Even edges on both sides", st.justify(), new Sheet.OnToggle() {
            public void toggled(boolean on) { st.put("justify", on); pushCss(); } }));
        c.addView(Sheet.toggleRow(this, sheet || deck ? "Volume keys scroll" : "Volume keys turn pages", null, st.volumeKeys(), new Sheet.OnToggle() {
            public void toggled(boolean on) { st.put("volkeys", on); } }));
        c.addView(Sheet.toggleRow(this, "Clock & battery in footer", null, st.prefs.getBoolean("clock", false), new Sheet.OnToggle() {
            public void toggled(boolean on) { st.put("clock", on); updateTick(); updateFooter(); } }));
        if (!sheet && !deck) {
            View tl = choiceRow("Time left in footer", new String[]{"Off", "Chapter", "Book"}, footTime(), new Pick() { public void pick(int i) { st.put("foottime", i); updateFooter(); } });
            tl.setTag(Sheet.ROW);
            c.addView(tl);
        }
        if (!sheet) {
            View tz = choiceRow("Tap zones", new String[]{"Back · Next", "All next", "Next · Back"}, st.prefs.getInt("tapmode", 0), new Pick() { public void pick(int i) { st.put("tapmode", i); pushOpts(); } });
            tz.setTag(Sheet.ROW);
            c.addView(tz);
        }
        View on = choiceRow("Screen stays on", Awake.NAMES, Awake.choice(st), new Pick() { public void pick(int i) { st.put("awake", Awake.MINUTES[i]); awake.touched(); } });
        on.setTag(Sheet.ROW);
        c.addView(on);
        View rot = choiceRow("Rotation", new String[]{"Auto", "Portrait", "Landscape"}, st.prefs.getInt("rotation", 0), new Pick() { public void pick(int i) { st.put("rotation", i); applyRotation(ReaderActivity.this, st); } });
        rot.setTag(Sheet.ROW);
        c.addView(rot);
        TextView wl = Ui.kicker(this, "Warm tint", true);
        wl.setPadding(Ui.dp(22), Ui.dp(18), Ui.dp(22), Ui.dp(10));
        c.addView(wl);
        View warm = Sheet.warmth(this, st.prefs.getInt("warm", 0), new Sheet.Warm() { public void set(int v) {
            st.put("warm", v);
            applyThemeColors();
            pushCss();
        } });
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2);
        wlp.setMargins(Ui.dp(20), 0, Ui.dp(20), Ui.dp(4));
        c.addView(warm, wlp);
        if (!sheet) {
            TextView tapHint = Ui.text(this, "Tap zones: left edge · right edge. The middle always shows the menu.", 12, Ui.TEXT3, Ui.REG);
            tapHint.setGravity(Gravity.CENTER);
            tapHint.setPadding(Ui.dp(24), Ui.dp(12), Ui.dp(24), Ui.dp(4));
            c.addView(tapHint);
        }
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        Sheet.show(this, root, sv, null).lightScrim();
    }

    /** The choice list that is open right now (one at a time). */
    View openChoice;

    /** A list row with its current value on the right; tapping it opens a segmented switch under it. */
    View choiceRow(String name, final String[] opts, int sel, final Pick pick) {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(Ui.dp(58));      // as tall as the switch rows around it
        TextView n = Ui.text(this, name, 15, Ui.TEXT, Ui.REG);
        head.addView(n, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView val = Ui.text(this, opts[Math.max(0, Math.min(sel, opts.length - 1))], 14, Ui.TEXT2, Ui.REG);
        head.addView(val);
        final ImageView chev = new ImageView(this);
        chev.setImageDrawable(new Ic(Ic.CHEVRON, Ui.TEXT2));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(Ui.dp(18), Ui.dp(18));
        cl.leftMargin = Ui.dp(6);
        head.addView(chev, cl);
        box.addView(head);
        final View seg = segmented(opts, sel, new Pick() { public void pick(int i) { val.setText(opts[i]); pick.pick(i); } });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.bottomMargin = Ui.dp(12);
        seg.setVisibility(View.GONE);
        box.addView(seg, sl);
        Ui.pressable(head);
        head.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            boolean open = seg.getVisibility() != View.VISIBLE;
            if (openChoice != null && openChoice != seg) {
                openChoice.setVisibility(View.GONE);
                Object ch = openChoice.getTag();
                if (ch instanceof View) ((View) ch).setRotation(0);
            }
            seg.setVisibility(open ? View.VISIBLE : View.GONE);
            chev.animate().rotation(open ? 90 : 0).setDuration(180).start();
            openChoice = open ? seg : null;
        } });
        seg.setTag(chev);
        return box;
    }

    /** A list row that opens another sheet. */
    View linkRow(String name, String sub, final Runnable go) {
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(Ui.dp(60));
        head.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.text(this, name, 15, Ui.TEXT, Ui.REG));
        TextView st2 = Ui.text(this, sub, 13.5f, Ui.TEXT2, Ui.REG);
        st2.setPadding(0, Ui.dp(3), 0, 0);
        st2.setMaxLines(3);         // the whole line, also with large text
        st2.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(st2);
        head.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageView chev = new ImageView(this);
        chev.setImageDrawable(new Ic(Ic.CHEVRON, Ui.TEXT2));
        head.addView(chev, new LinearLayout.LayoutParams(Ui.dp(18), Ui.dp(18)));
        Ui.pressable(head);
        head.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            Sheet.dismissCurrent();
            h.postDelayed(go, 240);
        } });
        return head;
    }

    /** Four round page swatches ("Aa" in the page's own colours); the chosen one has an aurora ring. */
    View themeSwatches() {
        LinearLayout themes = new LinearLayout(this);
        themes.setPadding(0, Ui.dp(2), 0, 0);
        final List<FrameLayout> rings = new ArrayList<>();
        final List<TextView> labs = new ArrayList<>();
        for (int i = 0; i < THEMES.length; i++) {
            final int k = i;
            LinearLayout sw = new LinearLayout(this);
            sw.setOrientation(LinearLayout.VERTICAL);
            sw.setGravity(Gravity.CENTER_HORIZONTAL);
            FrameLayout ring = new FrameLayout(this);
            TextView dot = Ui.text(this, "Aa", 17, Color.parseColor(THEMES[i][1]), Typeface.create("serif", Typeface.NORMAL));
            dot.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(Color.parseColor(THEMES[i][0]));
            g.setStroke(Math.max(1, Ui.dp(1)), 0x42FFFFFF);
            dot.setBackground(g);
            ring.addView(dot, new FrameLayout.LayoutParams(Ui.dp(52), Ui.dp(52), Gravity.CENTER));
            sw.addView(ring, new LinearLayout.LayoutParams(Ui.dp(64), Ui.dp(64)));
            TextView lab = Ui.text(this, THEME_NAMES[i], 13.5f, Ui.TEXT2, Ui.MED);
            lab.setPadding(0, Ui.dp(6), 0, 0);
            lab.setGravity(Gravity.CENTER_HORIZONTAL);
            sw.addView(lab, new LinearLayout.LayoutParams(-2, -2));
            rings.add(ring); labs.add(lab);
            sw.setContentDescription(THEME_NAMES[i] + " page");
            Ui.pressable(sw);
            sw.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                if (st.theme() == k) return;
                st.put("theme", k);
                paintSwatches(rings, labs);
                applyThemeColors();
                pushCss();
            } });
            themes.addView(sw, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        paintSwatches(rings, labs);
        return themes;
    }

    void paintSwatches(List<FrameLayout> rings, List<TextView> labs) {
        for (int j = 0; j < rings.size(); j++) {
            boolean on = j == st.theme();
            if (on) {
                android.graphics.drawable.GradientDrawable r = new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, Ui.AURORA);
                r.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                android.graphics.drawable.GradientDrawable hole = new android.graphics.drawable.GradientDrawable();
                hole.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                hole.setColor(Ui.PANEL_RGB);
                android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{r, hole});
                int in = Ui.dp(3);
                ld.setLayerInset(1, in, in, in, in);
                rings.get(j).setBackground(ld);
            } else rings.get(j).setBackground(null);
            labs.get(j).setTextColor(on ? Ui.TEXT : Ui.TEXT2);
            labs.get(j).setTypeface(on ? Ui.SEMI : Ui.MED);
        }
    }

    LinearLayout.LayoutParams lp(int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = Ui.dp(top);
        return l;
    }

    interface Pick { void pick(int i); }

    /** A segmented switch whose highlight slides to the new choice. */
    View segmented(final String[] names, int sel, final Pick pick) {
        final Ui.Seg seg = new Ui.Seg(this);
        for (int i = 0; i < names.length; i++) {
            final int k = i;
            TextView t = seg.add(names[i]);
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                if (k == seg.chosen) return;
                seg.choose(k, true);
                pick.pick(k);
            } });
        }
        seg.choose(sel, false);
        return seg;
    }

    // ---------------- page options ----------------
    void pushOpts() { js("F.setOpts(" + st.prefs.getInt("tapmode", 0) + "," + st.prefs.getInt("turn", 0) + ")"); }

    // ---------------- highlights ----------------
    static JSONObject hlJson(Store.Highlight h) {
        JSONObject o = new JSONObject();
        try { o.put("id", h.id); o.put("start", h.start); o.put("end", h.end); o.put("c", h.color); o.put("t", h.text); if (h.note != null) o.put("note", h.note); } catch (Exception ignored) {}
        return o;
    }

    Store.Highlight addHighlight(JSONObject info, String color) {
        for (Store.Highlight x : book.highlights) if (x.sec == section && x.start == info.optInt("start", -1) && x.end == info.optInt("end", -1)) return x;      // marked already
        Store.Highlight h = new Store.Highlight();
        h.id = "h" + Long.toString(System.currentTimeMillis(), 36);
        h.sec = section;
        h.start = info.optInt("start"); h.end = info.optInt("end");
        String t = info.optString("text");
        h.text = t.length() > 1200 ? t.substring(0, 1200) + "…" : t;
        h.color = color;
        h.time = System.currentTimeMillis();
        h.progress = globalProgress();
        book.highlights.add(h);
        Collections.sort(book.highlights, new Comparator<Store.Highlight>() {
            public int compare(Store.Highlight a, Store.Highlight b) { return a.sec != b.sec ? Integer.compare(a.sec, b.sec) : Integer.compare(a.start, b.start); }
        });
        st.save();
        js("F.addHl(" + hlJson(h) + ")");
        web.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        return h;
    }

    /** Colour, note, copy, share, delete for one highlight. */
    void highlightSheet(final Store.Highlight hl, boolean focusNote) {
        Marks.sheet(this, root, book, hl, focusNote, new Marks.Changed() {
            public void changed() { js("F.updateHl(" + hlJson(hl) + ")"); }
            public void removed() { js("F.removeHl(" + JSONObject.quote(hl.id) + ")"); }
        });
    }

    void hideKeyboard(View v) { Marks.hideKeyboard(this, v); }

    /** How far into its file a contents entry starts, 0 to 1. */
    float startOf(int entry) {
        Section s = sections.get(toc.get(entry).spine);
        if (s.at != null) for (int i = 0; i < s.entries.length; i++) if (s.entries[i] == entry) return Math.max(0, s.at[i]);
        return 0;
    }

    void redrawWhenFound(final ListView lv) {
        headsFound = new Runnable() { public void run() { lv.invalidateViews(); } };
    }

    /** The chapter of a highlight or a search result, from how far into its file it is. */
    String chapterOf(int sec, int offset, String none) {
        if (sec < 0 || sec >= sections.size()) return none;
        String t = titleAt(sec, offset / (float) Math.max(1, sections.get(sec).length));
        return t != null ? t : none;
    }

    void highlightList(LinearLayout c, ListView lv) {
        if (book.highlights.isEmpty()) {
            c.addView(emptyNote("Press and hold on text, then tap Highlight or Note"));
            return;
        }
        Marks.list(this, lv, book, new Marks.Row() {
            public String where(Store.Highlight hl) { String t = chapterOf(hl.sec, hl.start, null); return (t != null ? t + " · " : "") + Ui.pct(hl.progress) + "%"; }
            public void go(Store.Highlight hl) { goToHighlight(hl); }
            public void open(final Store.Highlight hl) { h.postDelayed(new Runnable() { public void run() { highlightSheet(hl, false); } }, 260); }
        });
        c.addView(lv, new LinearLayout.LayoutParams(-1, -2));
        findHeads();
        redrawWhenFound(lv);
    }

    void goToHighlight(Store.Highlight hl) {
        jumped();
        if (hl.sec == section) js("F.goHl(" + JSONObject.quote(hl.id) + "," + hl.start + ")");
        else { pendingOffset = hl.start; pendingHl = hl.id; openSection(hl.sec, 0, null); }
    }

    // ---------------- search ----------------
    String sectionHtml(Section s) throws IOException {
        if (s.html != null) return s.html;
        if (mime(s.path).startsWith("image/")) return "";
        try (InputStream in = epub.entry(s.path)) { return Store.readText(in); }
    }

    String[] sectionText(int i) {
        synchronized (textCache) {
            String[] t = textCache.get(i);
            if (t != null) return t;
        }
        String text = "";
        int[] breaks = {};
        try {
            String html = sectionHtml(sections.get(i));
            text = TextIndex.ofHtml(html);
            breaks = TextIndex.breaks(html);
        } catch (Exception ignored) {}
        String[] t = {text, TextIndex.fold(text)};
        synchronized (textCache) { textCache.put(i, t); breakCache.put(i, breaks); }
        return t;
    }

    void searchSheet() { searchSheet(null); }

    /** With words to look for, it looks at once and leaves the keyboard down. */
    void searchSheet(final String ask) {
        final LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        final EditText et = Marks.searchField(this, note ? "Search in this document" : "Search in this book", ask != null ? ask : lastQuery);
        LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(-1, -2);
        el.leftMargin = el.rightMargin = Ui.dp(20);
        c.addView(et, el);
        final TextView status = Ui.text(this, lastQuery.isEmpty() ? SEARCH_HINT : "", 13.5f, Ui.TEXT3, Ui.REG);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(Ui.dp(24), Ui.dp(10), Ui.dp(24), Ui.dp(6));
        c.addView(status);
        final TextView go = GoPage.row(this);
        c.addView(go);
        final ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setSelector(new android.graphics.drawable.ColorDrawable(0));
        lv.setVerticalScrollBarEnabled(false);
        final BaseAdapter ad = new BaseAdapter() {
            public int getCount() { return hits.size(); }
            public Object getItem(int p) { return hits.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup parent) {
                TextIndex.Hit hit = hits.get(p);
                return Marks.hitRow(ReaderActivity.this, cv, hit, chapterOf(hit.section, hit.start, sections.size() > 1 ? "Section " + (hit.section + 1) : book.title), p == hitIdx);
            }
        };
        lv.setAdapter(ad);
        findHeads();
        redrawWhenFound(lv);
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> a, View v, int p, long id) {
                if (p >= hits.size()) return;
                searchSeq++;        // a search still running must not change the results under the pill
                hideKeyboard(et);
                Sheet.dismissCurrent();
                jumped();
                goToHit(p);
            }
        });
        // as tall as there is room for, and shorter while the keyboard is up, so the last results can be reached
        c.addView(lv, new LinearLayout.LayoutParams(-1, Ui.dp(Math.min(520, Math.max(260, (int) (getResources().getConfiguration().screenHeightDp * 0.55f)))), 1f));
        final Runnable[] run = new Runnable[1];
        run[0] = new Runnable() { public void run() { runSearch(et.getText().toString(), status, ad); } };
        et.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence x, int a, int b, int d) {}
            public void onTextChanged(CharSequence x, int a, int b, int d) {}
            public void afterTextChanged(android.text.Editable e) { if (flow != null) GoPage.fill(go, flow.numbers, e.toString(), toPage); h.removeCallbacks(run[0]); h.postDelayed(run[0], 350); }
        });
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int a, KeyEvent e) { h.removeCallbacks(run[0]); run[0].run(); hideKeyboard(et); return true; }
        });
        if (!hits.isEmpty()) status.setText(statusText());
        Sheet.show(this, root, c, web).onDismiss(new Runnable() { public void run() { hideKeyboard(et); h.removeCallbacks(run[0]); } });
        if (ask != null) { run[0].run(); return; }
        if (hitIdx > 2) lv.setSelectionFromTop(hitIdx, Ui.dp(60));
        et.requestFocus();
        et.postDelayed(new Runnable() { public void run() {
            ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(et, 0);
        } }, 280);
    }

    static final String SEARCH_HINT = "Finds a word or a phrase. Tap a result to go to its page.";

    String statusText() {
        Set<Integer> secs = new HashSet<>();
        for (TextIndex.Hit x : hits) secs.add(x.section);
        String n = hits.size() >= 500 ? "500+" : String.valueOf(hits.size());
        return hits.isEmpty() ? "No matches" : n + (hits.size() == 1 ? " match" : " matches") + (sections.size() > 1 ? " in " + secs.size() + (secs.size() == 1 ? " section" : " sections") : "");
    }

    void runSearch(final String q, final TextView status, final BaseAdapter ad) {
        final String query = q.trim();
        final int seq = ++searchSeq;
        if (query.length() < 2 && !(query.length() == 1 && Character.isIdeographic(query.charAt(0)))) {     // one Chinese character is a word
            hits.clear(); hitIdx = -1; lastQuery = query;
            closeHitPill();
            status.setText(query.isEmpty() || flow != null && GoPage.find(flow.numbers, query) >= 0 ? SEARCH_HINT : "Type at least 2 letters");
            ad.notifyDataSetChanged();
            return;
        }
        status.setText("Searching…");
        new Thread(new Runnable() { public void run() {
            final List<TextIndex.Hit> found = new ArrayList<>();
            for (int i = 0; i < sections.size() && found.size() < 500; i++) {
                if (seq != searchSeq) return;
                String[] t = sectionText(i);
                int[] breaks;
                synchronized (textCache) { breaks = breakCache.get(i); }
                found.addAll(TextIndex.find(t[0], t[1], query, i, 500 - found.size(), breaks));
            }
            h.post(new Runnable() { public void run() {
                if (seq != searchSeq) return;
                hits.clear(); hits.addAll(found); hitIdx = -1; lastQuery = query;
                closeHitPill();     // it counted the old results
                status.setText(statusText());
                ad.notifyDataSetChanged();
            } });
        } }).start();
    }

    void goToHit(int k) {
        if (k < 0 || k >= hits.size()) return;
        hitIdx = k;
        TextIndex.Hit hit = hits.get(k);
        try {
            if (hit.section == section && web.getUrl() != null) {
                js("F.find(" + hit.start + "," + hit.len + "," + JSONObject.quote(TextIndex.lower(hit.match)) + ")");
            } else {
                JSONObject f = new JSONObject();
                f.put("start", hit.start); f.put("len", hit.len); f.put("q", TextIndex.lower(hit.match));
                pendingFind = f;
                openSection(hit.section, 0, null);
            }
        } catch (Exception ignored) {}
        showHitPill();
    }

    void showHitPill() {
        if (hitPill == null) {
            hitPill = Marks.pill(this, new Marks.Pill() {
                public void step(int dir) { int k = hitIdx + dir; if (k >= 0 && k < hits.size()) goToHit(k); }
                public void list() { searchSheet(); }
                public void close() { closeHitPill(); }
            });
            hitText = (TextView) hitPill.getChildAt(1);
            root.addView(hitPill, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
            hitPill.setAlpha(0f);
            hitPill.setTranslationY(-Ui.dp(30));
            hitPill.animate().alpha(1f).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
        }
        hitText.setText((hitIdx + 1) + " of " + hits.size());
        hitText.setContentDescription("Match " + (hitIdx + 1) + " of " + hits.size() + ", open the results");
        placeHitPill();
    }

    /** Where the last search result ends on the page (dp from the top, -1 = not known yet), and whether the pill is at the bottom. */
    float hitBottom = -1;
    boolean hitLow;

    /**
     * The search pill sits at the top, under the title bar while that is shown. When the result itself is up there, on
     * the first lines of the page, the pill goes to the bottom instead (above the dock while that is shown).
     */
    void placeHitPill() {
        placePill();
        if (jumps != null) jumps.place();
    }

    void placePill() {
        if (hitPill == null || topBar == null) return;
        int top = Math.max(cutTop, sysTop) + Ui.dp(8), tall = Ui.dp(52);
        int underBar = Math.max(cutTop, sysTop) + Ui.dp(10 + 44 + 10);
        // the choice doesn't change as the bars come and go: a result under them is hidden either way until they leave
        hitLow = hitBottom >= 0 && hitBottom * Ui.density < top + tall + Ui.dp(20);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) hitPill.getLayoutParams();
        int gravity = (hitLow ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL;
        int tm = hitLow ? 0 : barsShown ? underBar : top;
        int bm = !hitLow ? 0 : barsShown ? bottomBar.getHeight() + Ui.dp(10) : Math.max(sysBottom, Ui.dp(16)) + Ui.dp(28);
        if (lp.gravity == gravity && lp.topMargin == tm && lp.bottomMargin == bm) return;
        lp.gravity = gravity; lp.topMargin = tm; lp.bottomMargin = bm;
        hitPill.setLayoutParams(lp);
    }

    void closeHitPill() {
        js("F.clearFind()");
        if (hitPill == null) return;
        final View p = hitPill;
        hitPill = null;
        hitBottom = -1;
        p.animate().alpha(0f).translationY(-Ui.dp(30)).setDuration(200).setInterpolator(Ui.easeIn())
                .withEndAction(new Runnable() { public void run() { root.removeView(p); } }).start();
    }

    // ---------------- image viewer ----------------
    void showImage(final String src) {
        if (imageOverlay != null || (epub == null && offZip == null && flow == null)) return;
        new Thread(new Runnable() { public void run() {
            Bitmap bm = null;
            try {
                Uri u = Uri.parse(src);
                String path = u.getPath() == null ? "" : u.getPath();
                if (path.startsWith("/")) path = path.substring(1);
                if (path.startsWith("__pdf/")) {
                    final Bitmap part = flow.part(path.substring(6), 3000);
                    h.post(new Runnable() { public void run() { openImage(part); } });
                    return;
                }
                byte[] data;
                if (path.startsWith("__z/")) { if (offZip == null) return; data = Ooxml.bytes(offZip, path.substring(4)); }
                else { if (epub == null) return; try (InputStream in = epub.entry(path)) { data = Store.readAll(in); } }
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, o);
                int sample = 1;
                while (Math.max(o.outWidth, o.outHeight) / sample > 4096) sample *= 2;
                o = new BitmapFactory.Options();
                o.inSampleSize = sample;
                bm = BookEdit.upright(BitmapFactory.decodeByteArray(data, 0, data.length, o), ImageInfo.orientation(data));
            } catch (Throwable ignored) {}      // also too large for memory
            final Bitmap fb = bm;
            if (fb == null) {
                h.post(new Runnable() { public void run() { if (!isDestroyed()) Ui.toast(ReaderActivity.this, "This picture can't be opened on its own"); } });
                return;
            }
            h.post(new Runnable() { public void run() { openImage(fb); } });
        } }).start();
    }

    void openImage(Bitmap bm) {
        if (imageOverlay != null) return;
        imageOverlay = new FrameLayout(this);
        imageOverlay.setBackgroundColor(0xF5000000);
        imageOverlay.setElevation(Ui.dp(30));
        ZoomView zv = new ZoomView(bm);
        imageOverlay.addView(zv, new FrameLayout.LayoutParams(-1, -1));
        // Duskfall overlays have no X: a quiet Close (Back closes it too)
        TextView x = Ui.quiet(this, "Close");
        x.setTextColor(Ui.TEXT);
        x.setBackground(Ui.glass(Ui.R_PILL, 0x66000000, 0));
        x.setContentDescription("Close picture");
        x.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { closeImage(); } });
        FrameLayout.LayoutParams xl = new FrameLayout.LayoutParams(-2, Ui.dp(48), Gravity.TOP | Gravity.END);
        xl.topMargin = Math.max(cutTop, sysTop) + Ui.dp(10);
        xl.rightMargin = Ui.dp(14) + cutRight;
        imageOverlay.addView(x, xl);
        root.addView(imageOverlay, new FrameLayout.LayoutParams(-1, -1));
        if (Fx.motion()) {
            imageOverlay.setAlpha(0f);
            imageOverlay.animate().alpha(1f).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
            zv.setTranslationY(Ui.dp(Ui.RISE_DP));
            zv.animate().translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
        }
        if (Build.VERSION.SDK_INT >= 33) {
            android.window.OnBackInvokedCallback cb = new android.window.OnBackInvokedCallback() { public void onBackInvoked() { closeImage(); } };
            imageBack = cb;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb);
        }
    }

    void closeImage() {
        if (imageOverlay == null) return;
        if (Build.VERSION.SDK_INT >= 33 && imageBack != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) imageBack);
            imageBack = null;
        }
        final View o = imageOverlay;
        imageOverlay = null;
        o.animate().alpha(0f).setDuration(200).withEndAction(new Runnable() { public void run() { root.removeView(o); } }).start();
    }

    /** Pinch / double-tap zoom, pan, swipe down to close. */
    class ZoomView extends View {
        final Bitmap bm;
        final Matrix m = new Matrix();
        final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        float scale = 1, base = 1, tx, ty, dragY, lastRaw = Float.NaN;
        final ScaleGestureDetector sgd;
        final GestureDetector gd;
        ZoomView(Bitmap b) {
            super(ReaderActivity.this);
            bm = b;
            sgd = new ScaleGestureDetector(getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) { zoomAt(scale * d.getScaleFactor(), d.getFocusX(), d.getFocusY()); return true; }
            });
            gd = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { lastRaw = e.getRawY(); return true; }
                @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                    if (sgd.isInProgress()) return true;
                    if (scale <= 1.01f) {
                        // measured on the screen: the view itself moves under the finger
                        float raw = b.getRawY();
                        if (!Float.isNaN(lastRaw)) dragY += raw - lastRaw;
                        lastRaw = raw;
                        setTranslationY(Math.max(0, dragY));
                        if (imageOverlay != null) imageOverlay.setAlpha(1f - Math.min(.6f, Math.max(0, dragY) / getHeight()));
                        return true;
                    }
                    tx -= dx; ty -= dy; clamp(); invalidate(); return true;
                }
                @Override public boolean onDoubleTap(MotionEvent e) { zoomAt(scale > 1.2f ? 1f : 2.5f, e.getX(), e.getY()); return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent e) { if (scale <= 1.01f) closeImage(); return true; }
            });
        }
        void fit() {
            base = Math.min((float) getWidth() / bm.getWidth(), (float) getHeight() / bm.getHeight());
            tx = (getWidth() - bm.getWidth() * base * scale) / 2f;
            ty = (getHeight() - bm.getHeight() * base * scale) / 2f;
        }
        void zoomAt(float ns, float fx, float fy) {
            ns = Math.max(1f, Math.min(6f, ns));
            float k = ns / scale;
            tx = fx - (fx - tx) * k; ty = fy - (fy - ty) * k;
            scale = ns;
            clamp();
            invalidate();
        }
        void clamp() {
            float w = bm.getWidth() * base * scale, hgt = bm.getHeight() * base * scale;
            tx = w <= getWidth() ? (getWidth() - w) / 2f : Math.max(getWidth() - w, Math.min(0, tx));
            ty = hgt <= getHeight() ? (getHeight() - hgt) / 2f : Math.max(getHeight() - hgt, Math.min(0, ty));
        }
        @Override protected void onSizeChanged(int w, int hh, int ow, int oh) { scale = 1; fit(); }
        @Override protected void onDraw(Canvas c) {
            m.setScale(base * scale, base * scale);
            m.postTranslate(tx, ty);
            c.drawBitmap(bm, m, p);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getPointerCount() > 1) lastRaw = Float.NaN;
            sgd.onTouchEvent(e);
            gd.onTouchEvent(e);
            if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                if (dragY > getHeight() * 0.18f) closeImage();
                else if (dragY != 0) { animate().translationY(0).setDuration(200).start(); if (imageOverlay != null) imageOverlay.animate().alpha(1f).setDuration(200).start(); }
                dragY = 0;
            }
            return true;
        }
    }

    /** The place-in-book slider: an 8dp track with the aurora fill, chapter dots, and a white knob with a soft halo. */
    class Slider extends View {
        float value, drag = -1;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Slider() {
            super(ReaderActivity.this);
            // the knob's shadow is a shadow layer, drawn by the GPU (no software layer redrawn on every move)
            setFocusable(true);
        }
        // a screen reader hears "Place in book, 42%" and can step through it, 5% at a time
        @Override public CharSequence getAccessibilityClassName() { return SeekBar.class.getName(); }
        @Override public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo i) {
            super.onInitializeAccessibilityNodeInfo(i);
            i.setRangeInfo(android.view.accessibility.AccessibilityNodeInfo.RangeInfo.obtain(android.view.accessibility.AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0, 100, Math.round(value * 100)));
            if (value < 0.9995f) i.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            if (value > 0) i.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        }
        @Override public boolean performAccessibilityAction(int action, Bundle args) {
            boolean fwd = action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
            if (!fwd && action != android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return super.performAccessibilityAction(action, args);
            jumpToGlobal(Math.max(0, Math.min(0.9995f, value + (fwd ? 0.05f : -0.05f))));
            return true;
        }
        void setValue(float v) { if (v == value) return; value = v; invalidate(); }
        float pad() { return Ui.dp(14); }
        @Override protected void onDraw(Canvas c) {
            float v = drag >= 0 ? drag : value;
            float l = pad(), r = getWidth() - pad(), cy = getHeight() / 2f, th = Ui.dp(8);
            p.setShader(null);
            p.setColor(Ui.TRACK);
            c.drawRoundRect(l, cy - th / 2, r, cy + th / 2, th, th, p);
            float x = l + (r - l) * v;
            p.setColor(0xFFFFFFFF);   // a shader takes the paint's alpha
            p.setShader(Ui.auroraShader(l, 0, r, 0));
            c.drawRoundRect(l, cy - th / 2, Math.max(x, l + th), cy + th / 2, th, th, p);
            p.setShader(null);
            // chapter dots
            if (sections.size() > 1 && sections.size() < 80) {
                for (int i = 1; i < sections.size(); i++) {
                    float tx = l + (r - l) * cum[i] / (float) total;
                    p.setColor(tx < x ? Ui.alpha(Ui.INK, 0x66) : 0x52FFFFFF);
                    c.drawCircle(tx, cy, Ui.dp(1.2f), p);
                }
            }
            float k = Ui.dp(drag >= 0 ? 15 : 13);
            p.setColor(0x24FFFFFF);
            c.drawCircle(x, cy, k + Ui.dp(6), p);
            p.setColor(0xFFFFFFFF);
            p.setShadowLayer(Ui.dp(6), 0, Ui.dp(2), 0x80000000);
            c.drawCircle(x, cy, k, p);
            p.clearShadowLayer();
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            float v = Math.max(0, Math.min(1, (e.getX() - pad()) / (getWidth() - 2 * pad())));
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                case MotionEvent.ACTION_MOVE:
                    drag = v;
                    Ui.setTextSteady(barPct, Ui.pct(v) + "%");
                    long target = (long) (v * total);
                    int idx = 0;
                    while (idx < sections.size() - 1 && cum[idx + 1] <= target) idx++;
                    String t = titleAt(idx, (target - cum[idx]) / (float) Math.max(1, sections.get(idx).size));
                    Ui.setTextSteady(barChapter, t != null ? t : book.title);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    drag = -1;
                    value = v;
                    jumped();
                    jumpToGlobal(Math.min(v, 0.9995f));
                    invalidate();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    drag = -1;
                    updateBars();
                    return true;
            }
            return true;
        }
    }
}
