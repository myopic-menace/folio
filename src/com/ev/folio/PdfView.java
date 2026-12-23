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
import java.util.*;
import java.util.concurrent.*;

/** Continuous vertical PDF view with pinch / double-tap zoom, rendered with the platform PdfRenderer. */
public class PdfView extends View {
    public interface Listener { void onReady(int count); void onPage(int page, int count); void onTap(); void onError(boolean locked); }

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
    ValueAnimatorLite zoomAnim;
    volatile boolean closed;
    /** Uniform crop (fractions of the page: left, top, right, bottom) when auto-crop is on. */
    volatile float cl, ct, cr = 1, cb = 1;
    boolean cropOn;
    float warmth;
    Runnable onCropReady;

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
            @Override public boolean onDown(MotionEvent e) { scroller.forceFinished(true); return true; }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (scaling) return true;
                scrollByPx(dx, dy);
                return true;
            }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                scroller.fling((int) sx, (int) sy, (int) -vx, (int) -vy, 0, (int) maxX(), 0, (int) maxY());
                postInvalidateOnAnimation();
                return true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { listener.onTap(); return true; }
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
            renderer = new PdfRenderer(pfd);
            final int n = renderer.getPageCount();
            final float[] w = new float[n], h = new float[n];
            RuntimeException bad = null;
            int good = -1;
            for (int i = 0; i < n; i++) {
                if (closed) return;
                try (PdfRenderer.Page p = renderer.openPage(i)) {
                    w[i] = Math.max(1, p.getWidth()); h[i] = Math.max(1, p.getHeight());
                    if (good < 0) good = i;
                } catch (RuntimeException e) { bad = e; }       // one damaged page stays blank, the others can be read
            }
            if (good < 0 && bad != null) throw bad;
            for (int i = 0; i < n; i++) if (w[i] == 0) { int like = i > 0 ? i - 1 : good; w[i] = w[like]; h[i] = h[like]; }
            main.post(new Runnable() { public void run() {
                if (closed) return;
                pw = w; ph = h; count = n;
                relayout();
                listener.onReady(n);
                if (cropOn) setCrop(true);
            } });
        } catch (final Throwable e) {
            e.printStackTrace();
            // the file opened, but Android refuses its contents: that is a password
            final boolean locked = e instanceof SecurityException && pfd != null;
            main.post(new Runnable() { public void run() { if (!closed) listener.onError(locked); } });
        }
    }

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
        goToPage(keepPage, keepOff);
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
        if (tops == null) { pendingPage = page; pendingOff = offset; return; }
        page = Math.max(0, Math.min(count - 1, page));
        // the top of a page shows a sliver of the gap above it; a place further down comes back exactly where it was
        sy = (tops[page] + offset * hs[page] - (offset != 0 ? 0 : page == 0 ? padTop : Ui.dp(4))) * zoom;
        clamp();
        changed();
    }

    void changed() {
        int p = pageAt(sy / zoom + getHeight() * 0.3f / zoom);
        if (sy >= maxY() - 1 && count > 0) p = count - 1;
        if (p != curPage) { curPage = p; listener.onPage(p, count); }
        invalidate();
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
        }
    }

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

    void request(final int page, final int width) {
        final String key = page + "@" + width;
        if (cache.get(key) != null || !queued.add(key)) return;
        background(new Runnable() { public void run() {
            try {
                if (closed) return;
                if (Math.abs(page - curPage) > 3) return;
                final float l = cl, t = ct, r = cr, b = cb;
                float pwc = pw[page] * (r - l), phc = ph[page] * (b - t);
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
                    m.postTranslate(-l * pw[page] * sc, -t * ph[page] * sc);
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
