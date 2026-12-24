package com.ev.folio;

import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.Point;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.content.PdfPageTextContent;
import android.graphics.pdf.models.PageMatchBounds;
import android.graphics.pdf.models.selection.PageSelection;
import android.graphics.pdf.models.selection.SelectionBoundary;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import java.util.*;
import java.util.concurrent.*;

/**
 * The words of a PDF: finding them, and picking them with a finger. Android can read them since version 15 (API 35).
 * It has its own copy of the document on its own thread, so pages keep being drawn while a long PDF is searched. All
 * places are in points from the top left of the page, the measure PdfRenderer uses.
 */
@TargetApi(35)
public final class PdfText {
    /** Whether this phone can read the words of a PDF at all. */
    static boolean available() { return Build.VERSION.SDK_INT >= 35; }

    /** Some words on a page: how they read, their boxes (four numbers each) and the points where they start and end. */
    public static final class Sel {
        public int page;
        public String raw, text;
        public float[] rects;
        public int ax, ay, bx, by;
    }

    public static final class Hit extends TextIndex.Hit { public float[] rects; }

    public interface Got<T> { void got(T t); }

    final Context ctx;
    final Store.Book book;
    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    PdfRenderer doc;
    PdfRenderer.Page open;
    boolean failed;
    volatile boolean closed;

    PdfText(Context c, Store.Book b) { ctx = c.getApplicationContext(); book = b; }

    void run(Runnable r) {
        if (closed) return;
        try { worker.execute(r); } catch (RejectedExecutionException e) { /* closed this very moment */ }
    }

    <T> void tell(final Got<T> to, final T what) { main.post(new Runnable() { public void run() { if (!closed) to.got(what); } }); }

    /** The page, kept open until another one is asked for: dragging a handle asks for the same one many times. */
    private PdfRenderer.Page page(int i) throws Exception {
        if (doc == null) {
            if (failed || closed) return null;
            try {
                ParcelFileDescriptor pfd = Docs.pfd(ctx, book);
                try { doc = PdfPass.open(ctx, book, pfd); } catch (Exception e) { pfd.close(); throw e; }
            } catch (Exception e) { failed = true; throw e; }
        }
        if (open != null && open.getIndex() == i) return open;
        if (open != null) { open.close(); open = null; }
        if (i < 0 || i >= doc.getPageCount()) return null;
        return open = doc.openPage(i);
    }

    static float[] boxes(List<RectF> l) {
        float[] r = new float[l.size() * 4];
        int n = 0;
        for (RectF b : l) if (b.width() > 0 && b.height() > 0) { r[n++] = b.left; r[n++] = b.top; r[n++] = b.right; r[n++] = b.bottom; }
        return Arrays.copyOf(r, n);
    }

    /** Null when there are no words there (Android throws where it has nothing to give). */
    private Sel select(int i, SelectionBoundary from, SelectionBoundary to) {
        try {
            PdfRenderer.Page p = page(i);
            PageSelection s = p == null ? null : p.selectContent(from, to);
            if (s == null || s.getSelectedTextContents().isEmpty()) return null;
            PdfPageTextContent c = s.getSelectedTextContents().get(0);
            Sel r = new Sel();
            r.page = i;
            r.raw = c.getText();
            r.text = PdfWords.flat(r.raw).trim();
            r.rects = boxes(c.getBounds());
            if (r.rects.length == 0) return null;
            Point a = s.getStart().getPoint(), b = s.getStop().getPoint();
            int n = r.rects.length;
            r.ax = a != null ? a.x : Math.round(r.rects[0]); r.ay = a != null ? a.y : Math.round(r.rects[3]);
            r.bx = b != null ? b.x : Math.round(r.rects[n - 2]); r.by = b != null ? b.y : Math.round(r.rects[n - 1]);
            return r;
        } catch (Throwable e) { return null; }
    }

    /** From one point to the other, whichever comes first. */
    void select(final int i, final int ax, final int ay, final int bx, final int by, final Got<Sel> to) {
        run(new Runnable() { public void run() { tell(to, select(i, new SelectionBoundary(new Point(ax, ay)), new SelectionBoundary(new Point(bx, by)))); } });
    }

    /** The word at a point. A finger on a hyphen or the space between two words means the word beside it. */
    void word(final int i, final int x, final int y, final Got<Sel> to) {
        run(new Runnable() { public void run() {
            Sel s = null;
            for (int dx : new int[]{0, -5, 5, -9, 9}) {
                SelectionBoundary at = new SelectionBoundary(new Point(Math.max(0, x + dx), y));
                s = select(i, at, at);
                if (s != null) break;
            }
            tell(to, s);
        } });
    }

    private Sel between(int i, int from, int to) { return from >= to ? null : select(i, new SelectionBoundary(from), new SelectionBoundary(to)); }

    /** Everything written on the page. */
    private String text(int i) {
        try {
            PdfRenderer.Page p = page(i);
            StringBuilder sb = new StringBuilder();
            if (p != null) for (PdfPageTextContent c : p.getTextContents()) sb.append(c.getText());
            return sb.toString();
        } catch (Throwable e) { return ""; }
    }

