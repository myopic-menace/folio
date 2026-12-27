package com.ev.folio;

import android.content.Context;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.util.*;
import java.util.zip.*;

/**
 * A PDF opened as text in the book reader. The reader works on {@link #shown}, a stand-in for the PDF whose places, bookmarks
 * and highlights are places in the text. Every save carries them over to {@link #real}, the PDF in the library, as places on its
 * pages: so both ways of reading show the same marks, and nothing is kept twice.
 */
final class FlowBook {
    final Store st;
    final Store.Book real, shown = new Store.Book();
    final PdfFlow flow;
    /** The first letter on the screen, as the page tells it: -1 until it has. */
    int seenSec = -1, seenAt = -1;
    /** The first letter that is no longer on the screen. */
    int seenEnd = -1;
    /** Where only a picture is on the screen, no letter says where that is: how far on in the section it is instead. */
    float bare = -1;
    /** The picture above the first letter on the screen: its page, and how far down that it stands. Null without one. */
    float[] pic;
    /** The numbers printed on the pages. */
    final PdfNumbers numbers;
    private final Docs.Handle file;
    private ParcelFileDescriptor pfd;
    private PdfRenderer renderer;
    private boolean closed;

    /** Each mark in the text with its marks on the pages; a passage over two pages is two there. */
    private final Map<Store.Highlight, List<Store.Highlight>> marks = new IdentityHashMap<>();
    private final Map<Store.Bookmark, Store.Bookmark> pins = new IdentityHashMap<>();

    static boolean on(Store st, Store.Book b) { return "pdf".equals(b.fmt) && st.prefs.getBoolean("flow_on_" + b.id, false); }
    static void set(Store st, Store.Book b, boolean on) { if (on) st.prefs.edit().putBoolean("flow_on_" + b.id, true).apply(); else st.prefs.edit().remove("flow_on_" + b.id).apply(); }

    /** The words can't be used: locked, or nothing but pictures. The message is for the reader. */
    static final class No extends IOException { No(String s) { super(s); } }

