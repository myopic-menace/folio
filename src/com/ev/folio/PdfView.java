package com.ev.folio;

import android.content.Context;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.LruCache;
import android.view.*;
import android.widget.OverScroller;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Continuous vertical PDF view with pinch / double-tap zoom, rendered with the platform PdfRenderer. */
public class PdfView extends View {
    public interface Listener { void onReady(int count); void onPage(int page, int count); void onTap(); void onError(boolean locked);
        /** A highlight was tapped; words were picked (null: no longer), or are being picked right now. */
        void onHighlight(Store.Highlight h); void onSelect(PdfText.Sel s, boolean moving); void onNoWords(int page);
        void onLink(PdfLinks.Link l); }

    final Store.Book book;
    final Listener listener;
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    final Handler main = new Handler(Looper.getMainLooper());
    PdfRenderer renderer;
    ParcelFileDescriptor pfd;
    float[] pw, ph;     // page size in points
    float[] tops, hs;   // layout at zoom 1, in px
    int count;
    float contentH;
    float zoom = 1f, sx, sy;
    int padTop, padBottom;
    float gap;
    boolean night;
    int curPage = -1;
    int pendingPage = -1;
    float pendingOff;
    final Set<String> queued = Collections.synchronizedSet(new HashSet<String>());
    final LruCache<String, Bitmap> cache;
    final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    final Paint pagePaint = new Paint();
    final RectF r = new RectF();
    final Rect src = new Rect();
    final OverScroller scroller;
    final GestureDetector gd;
    final ScaleGestureDetector sgd;
    boolean scaling;
    /** This touch stopped a gliding page; how far the finger has gone; whether it only goes up and down. */
    boolean stopped, straight;
    float goneX, goneY;
    /** How the PDF was left: zoomed in, and how far to the side (as a part of the whole width). */
    float startX = -1;
    /** The place on the screen was come to by turning pages, not by a jump (the slider, contents, a search result). */
    boolean byHand;
    ValueAnimatorLite zoomAnim;
    volatile boolean closed;
    /** Uniform crop (fractions of the page: left, top, right, bottom) when auto-crop is on. */
    volatile float cl, ct, cr = 1, cb = 1;
    boolean cropOn;
    float warmth;
    Runnable onCropReady;
    /** The words of the document, or null on phones that can't read them. */
    PdfText text;