    /** The links of a page as Android knows them: for a PDF whose text is locked, which PdfLinks can't read. */
    void links(final int i, final Got<List<PdfLinks.Link>> to) {
        run(new Runnable() { public void run() {
            List<PdfLinks.Link> out = new ArrayList<>();
            try {
                PdfRenderer.Page p = page(i);
                float w = p.getWidth(), h = p.getHeight();
                for (android.graphics.pdf.content.PdfPageLinkContent c : p.getLinkContents()) {
                    PdfLinks.Link l = new PdfLinks.Link();
                    l.url = PdfLinks.address(c.getUri().toString());
                    l.boxes = parts(boxes(c.getBounds()), w, h);
                    if (l.url != null) out.add(l);
                }
                for (android.graphics.pdf.content.PdfPageGotoLinkContent c : p.getGotoLinks()) {
                    PdfLinks.Link l = new PdfLinks.Link();
                    l.page = c.getDestination().getPageNumber();
                    l.y = Math.min(1, c.getDestination().getYCoordinate() / h);
                    l.boxes = parts(boxes(c.getBounds()), w, h);
                    if (l.page < doc.getPageCount()) out.add(l);
                }
            } catch (Throwable ignored) {}
            tell(to, out);
        } });
    }

    private static float[] parts(float[] b, float w, float h) {
        for (int k = 0; k < b.length; k++) b[k] /= k % 2 == 0 ? w : h;
        return b;
    }

    void hasText(final int i, final Got<Boolean> to) { run(new Runnable() { public void run() { tell(to, !text(i).trim().isEmpty()); } }); }

    private List<PageMatchBounds> matches(int i, String q) {
        try {
            PdfRenderer.Page p = page(i);
            if (p != null && !q.isEmpty()) return p.searchText(q);
        } catch (Throwable ignored) {}
        return Collections.emptyList();
    }

    /** What one page has: its matches in reading order, and whether there are any words on it (only looked at when asked). */
    static final class Found { List<Hit> hits = new ArrayList<>(); boolean text; }

    Found search(int i, String query, int max, boolean askText) {
        Found f = new Found();
        TreeMap<Integer, PageMatchBounds> at = new TreeMap<>();
        for (String v : PdfWords.variants(query)) for (PageMatchBounds m : matches(i, v)) if (!at.containsKey(m.getTextStartIndex())) at.put(m.getTextStartIndex(), m);
        for (Map.Entry<Integer, PageMatchBounds> e : at.entrySet()) {
            if (f.hits.size() >= max) break;
            int start = e.getKey();
            Hit h = new Hit();
            h.section = i;
            h.start = start;
            h.rects = PdfWords.even(boxes(e.getValue().getBounds()));
            Sel before = between(i, Math.max(0, start - 60), start), from = between(i, start, start + query.length() + 100);
            PdfWords.quote(h, before == null ? "" : before.raw, from == null ? query : from.raw, query);
            f.hits.add(h);
        }
        f.text = !f.hits.isEmpty() || askText && !text(i).trim().isEmpty();
        return f;
    }

    private static boolean touch(float[] a, float[] b) {
        return a.length >= 4 && b.length >= 4 && a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3];
    }

    /** Where a passage starts, as a count of characters on its page, or -1. The phone knows but doesn't say, so its first words are looked up. */
    int startOf(Sel s) {
        for (PageMatchBounds m : matches(s.page, PdfWords.firstPiece(s.raw))) if (touch(boxes(m.getBounds()), s.rects)) return m.getTextStartIndex();
        return -1;
    }

    /** Fills in where the highlight starts and ends in its page's text, which puts highlights in reading order. */
    void place(final Sel s, final Store.Highlight h, final Got<Store.Highlight> to) {
        run(new Runnable() { public void run() {
            int at = startOf(s);
            if (at >= 0) { h.start = at; h.end = at + s.raw.replace("-\r\n", "-").length(); }
            tell(to, h);
        } });
    }

    /**
     * The file is no longer the one these were marked in: finds each one's words again, on its own page or the
     * nearest page that has them. What is saved doesn't change; words that are gone stay marked where they were.
     */
    void whereNow(final List<Store.Highlight> list, final int pages, final Runnable then) {
        for (final Store.Highlight h : list) run(new Runnable() { public void run() {
            String piece = PdfWords.firstPiece(h.raw == null ? h.text : h.raw);
            if (piece.length() < 3) return;
            for (int d = 0; d < pages && !closed; d++) for (int side = 0; side < (d == 0 ? 1 : 2); side++) {
                int i = h.sec + (side == 0 ? d : -d);
                if (i < 0 || i >= pages) continue;
                PageMatchBounds best = null;
                for (PageMatchBounds m : matches(i, piece)) {
                    if (d == 0 && touch(boxes(m.getBounds()), h.rects)) return;        // still there
                    if (best == null || Math.abs(m.getTextStartIndex() - h.start) < Math.abs(best.getTextStartIndex() - h.start)) best = m;
                }
                if (best == null) continue;
                Sel s = between(i, best.getTextStartIndex(), best.getTextStartIndex() + Math.max(1, h.end - h.start));
                final float[] now = PdfWords.even(s == null ? boxes(best.getBounds()) : s.rects);
                final int page = i;
                main.post(new Runnable() { public void run() { h.nowPage = page; h.nowRects = now; if (!closed) then.run(); } });
                return;
            }
        } });
    }

    void close() {
        if (closed) return;
        closed = true;
        worker.execute(new Runnable() { public void run() {
            try { if (open != null) open.close(); if (doc != null) doc.close(); } catch (Exception ignored) {}
        } });
        worker.shutdown();
    }
}
