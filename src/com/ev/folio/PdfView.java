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
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/** Continuous vertical PDF view with pinch / double-tap zoom, rendered with the platform PdfRenderer. */
public class PdfView extends View {
    public interface Listener { void onReady(int count); void onPage(int page, int count); void onTap(); void onError(); }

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
    volatile int curPage = -1;
    volatile int visibleFirst, visibleLast, renderGeneration;
    float lastRequestY;
    boolean forward = true, constrained;
    long lastPowerCheck;
    android.os.PowerManager power;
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
        power = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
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

    // Exact geometry is cached against the current document's size and modification time.
    // If a provider cannot supply either, do not reuse persistent geometry.
    private android.util.AtomicFile geometryFile;
    private long geometrySize, geometryModified;
    private void geometryIdentity() {
        try {
            geometrySize = pfd.getStatSize();
            String identity;
            if (book.linked()) {
                android.net.Uri u = android.net.Uri.parse(book.uri);
                identity = book.uri;
                try (android.database.Cursor c = getContext().getContentResolver().query(u,
                        new String[]{android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
                    if (c != null && c.moveToFirst() && !c.isNull(0)) geometryModified = c.getLong(0);
                }
            } else {
                File f = new File(book.file); identity = f.getAbsolutePath(); geometryModified = f.lastModified();
            }
            if (geometrySize < 0 || geometryModified <= 0) return;
            File dir = new File(getContext().getCacheDir(), "pdf-geometry");
            if (!dir.exists() && !dir.mkdirs()) return;
            String name = java.util.UUID.nameUUIDFromBytes(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
            geometryFile = new android.util.AtomicFile(new File(dir, name + ".bin"));
        } catch (Exception ignored) {}
    }

    private boolean readGeometry(float[] w, float[] h) {
        if (geometryFile == null) return false;
        try (java.io.DataInputStream in = new java.io.DataInputStream(geometryFile.openRead())) {
            if (in.readInt() != 1 || in.readLong() != geometrySize || in.readLong() != geometryModified || in.readInt() != w.length) return false;
            for (int i = 0; i < w.length; i++) {
                w[i] = in.readFloat(); h[i] = in.readFloat();
                if (!(w[i] > 0 && h[i] > 0 && Float.isFinite(w[i]) && Float.isFinite(h[i]))) return false;
            }
            return true;
        } catch (Exception ignored) { return false; }
    }

    private void writeGeometry(float[] w, float[] h) {
        if (geometryFile == null || closed) return;
        java.io.FileOutputStream out = null;
        try {
            out = geometryFile.startWrite();
            java.io.DataOutputStream d = new java.io.DataOutputStream(out);
            d.writeInt(1); d.writeLong(geometrySize); d.writeLong(geometryModified); d.writeInt(w.length);
            for (int i = 0; i < w.length; i++) { d.writeFloat(w[i]); d.writeFloat(h[i]); }
            d.flush(); geometryFile.finishWrite(out);
        } catch (Exception e) { if (out != null) geometryFile.failWrite(out); }
    }

    private void measurePage(int i, float[] w, float[] h) {
        try (PdfRenderer.Page p = renderer.openPage(i)) { w[i] = p.getWidth(); h[i] = p.getHeight(); }
    }

    void openDoc() {
        try {
            pfd = Docs.pfd(getContext(), book);
            renderer = new PdfRenderer(pfd);
            final int n = renderer.getPageCount();
            if (closed) return;
            if (n <= 0) throw new IllegalStateException("PDF has no pages");
            final float[] w = new float[n], h = new float[n];
            geometryIdentity();
            final boolean cached = readGeometry(w, h);
            if (!cached) {
                int start = 0;
                try { start = Math.max(0, Math.min(n - 1, Integer.parseInt(book.pos.split(":")[0]))); } catch (Exception ignored) {}
                measurePage(start, w, h);
                float ew = w[start], eh = h[start];
                Arrays.fill(w, ew); Arrays.fill(h, eh);
                for (int i = Math.max(0, start - 2); i <= Math.min(n - 1, start + 2); i++) measurePage(i, w, h);
            }
            main.post(new Runnable() { public void run() {
                if (closed) return;
                // Worker arrays are separate so measuring the rest cannot race with drawing.
                pw = w.clone(); ph = h.clone(); count = n;
                relayout();
                listener.onReady(n);
                if (cropOn) setCrop(true);
                if (!cached) measureRemaining(w, h, 0);
            } });
        } catch (Exception e) {
            e.printStackTrace();
            main.post(new Runnable() { public void run() { if (!closed) listener.onError(); } });
        }
    }

    // Small batches yield to visible-page rendering on the same PdfRenderer thread.
    void measureRemaining(final float[] w, final float[] h, final int start) {
        if (closed) return;
        worker.execute(new Runnable() { public void run() {
            int end = Math.min(w.length, start + 48);
            try {
                for (int i = start; i < end; i++) { if (closed) return; measurePage(i, w, h); }
            } catch (Exception e) { e.printStackTrace(); return; }
            if (end == w.length) writeGeometry(w, h);
            final int next = end;
            main.post(new Runnable() { public void run() {
                if (closed) return;
                if (next < w.length) measureRemaining(w, h, next);
                else applyExactGeometry(w, h);
            } });
        } });
    }

    private void applyExactGeometry(final float[] w, final float[] h) {
        if (closed) return;
        if (!scroller.isFinished() || scaling) {
            main.postDelayed(new Runnable() { public void run() { applyExactGeometry(w, h); } }, 120);
            return;
        }
        if (tops == null) { pw = w; ph = h; relayout(); return; }
        int anchor = pageAt(sy / zoom);
        float offset = (sy / zoom - tops[anchor]) / hs[anchor];
        pw = w; ph = h;
        rebuildGeometry();
        sy = (tops[anchor] + offset * hs[anchor]) * zoom;
        clamp(); changed();
    }

    public void setPads(int top, int bottom) { padTop = top; padBottom = bottom; relayout(); }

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
            float[] v = cm.getArray();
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
        if (renderer == null || count <= 0 || closed) return;   // measured once the document is open
        worker.execute(new Runnable() { public void run() {
            final float[] box = measureCrop();
            main.post(new Runnable() { public void run() {
                if (closed || !cropOn) return;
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
            try {
                PdfRenderer.Page p = renderer.openPage(i);
                int w = 240, h = Math.max(1, Math.round(240f * p.getHeight() / p.getWidth()));
                Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bm.eraseColor(Color.WHITE);
                p.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                p.close();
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
            } catch (Exception ignored) {}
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
        rebuildGeometry();
        renderGeneration++;
        cache.evictAll();
        goToPage(keepPage, keepOff);
    }

    private void rebuildGeometry() {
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
        sy = (tops[page] + offset * hs[page] - (page == 0 && offset == 0 ? padTop : Ui.dp(4))) * zoom;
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

    public float pageOffset() {
        if (tops == null || curPage < 0) return 0;
        float top = sy / zoom;
        return Math.max(0, Math.min(1, (top - tops[curPage]) / hs[curPage]));
    }

    public float progress() {
        if (count == 0 || maxY() <= 0) return count <= 1 ? 1 : 0;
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
        if (closed || tops == null || renderer == null || getWidth() <= 0 || count == 0) return;
        float top = sy / zoom, bottom = (sy + getHeight()) / zoom;
        int first = pageAt(top), last = pageAt(bottom);
        visibleFirst = first; visibleLast = last;
        int want = tierWidth(), base = getWidth();
        for (int i = first; i <= last; i++) request(i, base);
        if (want != base && scroller.isFinished() && !scaling)
            for (int i = first; i <= last; i++) request(i, want);
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastPowerCheck == 0 || now - lastPowerCheck >= 1000L) {
            lastPowerCheck = now;
            constrained = power != null && (power.isPowerSaveMode() || (android.os.Build.VERSION.SDK_INT >= 29 && power.getCurrentThermalStatus() >= android.os.PowerManager.THERMAL_STATUS_MODERATE));
        }
        if (sy != lastRequestY) forward = sy > lastRequestY;
        lastRequestY = sy;
        if (!constrained) {
            if (forward && last + 1 < count) request(last + 1, base);
            if (!forward && first > 0) request(first - 1, base);
            if (!forward && last + 1 < count) request(last + 1, base);
            if (forward && first > 0) request(first - 1, base);
        }
    }

    void request(final int page, final int width) {
        final String key = page + "@" + width;
        final int generation = renderGeneration;
        final String ticket = generation + ":" + key;
        if (cache.get(key) != null || !queued.add(ticket)) return;
        worker.execute(new Runnable() { public void run() {
            boolean posted = false;
            try {
                if (closed || generation != renderGeneration) return;
                if (page < visibleFirst - 1 || page > visibleLast + 1) return;
                final float l = cl, t = ct, r = cr, b = cb;
                try (PdfRenderer.Page p = renderer.openPage(page)) {
                float realW = p.getWidth(), realH = p.getHeight();
                float pwc = realW * (r - l), phc = realH * (b - t);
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
                    m.postTranslate(-l * realW * sc, -t * realH * sc);
                }
                p.render(bm, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                main.post(new Runnable() { public void run() {
                    queued.remove(ticket);
                    if (!closed && generation == renderGeneration && l == cl && t == ct && r == cr && b == cb) { cache.put(key, bm); invalidate(); }
                    else bm.recycle();
                } });
                posted = true;
                }
            } catch (Throwable t) {
                t.printStackTrace();
            } finally {
                if (!posted) queued.remove(ticket);
            }
        } });
    }

    public void close() {
        closed = true;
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