    public PdfView(Context c, Store.Book b, Listener l) {
        super(c);
        book = b;
        listener = l;
        gap = Ui.dp(8);
        int mem = (int) Math.min(Runtime.getRuntime().maxMemory() / 4, 160L * 1024 * 1024);
        cache = new LruCache<String, Bitmap>(mem) {
            @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
        };
        scroller = new OverScroller(c);
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) {
                stopped = !scroller.isFinished();
                scroller.forceFinished(true);
                goneX = goneY = 0;
                straight = true;
                return true;
            }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (scaling) { straight = false; return true; }
                byHand = true;
                // reading down a page that is zoomed in: a thumb's slant doesn't push the lines sideways
                goneX += Math.abs(dx); goneY += Math.abs(dy);
                if (straight && goneX > Ui.dp(12) && goneX > goneY * 0.5f) straight = false;
                scrollByPx(straight ? 0 : dx, dy);
                return true;
            }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                scroller.fling((int) sx, (int) sy, straight ? 0 : (int) -vx, (int) -vy, 0, (int) maxX(), 0, (int) maxY());
                postInvalidateOnAnimation();
                return true;
            }
            @Override public boolean onSingleTapUp(MotionEvent e) {
                if (sel != null) clearSelection();
                else if (!stopped) { tapDone = false; return true; }
                tapDone = true;         // it let go of the words, or stopped a page that was still gliding
                return true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (tapDone) { tapDone = false; return true; }
                PdfLinks.Link link = linkAt(e.getX(), e.getY());
                if (link != null) { listener.onLink(link); return true; }       // inside a highlight too, as in books
                Store.Highlight hl = highlightAt(e.getX(), e.getY());
                if (hl != null) listener.onHighlight(hl); else listener.onTap();
                return true;
            }
            @Override public void onLongPress(MotionEvent e) { if (!scaling) pickWord(e.getX(), e.getY()); }
            @Override public boolean onDoubleTap(MotionEvent e) {
                animateZoom(zoom > 1.3f ? 1f : 2.5f, e.getX(), e.getY());
                return true;
            }
        });
        sgd = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector d) { scaling = true; return true; }
            @Override public boolean onScale(ScaleGestureDetector d) { zoomAround(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY()); return true; }
            @Override public void onScaleEnd(ScaleGestureDetector d) { scaling = false; requestVisible(); }
        });
        pagePaint.setColor(0xFFFFFFFF);
        worker.execute(new Runnable() { public void run() { openDoc(); } });
    }

    /** Hands work to the background; once the screen has closed there is nobody to do it for. */
    void background(Runnable work) {
        if (closed) return;
        try { worker.execute(work); } catch (RejectedExecutionException e) { /* closed this very moment */ }
    }

    void openDoc() {
        if (closed) return;
        try {
            pfd = Docs.pfd(getContext(), book);
            renderer = PdfPass.open(getContext(), book, pfd);
            final int n = renderer.getPageCount();
            realW = new float[n]; realH = new float[n];
            final boolean kept = readSizes();
            // reading every page of a thick book takes seconds: the first pages and those at the saved place now, the others behind it
            int at = Math.max(0, pendingPage);
            for (int i = 0; !kept && i < n; i++) if (n <= 40 || i < 3 || Math.abs(i - at) < 5) { if (closed) return; size(i); }
            int good = good();
            for (int i = 0; good < 0 && i < n; i++) { if (closed) return; size(i); good = good(); }
            if (good < 0 && badPage != null) throw badPage;
            final float[][] all = filled();
            main.post(new Runnable() { public void run() {
                if (closed) return;
                pw = all[0]; ph = all[1]; count = n;
                relayout();
                listener.onReady(n);
                if (cropOn) setCrop(true);
                if (!kept) background(new Runnable() { public void run() { sizeRest(0); } });
            } });
        } catch (final Throwable e) {
            e.printStackTrace();
            // the file opened, but Android refuses its contents: that is a password
            final boolean locked = e instanceof SecurityException && pfd != null;
            main.post(new Runnable() { public void run() { if (!closed) listener.onError(locked); } });
        }
    }

    // ---------------- how large each page is ----------------
    /** Read from the pages themselves, only touched by the worker: 0 not looked at yet, -1 a damaged page. */
    float[] realW, realH;
    private RuntimeException badPage;

    /** Looks at one page. One damaged page stays blank, the others can be read. */
    private void size(int i) {
        if (realW[i] != 0) return;
        try (PdfRenderer.Page p = renderer.openPage(i)) { realW[i] = Math.max(1, p.getWidth()); realH[i] = Math.max(1, p.getHeight()); }
        catch (RuntimeException e) { badPage = e; realW[i] = -1; }
    }

    private int good() { for (int i = 0; i < realW.length; i++) if (realW[i] > 0) return i; return -1; }

    /** Every page has a size: one that isn't known has that of the page before. */
    private float[][] filled() {
        float[] w = realW.clone(), h = realH.clone();
        int good = good();
        for (int i = 0; i < w.length; i++) if (w[i] <= 0) { int like = i > 0 ? i - 1 : good; w[i] = w[like]; h[i] = h[like]; }
        return new float[][]{w, h};
    }

    /** The other pages, a few at a time so that pages to be drawn come first. */
    private void sizeRest(int from) {
        long until = android.os.SystemClock.uptimeMillis() + 30;
        int i = from;
        for (; i < realW.length && !closed && android.os.SystemClock.uptimeMillis() <= until; i++) size(i);
        if (closed) return;
        if (i < realW.length) { final int next = i; background(new Runnable() { public void run() { sizeRest(next); } }); return; }
        useSizes();
        writeSizes();
    }

    private void useSizes() {
        final float[][] all = filled();
        main.post(new Runnable() { public void run() {
            if (closed || pw == null || Arrays.equals(pw, all[0]) && Arrays.equals(ph, all[1])) return;
            pw = all[0]; ph = all[1];
            relayout();
        } });
    }

    /** Kept between openings, for as long as the file is the same one. */
    static File sizesFile(Context c, String id) { return new File(c.getCacheDir(), "pdfsizes/" + id); }
    private long stamp() {
        try { android.system.StructStat s = android.system.Os.fstat(pfd.getFileDescriptor()); if (s.st_size > 0) return s.st_size * 31 + s.st_mtime; } catch (Exception ignored) {}
        return book.size;
    }

    private boolean readSizes() {
        File f = sizesFile(getContext(), book.id);
        if (!f.exists()) return false;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            if (in.readLong() != stamp() || in.readInt() != realW.length) return false;
            float[] w = new float[realW.length], h = new float[w.length];
            for (int i = 0; i < w.length; i++) { w[i] = in.readFloat(); h[i] = in.readFloat(); if (!(w[i] >= 1 && h[i] >= 1)) return false; }
            realW = w; realH = h;
            return true;
        } catch (IOException e) { return false; }
    }

    private void writeSizes() {
        File f = sizesFile(getContext(), book.id);
        f.getParentFile().mkdirs();
        float[][] all = filled();
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(f)))) {
            out.writeLong(stamp()); out.writeInt(all[0].length);
            for (int i = 0; i < all[0].length; i++) { out.writeFloat(all[0][i]); out.writeFloat(all[1][i]); }
        } catch (IOException e) { f.delete(); }
    }

    /** Before the first layout: the zoom and the sideways place it had when it was closed. */
    void startAt(float z, float x) { if (z >= 1 && z <= 4 && x >= 0 && x < 1) { zoom = z; startX = x; } }

    public void setPads(int top, int bottom) {
        if (top == padTop && bottom == padBottom) return;       // showing the menu asks again with the same numbers: no reason to draw every page anew
        padTop = top; padBottom = bottom;
        relayout();
    }

    public void setNight(boolean n) { night = n; applyFilters(); }

    /** 0..1: pull blue out of the page, like the reader's warm tint. */
    public void setWarmth(float w) { warmth = w; applyFilters(); }

    void applyFilters() {
        ColorMatrix cm = new ColorMatrix();
        if (night) {
            // map white -> #0E131B, black -> #D6DEE8 (soft inverted)
            cm.set(new float[]{
                    -0.786f, 0, 0, 0, 214,
                    0, -0.796f, 0, 0, 222,
                    0, 0, -0.804f, 0, 232,
                    0, 0, 0, 1, 0});
        }
        if (warmth > 0) {
            ColorMatrix w = new ColorMatrix();
            w.setScale(1f, 1f - 0.10f * warmth, 1f - 0.42f * warmth, 1f);
            cm.postConcat(w);
        }
        boolean identity = !night && warmth <= 0;
        bmpPaint.setColorFilter(identity ? null : new ColorMatrixColorFilter(cm));
        int page = night ? 0xFF0E131B : 0xFFFFFFFF;
        if (warmth > 0) {
            int r = 255, g = 255, b = 255;
            if (night) { r = 0x0E; g = 0x13; b = 0x1B; }
            else { g = (int) (255 * (1 - 0.10f * warmth)); b = (int) (255 * (1 - 0.42f * warmth)); }
            page = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        pagePaint.setColor(page);
        invalidate();
    }

    /** Auto-crop white margins: one crop for the whole document, measured on a few sample pages. */
    public void setCrop(boolean on) {
        cropOn = on;
        if (!on) { cl = ct = 0; cr = cb = 1; relayout(); return; }
        if (renderer == null || pw == null) return;   // measured once the document is open
        background(new Runnable() { public void run() {
            final float[] box = measureCrop();
            main.post(new Runnable() { public void run() {
                if (!cropOn) return;
                cl = box[0]; ct = box[1]; cr = box[2]; cb = box[3];
                relayout();
                if (onCropReady != null) onCropReady.run();
            } });
        } });
    }

    float[] measureCrop() {
        int n = count;
        LinkedHashSet<Integer> sample = new LinkedHashSet<>();
        for (int i : new int[]{1, 2, 3, n / 3, n / 2, (2 * n) / 3, n - 2}) if (i > 0 && i < n) sample.add(i);
        if (sample.isEmpty()) sample.add(0);
        float l = 1, t = 1, r = 0, b = 0;
        for (int i : sample) {
            if (closed) break;
            try (PdfRenderer.Page p = renderer.openPage(i)) {
                int w = 240, h = Math.max(1, Math.round(240f * p.getHeight() / p.getWidth()));
                Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bm.eraseColor(Color.WHITE);
                p.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                int[] px = new int[w * h];
                bm.getPixels(px, 0, w, 0, 0, w, h);
                bm.recycle();
                int x0 = w, y0 = h, x1 = -1, y1 = -1;
                for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                    int c = px[y * w + x];
                    int lum = (((c >> 16) & 255) * 3 + ((c >> 8) & 255) * 6 + (c & 255)) / 10;
                    if (lum < 232) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y; }
                }
                if (x1 < 0) continue;   // blank page
                l = Math.min(l, x0 / (float) w); r = Math.max(r, (x1 + 1) / (float) w);
                t = Math.min(t, y0 / (float) h); b = Math.max(b, (y1 + 1) / (float) h);
            } catch (Throwable ignored) {}      // a page that can't be drawn doesn't count
        }
        if (r <= l || b <= t) return new float[]{0, 0, 1, 1};
        float m = 0.025f;   // keep a little breathing room
        l = Math.max(0, l - m); t = Math.max(0, t - m); r = Math.min(1, r + m); b = Math.min(1, b + m);
        if ((r - l) * (b - t) > 0.92f) return new float[]{0, 0, 1, 1};
        return new float[]{l, t, r, b};
    }

    float cw(int i) { return pw[i] * (cr - cl); }
    float ch(int i) { return ph[i] * (cb - ct); }

    void relayout() {
        if (pw == null || getWidth() == 0) return;
        int keepPage = curPage >= 0 ? curPage : 0;
        float keepOff = curPage >= 0 ? pageOffset() : 0;
        if (pendingPage >= 0) { keepPage = pendingPage; keepOff = pendingOff; pendingPage = -1; }
        float W = getWidth();
        tops = new float[count];
        hs = new float[count];
        float y = padTop;
        for (int i = 0; i < count; i++) {
            tops[i] = y;
            hs[i] = W * ch(i) / cw(i);
            y += hs[i] + gap;
        }
        contentH = y - gap + padBottom;
        cache.evictAll();
        if (startX >= 0) { sx = startX * W * zoom; startX = -1; }
        boolean was = byHand;
        goToPage(keepPage, keepOff);
        byHand = was;
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { relayout(); }

    float maxX() { return Math.max(0, getWidth() * zoom - getWidth()); }
    float maxY() { return Math.max(0, contentH * zoom - getHeight()); }

    void clamp() {
        sx = Math.max(0, Math.min(maxX(), sx));
        sy = Math.max(0, Math.min(maxY(), sy));
    }

    void scrollByPx(float dx, float dy) {
        sx += dx; sy += dy;
        clamp();
        changed();
    }

    void zoomAround(float nz, float fx, float fy) {
        nz = Math.max(1f, Math.min(4f, nz));
        float cx = (sx + fx) / zoom, cy = (sy + fy) / zoom;
        zoom = nz;
        sx = cx * zoom - fx;
        sy = cy * zoom - fy;
        clamp();
        changed();
    }

    void animateZoom(final float target, final float fx, final float fy) {
        final float from = zoom;
        if (zoomAnim != null) zoomAnim.cancel();
        zoomAnim = new ValueAnimatorLite(220) {
            @Override void step(float t) {
                zoomAround(from + (target - from) * t, fx, fy);
                if (t >= 1f) requestVisible();
            }
        };
        zoomAnim.start(this);
    }

    public void goToPage(int page, float offset) {
        byHand = false;
        zoomStop();         // a page still gliding would carry on from where it was, away from this one
        if (tops == null) { pendingPage = page; pendingOff = offset; return; }
        page = Math.max(0, Math.min(count - 1, page));
        // the top of a page shows a sliver of the gap above it; a place further down comes back exactly where it was
        sy = (tops[page] + offset * hs[page] - (offset != 0 ? 0 : page == 0 ? padTop : Ui.dp(4))) * zoom;
        clamp();
        changed();
    }

    void changed() {
        int p = pageAt(sy / zoom + getHeight() * 0.3f / zoom);
        // slides: several fit on the screen, and the one at the top is the one being looked at while half of it shows
        int first = pageAt(sy / zoom);
        if (tops != null && first < p && tops[first] + hs[first] * 0.5f >= sy / zoom) p = first;
        if (sy >= maxY() - 1 && count > 0) p = count - 1;
        if (p != curPage) { curPage = p; listener.onPage(p, count); }
        invalidate();
        if (sel != null && drag == 0 && selMoved != null) selMoved.run();
        if (!scaling) requestVisible();
    }

    int pageAt(float y) {
        if (tops == null) return 0;
        int lo = 0, hi = count - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (tops[mid] <= y) lo = mid; else hi = mid - 1;
        }
        return lo;
    }

    public int currentPage() { return Math.max(0, curPage); }

    /**
     * How far down the current page the top of the screen is, as a part of its height. Below 0 while the end of the page before
     * is still at the top (the current page is the one a third of the way down): without that, a PDF came back up to a third of a screen further on.
     */
    public float pageOffset() {
        if (tops == null || curPage < 0 || hs[curPage] <= 0) return 0;
        float top = sy / zoom;
        return Math.max(-20, Math.min(1, (top - tops[curPage]) / hs[curPage]));
    }

    public float progress() {
        if (count == 0 || tops == null) return count <= 1 ? 1 : 0;
        if (contentH <= getHeight()) return 1f;       // all of it is on the screen
        if (sy >= maxY() - 1) return 1f;
        return Math.max(0, Math.min(1, (currentPage() + pageOffset()) / count));
    }

    @Override public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            sx = scroller.getCurrX();
            sy = scroller.getCurrY();
            clamp();
            changed();
            postInvalidateOnAnimation();
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (dragHandles(e)) return true;
        sgd.onTouchEvent(e);
        gd.onTouchEvent(e);
        if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) requestVisible();
        return true;
    }

    int tierWidth() {
        int W = getWidth();
        float z = Math.min(zoom, 2.2f);
        int tier = z > 1.6f ? 2 : z > 1.05f ? 1 : 0;
        float mul = tier == 0 ? 1f : tier == 1 ? 1.6f : 2.2f;
        return Math.round(W * mul);
    }

    @Override protected void onDraw(Canvas c) {
        if (tops == null) return;
        float top = sy / zoom, bottom = (sy + getHeight()) / zoom;
        int first = pageAt(top);
        int want = tierWidth();
        for (int i = first; i < count && tops[i] < bottom; i++) {
            r.set(-sx, tops[i] * zoom - sy, getWidth() * zoom - sx, (tops[i] + hs[i]) * zoom - sy);
            c.drawRect(r, pagePaint);
            Bitmap b = cache.get(i + "@" + want);
            if (b == null) b = best(i);
            if (b != null && !b.isRecycled()) {
                src.set(0, 0, b.getWidth(), b.getHeight());
                c.drawBitmap(b, src, r, bmpPaint);
            }
            drawMarks(c, i);
        }
        drawHandles(c);
    }

    // ---------------- highlights, search results and picked words ----------------

    /** One path for all boxes of a passage, so that lines standing close don't get a darker band where their boxes meet. */
    final Path marks = new Path();
    final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** The search results on the page they are on, and the one that is being looked at. */
    List<PdfText.Hit> hits = Collections.emptyList();
    PdfText.Hit hit;

    /** The accent is nearly white, so on white pages the teal of the Paper theme stands in for it, as in books. */
    int accent() { return night ? Ui.ACCENT : Color.parseColor(ReaderActivity.THEMES[3][3]); }

    float toX(int i, float x) { return (x - cl * pw[i]) / cw(i) * getWidth() * zoom - sx; }
    float toY(int i, float y) { return (tops[i] + (y - ct * ph[i]) / ch(i) * hs[i]) * zoom - sy; }
    int fromX(int i, float vx) { return Math.round(Math.max(0, Math.min(pw[i], (vx + sx) / zoom / getWidth() * cw(i) + cl * pw[i]))); }
    int fromY(int i, float vy) { return Math.round(Math.max(0, Math.min(ph[i], ((vy + sy) / zoom - tops[i]) / hs[i] * ch(i) + ct * ph[i]))); }

    /**
     * Colours the words the way a marker does: on a white page the ink stays black (multiply), on a dark one the light
     * letters stay light (screen). The strengths are the book reader's.
     */
    void wash(Canvas c, int page, float[] b, int color, float strength) {
        marks.rewind();
        float round = Ui.dp(2);
        for (int k = 0; k + 3 < b.length; k += 4) marks.addRoundRect(toX(page, b[k]), toY(page, b[k + 1]), toX(page, b[k + 2]), toY(page, b[k + 3]), round, round, Path.Direction.CW);
        int from = night ? 0 : 255;
        mark.setStyle(Paint.Style.FILL);
        mark.setColor(Color.rgb(Math.round(from + (Color.red(color) - from) * strength), Math.round(from + (Color.green(color) - from) * strength), Math.round(from + (Color.blue(color) - from) * strength)));
        mark.setBlendMode(night ? BlendMode.SCREEN : BlendMode.MULTIPLY);
        c.drawPath(marks, mark);
        mark.setBlendMode(null);
    }

    void drawMarks(Canvas c, int i) {
        c.save();
        c.clipRect(r);
        for (Store.Highlight h : book.highlights) {
            float[] b = h.boxes();
            if (b == null || h.page() != i) continue;
            wash(c, i, b, Marks.hlColor(h.color), night ? 0.30f : 0.42f);
            if (h.note == null) continue;
            // a dotted line under words with a note, as in a book
            mark.setColor(night ? 0xFFA9B5CA : 0xFF6B7480);
            float d = Ui.dp(2);
            for (int k = 0; k + 3 < b.length; k += 4) {
                float y = toY(i, b[k + 3]) + d / 2, x1 = toX(i, b[k + 2]);
                for (float x = toX(i, b[k]) + d / 2; x < x1; x += 2 * d) c.drawCircle(x, y, d / 2, mark);
            }
        }
        for (PdfText.Hit x : hits) if (x.section == i) wash(c, i, x.rects, accent(), x == hit ? 0.55f : 0.20f);
        if (sel != null && sel.page == i) wash(c, i, selBoxes, accent(), 0.34f);
        c.restore();
    }

    /** The links of the pages that have been on the screen; filled in from behind the scenes. */
    final Map<Integer, List<PdfLinks.Link>> links = new HashMap<>();

    PdfLinks.Link linkAt(float vx, float vy) {
        if (tops == null) return null;
        int i = pageAt((vy + sy) / zoom);
        List<PdfLinks.Link> l = links.get(i);
        if (l == null || l.isEmpty()) return null;
        // as parts of the page, measured from its whole width and height
        float w = getWidth() * zoom / (cr - cl), h = hs[i] * zoom / (cb - ct), near = Ui.dp(5);
        return PdfLinks.at(l, (vx - toX(i, 0)) / w, (vy - toY(i, 0)) / h, near / w, near / h);
    }

    /** To where a link leads: that line comes to the top, just below what covers it. */
    void goToPlace(int page, float down, int room) {
        zoomStop();
        if (down <= 0 || tops == null) { goToPage(page, 0); return; }
        page = Math.max(0, Math.min(count - 1, page));
        byHand = false;
        sy += toY(page, down * ph[page]) - room;
        sy = Math.max(sy, (tops[page] - (page == 0 ? padTop : Ui.dp(4))) * zoom);
        clamp();
        changed();
    }

    void zoomStop() { scroller.forceFinished(true); if (zoomAnim != null) zoomAnim.cancel(); }

    Store.Highlight highlightAt(float vx, float vy) {
        if (tops == null) return null;
        float near = Ui.dp(4);
        for (int k = book.highlights.size() - 1; k >= 0; k--) {
            Store.Highlight h = book.highlights.get(k);
            float[] b = h.boxes();
            int i = h.page();
            if (b == null || i < 0 || i >= count) continue;
            for (int n = 0; n + 3 < b.length; n += 4)
                if (vx >= toX(i, b[n]) - near && vx <= toX(i, b[n + 2]) + near && vy >= toY(i, b[n + 1]) - near && vy <= toY(i, b[n + 3]) + near) return h;
        }
        return null;
    }

    /** Brings a place on a page into view: it stays put when it is comfortably on the screen, else it goes a third of the way down. The top `room` of the screen may be covered. */
    void show(int page, float[] b, int room) {
        byHand = false;
        if (tops == null || b == null || b.length < 4 || page < 0 || page >= count) { goToPage(page, 0); return; }
        zoomStop();
        float y0 = toY(page, b[1]), y1 = toY(page, b[3]), x0 = toX(page, b[0]), x1 = toX(page, b[2]);
        if (y0 < room || y1 > getHeight() * 0.72f) sy += y0 - getHeight() * 0.33f;
        if (x0 < Ui.dp(12) || x1 > getWidth() - Ui.dp(12)) sx += (x0 + x1) / 2 - getWidth() / 2f;
        clamp();
        changed();
    }

    PdfText.Sel sel;
    float[] selBoxes;
    /** Told when the page moves under the picked words. */
    Runnable selMoved;
    /** A tap that only let go of the picked words. */
    boolean tapDone;
    /** Dragging: 1 the start, 2 the end, 0 nothing. The other end stays at (stayX, stayY), in points. */
    int drag;
    int stayX, stayY;
    /** From the finger to the place in the text it is moving, and where the finger is. */
    float grabX, grabY, fingerX, fingerY;
    boolean pressing, asking, askAgain;
    float pressX, pressY;
    /** Each new pick makes the answers still on their way to an older one void. */
    int pick;
    android.widget.Magnifier lens;

    void pickWord(final float vx, final float vy) {
        if (text == null || tops == null) return;
        final int i = pageAt((vy + sy) / zoom);
        float y = (vy + sy) / zoom;
        if (y < tops[i] || y > tops[i] + hs[i]) return;
        clearSelection();
        final int px = fromX(i, vx), py = fromY(i, vy), mine = ++pick;
        pressing = true;
        pressX = fingerX = vx; pressY = fingerY = vy;
        text.word(i, px, py, new PdfText.Got<PdfText.Sel>() { public void got(PdfText.Sel s) {
            if (mine != pick) return;
            if (s == null) { pressing = false; listener.onNoWords(i); return; }
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            setSelection(s, pressing);
        } });
    }

    void setSelection(PdfText.Sel s, boolean moving) {
        sel = s;
        selBoxes = PdfWords.even(s.rects);
        invalidate();
        listener.onSelect(s, moving);
    }

    void clearSelection() {
        pick++;
        drag = 0;
        pressing = false;
        removeCallbacks(edge);
        dropLens();
        if (sel == null) return;
        sel = null;
        invalidate();
        listener.onSelect(null, false);
    }

    /** The boxes of the picked words on the screen, for the menu that floats beside them. */
    void selectionBounds(Rect out) {
        out.setEmpty();
        if (sel == null || tops == null) return;
        for (int k = 0; k + 3 < selBoxes.length; k += 4)
            out.union(Math.round(toX(sel.page, selBoxes[k])), Math.round(toY(sel.page, selBoxes[k + 1])), Math.round(toX(sel.page, selBoxes[k + 2])), Math.round(toY(sel.page, selBoxes[k + 3])));
        out.bottom += Ui.dp(22);        // the handles
        if (!out.intersect(0, padTop, getWidth(), getHeight())) out.set(getWidth() / 2, getHeight() / 2, getWidth() / 2 + 1, getHeight() / 2 + 1);
    }

    static final int HANDLE = 10;       // dp, half its width

    /** Where a handle hangs: under the line its end of the passage is on. */
    float handleX(boolean end) { return toX(sel.page, end ? sel.bx : sel.ax); }
    float handleY(boolean end) { return toY(sel.page, selBoxes[end ? selBoxes.length - 1 : 3]); }

    void drawHandles(Canvas c) {
        if (sel == null) return;
        mark.setColor(accent());
        mark.setStyle(Paint.Style.FILL);
        float d = Ui.dp(HANDLE);
        for (int k = 0; k < 2; k++) {
            boolean end = k == 1;
            float x = handleX(end), y = handleY(end), cx = x + (end ? d : -d);
            // a drop whose tip is the exact place, as Android draws its own
            c.drawCircle(cx, y + d, d, mark);
            c.drawRect(Math.min(x, cx), y, Math.max(x, cx), y + d, mark);
        }
    }

    /** Takes the touches that move a handle, or that go on from the long press that picked a word. */
    boolean dragHandles(MotionEvent e) {
        int what = e.getActionMasked();
        fingerX = e.getX(); fingerY = e.getY();
        if (what == MotionEvent.ACTION_DOWN) {
            drag = 0;
            if (sel == null) return false;
            float d = Ui.dp(HANDLE), reach = Ui.dp(24);
            float da = dist(handleX(false) - d, handleY(false) + d), db = dist(handleX(true) + d, handleY(true) + d);
            if (Math.min(da, db) > reach) return false;
            scroller.forceFinished(true);
            grab(da < db ? 1 : 2);
            getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }
        if (drag == 0 && pressing && sel != null && what == MotionEvent.ACTION_MOVE && Math.hypot(fingerX - pressX, fingerY - pressY) > Ui.dp(12)) {
            // the finger never left after the long press: it goes on to the end of the passage, or back to its start
            boolean back = fingerY < pressY - Ui.dp(12) || Math.abs(fingerY - pressY) <= Ui.dp(12) && fingerX < pressX;
            grab(back ? 1 : 2);
            grabX = 0;
            grabY = 0;
        }
        if (what == MotionEvent.ACTION_UP || what == MotionEvent.ACTION_CANCEL) {
            boolean was = drag != 0, held = pressing;
            pressing = false;
            drag = 0;
            removeCallbacks(edge);
            dropLens();
            if (was || held && sel != null) { if (sel != null) listener.onSelect(sel, asking); }
            if (was) requestVisible();
            // the end of a long press still goes to the detectors, which saw it begin
            return was && !held;
        }
        if (drag == 0) return false;
        if (what == MotionEvent.ACTION_MOVE) { extend(); postOnAnimation(edge); }
        return true;
    }

    float dist(float x, float y) { return (float) Math.hypot(fingerX - x, fingerY - y); }

    void grab(int which) {
        drag = which;
        boolean end = which == 2;
        stayX = end ? sel.ax : sel.bx; stayY = end ? sel.ay : sel.by;
        grabX = handleX(end) - fingerX;
        grabY = toY(sel.page, end ? sel.by : sel.ay) - fingerY;
        listener.onSelect(sel, true);
    }

    /** Asks for the words up to the finger, one question at a time: a long page takes a moment. */
    void extend() {
        if (sel == null || drag == 0) return;
        if (asking) { askAgain = true; return; }
        asking = true;
        final int i = sel.page, mine = pick;
        int x = fromX(i, fingerX + grabX), y = fromY(i, fingerY + grabY);
        // both at one point would mean "the word here"
        if (x == stayX && y == stayY) x = stayX > 0 ? stayX - 1 : 1;
        showLens(i, x, y);
        text.select(i, stayX, stayY, x, y, new PdfText.Got<PdfText.Sel>() { public void got(PdfText.Sel s) {
            asking = false;
            if (mine != pick || sel == null) return;
            boolean again = askAgain && drag != 0;
            askAgain = false;
            if (s != null) setSelection(s, drag != 0 || pressing); else if (drag == 0) listener.onSelect(sel, false);
            if (again) extend();
        } });
    }

    /** While the finger is close to the top or the bottom of the screen, the page moves along. */
    final Runnable edge = new Runnable() { public void run() {
        if (drag == 0 || sel == null) return;
        float room = Ui.dp(64), by = fingerY < room ? fingerY - room : fingerY > getHeight() - room ? fingerY - (getHeight() - room) : 0;
        if (by == 0) return;
        float was = sy;
        scrollByPx(0, by * 0.14f);
        if (sy == was) return;
        extend();
        removeCallbacks(this);
        postOnAnimation(this);
    } };

    void showLens(int page, int x, int y) {
        if (!isHardwareAccelerated()) return;
        if (lens == null) lens = new android.widget.Magnifier.Builder(this).build();
        lens.show(Math.max(0, Math.min(getWidth(), toX(page, x))), Math.max(0, Math.min(getHeight(), toY(page, y) - Ui.dp(6))));
    }

    void dropLens() { if (lens != null) { lens.dismiss(); lens = null; } }

    Bitmap best(int i) {
        int W = getWidth();
        int[] tiers = {Math.round(W * 2.2f), Math.round(W * 1.6f), W};
        for (int t : tiers) { Bitmap b = cache.get(i + "@" + t); if (b != null) return b; }
        return null;
    }

    void requestVisible() {
        if (tops == null || renderer == null || closed) return;
        float top = sy / zoom, bottom = (sy + getHeight()) / zoom;
        int first = Math.max(0, pageAt(top) - 1);
        int want = tierWidth();
        int base = getWidth();
        for (int i = first; i < count && tops[i] < bottom + getHeight(); i++) {
            request(i, base);           // quick low-res first
            if (want != base && tops[i] < bottom && tops[i] + hs[i] > top) request(i, want);
        }
    }

    /** Whether a page is on the screen or close to it. */
    boolean near(int i) {
        float[] t = tops, tall = hs;
        float h = getHeight();
        return t != null && i < t.length && t[i] < (sy + h) / zoom + h && t[i] + tall[i] > sy / zoom - h;
    }

    void request(final int page, final int width) {
        final String key = page + "@" + width;
        if (cache.get(key) != null || !queued.add(key)) return;
        background(new Runnable() { public void run() {
            try {
                if (closed) return;
                if (Math.abs(page - curPage) > 3 && !near(page)) return;
                final float l = cl, t = ct, r = cr, b = cb;
                if (realW[page] == 0) {
                    size(page);
                    if (realW[page] > 0 && (realW[page] != pw[page] || realH[page] != ph[page])) useSizes();
                }
                float wide = realW[page] > 0 ? realW[page] : pw[page], tall = realW[page] > 0 ? realH[page] : ph[page];
                float pwc = wide * (r - l), phc = tall * (b - t);
                int h = Math.round(width * phc / pwc);
                if ((long) width * h > 9_000_000L) {
                    float s = (float) Math.sqrt(9_000_000.0 / ((long) width * h));
                    h = Math.round(h * s);
                }
                int w = Math.round(h * pwc / phc);
                final Bitmap bm = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
                bm.eraseColor(Color.WHITE);
                Matrix m = null;
                if (l > 0 || t > 0 || r < 1 || b < 1) {
                    // render only the cropped area, at full resolution
                    float sc = w / pwc;
                    m = new Matrix();
                    m.setScale(sc, sc);
                    m.postTranslate(-l * wide * sc, -t * tall * sc);
                }
                // closed whatever happens: a page left open keeps every other page from opening
                try (PdfRenderer.Page p = renderer.openPage(page)) { p.render(bm, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); }
                main.post(new Runnable() { public void run() {
                    if (l == cl && t == ct && r == cr && b == cb) { cache.put(key, bm); invalidate(); }
                } });
            } catch (Throwable t) {
                t.printStackTrace();
            } finally {
                queued.remove(key);
            }
        } });
    }

    public void close() {
        if (closed) return;
        closed = true;
        dropLens();
        removeCallbacks(edge);
        scroller.forceFinished(true);
        if (zoomAnim != null) zoomAnim.cancel();
        worker.execute(new Runnable() { public void run() {
            try { if (renderer != null) renderer.close(); if (pfd != null) pfd.close(); } catch (Exception ignored) {}
        } });
        worker.shutdown();
        cache.evictAll();
    }

    /** Tiny frame-driven animator (avoids pulling in ValueAnimator listener boilerplate). */
    abstract static class ValueAnimatorLite implements Runnable {
        final long dur;
        long start;
        View v;
        boolean cancelled;
        ValueAnimatorLite(long d) { dur = d; }
        void start(View view) { v = view; start = System.currentTimeMillis(); v.postOnAnimation(this); }
        void cancel() { cancelled = true; }
        public void run() {
            if (cancelled) return;
            float t = Math.min(1f, (System.currentTimeMillis() - start) / (float) dur);
            float e = 1 - (1 - t) * (1 - t) * (1 - t);
            step(t >= 1 ? 1f : e);
            if (t < 1) v.postOnAnimation(this);
        }
        abstract void step(float t);
    }
}