    /** Takes a while the first time a PDF is opened this way; after that it is read from what was kept. */
    static FlowBook open(Context c, Store st, Store.Book b, PdfFlow.Progress p) throws IOException {
        Docs.Handle hd = Docs.file(c, b);
        try {
            File dir = new File(c.getCacheDir(), "flow"), kept = new File(dir, b.id + "-" + hd.file.length() + "-" + Math.max(b.mtime, 0) + "-v" + PdfFlow.VERSION);
            PdfFlow f = null;
            if (kept.isFile()) try (DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(new FileInputStream(kept)), 1 << 16))) { f = PdfFlow.read(in); kept.setLastModified(System.currentTimeMillis()); }
            catch (Exception e) { e.printStackTrace(); }
            if (f == null) {
                PdfInk ink = new PdfInk(hd.file, PdfPass.of(c, b));
                try {
                    if (ink.file.locked) throw new No("This PDF is locked, so its words can't be taken out");
                    f = PdfFlow.make(ink, p);
                } finally { ink.close(); }
                if (!f.worth()) throw new No("This PDF is made of pictures, so there are no words to take out");
                keep(dir, kept, f, b.id);
            }
            return new FlowBook(st, b, f, hd);
        } catch (Throwable e) { hd.close(); if (e instanceof IOException) throw (IOException) e; throw new IOException(e); }
    }

    private static void keep(File dir, File to, PdfFlow f, String id) {
        File part = new File(dir, "part-" + System.nanoTime());
        try {
            dir.mkdirs();
            Deflater quick = new Deflater(Deflater.BEST_SPEED);
            try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(new FileOutputStream(part), quick), 1 << 16))) { f.write(o); }
            finally { quick.end(); }
            File[] l = dir.listFiles();
            if (l != null) {
                Arrays.sort(l, new Comparator<File>() { public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); } });
                int n = 0;
                for (File x : l) if (!x.equals(part) && (x.getName().startsWith(id + "-") || x.getName().startsWith("part-") && x.lastModified() < System.currentTimeMillis() - 3600000 || ++n > 11)) x.delete();
            }
            if (!part.renameTo(to)) part.delete();
        } catch (IOException e) { e.printStackTrace(); part.delete(); }       // no room: made again next time
    }

    private FlowBook(Store st, Store.Book b, PdfFlow f, Docs.Handle hd) {
        this.st = st; real = b; flow = f; file = hd;
        numbers = new PdfNumbers(f.labels, f.w.length);
        shown.id = b.id + "_t";
        shown.title = b.title; shown.author = b.author; shown.fmt = "pdf"; shown.uri = b.uri; shown.file = b.file;
        shown.progress = b.progress; shown.finished = b.finished; shown.opened = b.opened; shown.size = b.size;
    }

    /** Copies the PDF's bookmarks and highlights in, as places in the text. On the main thread, as they may be changed there. */
    void take() {
        shown.bookmarks.clear(); shown.highlights.clear();
        marks.clear(); pins.clear();
        for (Store.Bookmark b : real.bookmarks) {
            Store.Bookmark k = new Store.Bookmark();
            k.pos = b.pos; k.label = b.label; k.progress = b.progress; k.time = b.time; k.at = b.at;
            pins.put(k, b);
            shown.bookmarks.add(k);
        }
        for (Store.Highlight h : real.highlights) {
            Store.Highlight k = new Store.Highlight();
            k.id = h.id; k.text = h.text; k.note = h.note; k.color = h.color; k.time = h.time; k.progress = h.progress;
            int[] at = h.rects == null ? null : flow.under(h.sec, h.rects);
            if (at == null) { int[] p = flow.inText(h.sec, h.rects == null || h.rects.length < 2 ? 0 : h.rects[1]); at = new int[]{p[0], p[1], p[1]}; }    // in a picture: it stays in the list
            k.sec = at[0]; k.start = at[1]; k.end = at[2];
            marks.put(k, new ArrayList<>(Collections.singletonList(h)));
            shown.highlights.add(k);
        }
        Collections.sort(shown.highlights, new Comparator<Store.Highlight>() {
            public int compare(Store.Highlight a, Store.Highlight b) { return a.sec != b.sec ? Integer.compare(a.sec, b.sec) : Integer.compare(a.start, b.start); }
        });
    }

    /** Carries what changed over to the PDF in the library; {@link Store#save} calls it first. */
    void give() {
        for (Iterator<Map.Entry<Store.Highlight, List<Store.Highlight>>> i = marks.entrySet().iterator(); i.hasNext(); ) {
            Map.Entry<Store.Highlight, List<Store.Highlight>> e = i.next();
            Store.Highlight k = e.getKey();
            if (!has(shown.highlights, k)) { for (Store.Highlight h : e.getValue()) real.highlights.remove(h); i.remove(); continue; }
            for (int n = 0; n < e.getValue().size(); n++) { Store.Highlight h = e.getValue().get(n); h.color = k.color; if (n == 0) h.note = k.note; }
        }
        boolean added = false;
        for (Store.Highlight k : shown.highlights) {
            if (marks.containsKey(k)) continue;
            List<Store.Highlight> l = new ArrayList<>();
            String text = k.sec >= 0 && k.sec < flow.sections.size() ? TextIndex.ofHtml(flow.sections.get(k.sec).html) : "";
            List<PdfFlow.Mark> on = flow.marks(k.sec, k.start, Math.min(k.end, text.length()), text);
            if (on.isEmpty()) on = flow.beside(k.sec, k.start, Math.min(k.end, text.length()), text);
            for (PdfFlow.Mark m : on) {
                Store.Highlight h = new Store.Highlight();
                h.id = l.isEmpty() ? k.id : k.id + "-" + (l.size() + 1);
                h.sec = m.page; h.rects = PdfWords.even(m.rects); h.raw = m.raw.length() > 1200 ? m.raw.substring(0, 1200) : m.raw;
                h.fileSize = real.size;
                h.text = on.size() == 1 ? k.text : cut(PdfWords.flat(m.raw));
                h.color = k.color; h.note = l.isEmpty() ? k.note : null; h.time = k.time;
                h.progress = m.page / (float) Math.max(1, flow.w.length);
                h.start = Math.round(h.rects[1] * 4); h.end = h.start + h.raw.length();
                l.add(h);
                real.highlights.add(h);
                added = true;
            }
            marks.put(k, l);
            if (!l.isEmpty()) k.progress = l.get(0).progress;
        }
        if (added) Collections.sort(real.highlights, new Comparator<Store.Highlight>() {
            public int compare(Store.Highlight a, Store.Highlight b) { return a.sec != b.sec ? Integer.compare(a.sec, b.sec) : Integer.compare(a.start, b.start); }
        });
        for (Iterator<Map.Entry<Store.Bookmark, Store.Bookmark>> i = pins.entrySet().iterator(); i.hasNext(); ) {
            Map.Entry<Store.Bookmark, Store.Bookmark> e = i.next();
            boolean there = false;
            for (Store.Bookmark b : shown.bookmarks) there |= b == e.getKey();
            if (!there) { real.bookmarks.remove(e.getValue()); i.remove(); }
        }
        boolean more = false;
        for (Store.Bookmark k : shown.bookmarks) {
            if (pins.containsKey(k)) continue;
            Store.Bookmark b = new Store.Bookmark();
            b.pos = k.pos; b.label = k.label; b.progress = k.progress; b.time = k.time; b.at = k.at;
            real.bookmarks.add(b);
            pins.put(k, b);
            more = true;
        }
        if (more) Collections.sort(real.bookmarks, new Comparator<Store.Bookmark>() { public int compare(Store.Bookmark x, Store.Bookmark y) { return Float.compare(x.progress, y.progress); } });
        if (shown.finished) real.finished = true;
        if (shown.opened > real.opened) real.opened = shown.opened;
    }

    private static boolean has(List<Store.Highlight> l, Store.Highlight h) { for (Store.Highlight x : l) if (x == h) return true; return false; }
    private static String cut(String s) { return s.length() > 1200 ? s.substring(0, 1200) + "…" : s; }

    // ---------------- the place ----------------
    /**
     * The place on the pages the reader was brought to. A screen of text often begins a little before it; as long as they
     * stay on that screen this is where they are, or every change between text and pages would slip back a bit.
     */
    private String came;
    private int cameSec = -1, cameAt = -1;
    /** Set before going to a place: the screen that shows next is the one for it. */
    String asked;

    void seen(int sec, int at, int end) {
        seenSec = sec; seenAt = at; seenEnd = end;
        if (asked != null) { came = asked; cameSec = sec; cameAt = at; asked = null; }
    }

    private boolean there() { return came != null && cameSec == seenSec && cameAt == seenAt; }

    /** The page of the PDF whose words are at the top of the screen, counted from 0. */
    int page() { return there() ? Math.max(0, Math.min(flow.w.length - 1, (int) down(came)[0])) : pic != null ? Math.min(flow.w.length - 1, (int) pic[0]) : seenAt < 0 ? 0 : (int) flow.onPage(seenSec, seenAt)[0]; }

    /** That place as the PDF view writes it: the page, and how far down it. */
    String pos() {
        if (there()) return came;
        float[] p = pic != null ? pic : flow.onPage(seenSec, seenAt);
        int page = Math.min(flow.w.length - 1, (int) p[0]);
        return page + ":" + Math.max(0, (p[1] - 4) / Math.max(1, flow.h[page]));
    }

    static float[] read(String pos) {
        try { String[] a = pos.split(":"); return new float[]{Integer.parseInt(a[0]), Float.parseFloat(a[1])}; } catch (Exception e) { return new float[]{0, 0}; }
    }

    /** Puts the place into the PDF's own entry. False while the page hasn't told where it is. */
    boolean place(float progress) {
        if (seenAt < 0) return false;
        real.pos = pos();
        float[] p = read(real.pos);
        real.where = numbers.place((int) p[0]);
        shown.progress = real.progress = progress;
        real.opened = System.currentTimeMillis();
        // the exact letter too: a line on the page is less exact, and would slip back a little at every opening
        st.prefs.edit().putString("flow_at_" + real.id, real.pos + "|" + seenSec + ":" + seenAt + "|" + bare + "|" + PdfFlow.VERSION).apply();
        return true;
    }

    /** The first letter on the screen, for a bookmark: a line on the page is less exact, and with two columns it may be in the other one. Null when only a picture shows. */
    String letter() { return seenAt < 0 || bare >= 0 || pic != null ? null : PdfFlow.VERSION + "|" + seenSec + ":" + seenAt; }

    /** Where such a letter is, or null when it isn't on the page of that place any more: the file or the way it is read has changed. */
    int[] letter(String at, String pos) {
        try {
            String[] k = at.split("\\|"), a = k[1].split(":");
            int sec = Integer.parseInt(a[0]), i = Integer.parseInt(a[1]);
            if (!k[0].equals(String.valueOf(PdfFlow.VERSION)) || sec < 0 || sec >= flow.sections.size() || i < 0 || i >= flow.sections.get(sec).length) return null;
            // brought to a page, the screen may begin a little before it
            return Math.abs((int) flow.onPage(sec, i)[0] - (int) read(pos)[0]) > 1 ? null : new int[]{sec, i};
        } catch (Exception e) { return null; }
    }

    /** Whether start() knew the exact letter, rather than a place on the PDF's page. */
    boolean kept;

    /** Where to open: section and letter. */
    int[] start() {
        bare = -1;
        kept = false;
        asked = real.pos;
        try {
            String[] k = st.prefs.getString("flow_at_" + real.id, "").split("\\|");
            float[] was = down(k[0]), is = down(real.pos);
            // letters counted by an earlier version may be others now
            if (k.length >= 4 && k[3].equals(String.valueOf(PdfFlow.VERSION)) && was[0] == is[0] && Math.abs(was[1] - is[1]) < 0.035f) {
                float[] a = read(k[1]);
                if (a[0] < flow.sections.size() && a[1] <= flow.sections.get((int) a[0]).length) {
                    kept = true;
                    bare = Float.parseFloat(k[2]);
                    return new int[]{(int) a[0], (int) a[1]};
                }
            }
        } catch (Exception ignored) {}
        return inText(real.pos);
    }

    /** Where the text of a page begins, for a place at its very top: a picture there has no letter to go to. Null for any other place. */
    Object[] top(String pos) {
        float[] p = read(pos == null ? "" : pos);
        if (p[1] > 0.02f || p[1] < -0.02f) return null;
        int page = Math.max(0, Math.min(flow.w.length - 1, (int) p[0])), sec = flow.inText(page, 0)[0];
        String name = "pg" + (page + 1);
        for (int s = sec; s >= Math.max(0, sec - 1); s--) if (flow.sections.get(s).html.contains("id=\"" + name + "\"")) return new Object[]{s, name};
        return null;
    }

    /**
     * A place as a page and how far down it. The PDF view counts from the page that fills most of the screen: "5:-0.4" is
     * the last part of page 4, still at the top. The gap between two pages, a fiftieth of one, isn't known here.
     */
    float[] down(String pos) {
        float[] p = read(pos == null ? "" : pos);
        int page = Math.max(0, Math.min(flow.w.length - 1, (int) p[0]));
        while (p[1] < -0.02f && page > 0) {
            float tall = flow.h[page] / Math.max(1, flow.w[page]), above = flow.h[page - 1] / Math.max(1, flow.w[page - 1]);
            p[1] = Math.min(1, 1 + p[1] * tall / Math.max(0.01f, above));
            page--;
        }
        p[0] = page;
        return p;
    }

    /** The place a bookmark leads to. One made on the pages is for the whole page, so it leads to its top when that was lower on the screen. */
    static String place(Store.Bookmark b) { float[] p = read(b.pos); return p[1] < 0 ? (int) p[0] + ":0" : b.pos; }

    /** Is this bookmark on the screen? A page of the PDF is several screens of text. */
    boolean shows(Store.Bookmark b) {
        if (seenAt < 0) return false;
        if (b.at == null && pos().equals(b.pos)) return true;       // a screen with only a picture has no letter
        int[] at = b.at == null ? null : letter(b.at, b.pos);
        if (at == null) at = inText(place(b));
        return at[0] == seenSec && at[1] >= seenAt && at[1] < seenEnd;
    }

    int[] inText(String pos) {
        float[] p = down(pos);
        int page = Math.max(0, Math.min(flow.w.length - 1, (int) p[0]));
        return flow.inText(page, p[1] <= 0.01f ? 0 : p[1] * flow.h[page]);
    }

    // ---------------- pictures ----------------
    /** A part of a page, as asked for by the text: "3/72.0_100.5_300.0_250.0.png". Drawings come without their white paper. */
    byte[] picture(String name, int wide) throws IOException {
        boolean ink = name.endsWith(".png");
        Bitmap bm = part(name, wide);
        if (ink) clear(bm);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        bm.compress(ink ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 90, o);
        bm.recycle();
        return o.toByteArray();
    }

    Bitmap part(String name, int wide) throws IOException {
        int page = Integer.parseInt(name.substring(0, name.indexOf('/')));
        String[] a = name.substring(name.indexOf('/') + 1, name.lastIndexOf('.')).split("_");
        float x0 = Float.parseFloat(a[0]), y0 = Float.parseFloat(a[1]), x1 = Float.parseFloat(a[2]), y1 = Float.parseFloat(a[3]);
        synchronized (this) {
            if (closed) throw new IOException("closed");
            if (renderer == null) { pfd = ParcelFileDescriptor.open(file.file, ParcelFileDescriptor.MODE_READ_ONLY); renderer = PdfPass.open(pfd, PdfPass.of(st.ctx, real)); }
            PdfRenderer.Page g = renderer.openPage(page);
            try {
                // the page's size in whole points may be a little off from the one the places were counted in
                float fit = g.getWidth() / Math.max(1, flow.w[page]), z = Math.max(1f, Math.min(5f, wide / Math.max(1, x1 - x0)));
                z = Math.min(z, (float) Math.sqrt(9e6 / Math.max(1, (x1 - x0) * (y1 - y0))));
                Bitmap bm = Bitmap.createBitmap(Math.max(1, Math.round((x1 - x0) * z)), Math.max(1, Math.round((y1 - y0) * z)), Bitmap.Config.ARGB_8888);
                bm.eraseColor(Color.WHITE);
                Matrix m = new Matrix();
                m.setScale(z / fit, z / fit);
                m.postTranslate(-x0 * z, -y0 * z);
                g.render(bm, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return bm;
            } finally { g.close(); }
        }
    }

    /** White becomes clear and grey half clear, so that a drawing stands on the reader's own page. */
    static void clear(Bitmap bm) {
        int w = bm.getWidth(), h = bm.getHeight();
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            bm.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int c = row[x], r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255, low = Math.min(r, Math.min(g, b)), a = 255 - low;
                row[x] = a == 0 ? 0 : a << 24 | (r - low) * 255 / a << 16 | (g - low) * 255 / a << 8 | (b - low) * 255 / a;
            }
            bm.setPixels(row, 0, w, 0, y, w, 1);
        }
    }

    synchronized void close() {
        closed = true;
        try { if (renderer != null) renderer.close(); else if (pfd != null) pfd.close(); } catch (Exception ignored) {}
        renderer = null;
        file.close();
    }
}
