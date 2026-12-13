package com.ev.folio;

import android.content.Context;
import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.View;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Book cover: real cover image when there is one, otherwise a generated glass cover. */
public class CoverView extends View {
    static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 10)) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    static final LruCache<String, Bitmap> BLUR = new LruCache<>(160);
    /** Cover fit: 0 fill (crop), 1 fit + blurred backdrop, 2 stretch (up to MAX_STRETCH, then crop), 3 smart. */
    static int FIT = 3;
    static float MAX_STRETCH = 0.08f;
    /** Smart mode also allows this much cropping on top of the stretch before it switches to fit + blur. */
    static final float SMART_CROP = 0.06f;
    static final ExecutorService IO = Executors.newFixedThreadPool(2);
    static final Handler MAIN = new Handler(Looper.getMainLooper());

    Store.Book book;
    String key;
    Bitmap bmp;
    Load pending;
    Bitmap blur;
    private static final java.util.Map<String, Load> LOADS = new java.util.HashMap<>(); // main thread only
    private static long lastPrune;
    float radius;
    boolean showProgress = true;
    /** Multi-select state: selecting = check circles shown; selected = this one is ticked. */
    boolean selecting, selected;
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    final Path clip = new Path();
    final RectF rf = new RectF();
    final Matrix mx = new Matrix();

    public CoverView(Context c) {
        super(c);
        radius = Ui.dp(10);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1, Ui.dp(0.8f)));
        stroke.setColor(0x24FFFFFF);
    }

    public void setRadius(float dp) { radius = Ui.dp(dp); invalidate(); }
    public void setShowProgress(boolean s) { showProgress = s; invalidate(); }
    public void setSelection(boolean selecting, boolean selected) {
        if (this.selecting == selecting && this.selected == selected) return;
        this.selecting = selecting; this.selected = selected;
        invalidate();
    }

    private int targetSize() {
        int size = Math.max(getWidth(), getHeight());
        if (size <= 0) size = Ui.dp(250);
        return size <= 256 ? 256 : size <= 512 ? 512 : size <= 1024 ? 1024 : 2048;
    }

    public void setBook(final Store.Book b) {
        book = b;
        loadCover();
    }

    private void loadCover() {
        if (book == null) return;
        String path = book.cover;
        java.io.File file = path == null ? null : new java.io.File(path);
        int target = targetSize();
        String next = file == null ? null : path + "@" + file.lastModified() + ":" + file.length() + ":" + target;
        if (next != null && next.equals(key) && ((bmp != null && blur != null) || pending != null)) { invalidate(); return; }
        unsubscribe();
        bmp = blur = null; key = next;
        if (key != null) {
            bmp = CACHE.get(key); blur = BLUR.get(key);
            if ((bmp == null || blur == null) && isAttachedToWindow()) {
                Load load = LOADS.get(key);
                if (load == null) {
                    load = new Load(key, path, target, getContext().getApplicationContext());
                    LOADS.put(key, load);
                    load.subscribers.add(new java.lang.ref.WeakReference<CoverView>(this));
                    pending = load;
                    load.future = IO.submit(load);
                } else {
                    load.subscribers.add(new java.lang.ref.WeakReference<CoverView>(this));
                    pending = load;
                }
            }
        }
        invalidate();
    }

    private void unsubscribe() {
        if (pending == null) return;
        Load load = pending; pending = null;
        java.util.Iterator<java.lang.ref.WeakReference<CoverView>> i = load.subscribers.iterator();
        while (i.hasNext()) { CoverView v = i.next().get(); if (v == null || v == this) i.remove(); }
        if (load.subscribers.isEmpty()) {
            if (LOADS.get(load.key) == load) LOADS.remove(load.key);
            if (load.future != null) load.future.cancel(false);
        }
    }

    private static final class Load implements Runnable {
        final String key, path; final int target; final Context ctx;
        final java.util.List<java.lang.ref.WeakReference<CoverView>> subscribers = new java.util.ArrayList<>();
        java.util.concurrent.Future<?> future;
        Load(String key, String path, int target, Context ctx) { this.key = key; this.path = path; this.target = target; this.ctx = ctx; }
        public void run() {
            Bitmap result = CACHE.get(key);
            try {
                if (result == null) {
                    File dir = new File(ctx.getCacheDir(), "cover-thumbnails");
                    File thumb = new File(dir, java.util.UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".webp");
                    if (thumb.isFile()) result = BitmapFactory.decodeFile(thumb.getPath());
                    if (result == null) {
                        BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
                        BitmapFactory.decodeFile(path, o);
                        int sample = 1;
                        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= target) sample *= 2;
                        o.inJustDecodeBounds = false; o.inSampleSize = sample; o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                        result = BitmapFactory.decodeFile(path, o);
                        android.os.PowerManager pm = (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                        if (result != null && sample > 1 && (pm == null || !pm.isPowerSaveMode()) && (dir.isDirectory() || dir.mkdirs())) {
                            android.util.AtomicFile af = new android.util.AtomicFile(thumb);
                            java.io.FileOutputStream out = null;
                            try {
                                out = af.startWrite();
                                if (result.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 80, out)) af.finishWrite(out); else af.failWrite(out);
                            } catch (Exception e) { if (out != null) af.failWrite(out); }
                            prune(dir);
                        }
                    }
                }
                if (result != null) { blurOf(key, result); CACHE.put(key, result); }
            } catch (Exception ignored) {}
            final Bitmap image = result, bg = BLUR.get(key);
            MAIN.post(new Runnable() { public void run() {
                if (LOADS.get(key) == Load.this) LOADS.remove(key);
                for (java.lang.ref.WeakReference<CoverView> ref : subscribers) {
                    CoverView v = ref.get();
                    if (v != null && v.pending == Load.this && key.equals(v.key)) {
                        v.pending = null; v.bmp = image; v.blur = bg; v.invalidate();
                    }
                }
                subscribers.clear();
            } });
        }
    }

    private static synchronized void prune(File dir) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastPrune != 0 && now - lastPrune < 60000L) return;
        lastPrune = now;
        File[] files = dir.listFiles(); if (files == null) return;
        java.util.Arrays.sort(files, new java.util.Comparator<File>() { public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); } });
        long bytes = 0; for (File f : files) if (f.getName().endsWith(".webp")) bytes += f.length();
        for (File f : files) if (bytes > 32L * 1024 * 1024 && f.getName().endsWith(".webp")) { long n = f.length(); if (f.delete()) bytes -= n; }
    }

    @Override protected void onDetachedFromWindow() { unsubscribe(); super.onDetachedFromWindow(); }
    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); if (book != null) loadCover(); }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { super.onSizeChanged(w,h,ow,oh); if (book != null) loadCover(); }

    /** Draws the cover image into the slot according to FIT. */
    void drawArt(Canvas c, int w, int h) {
        float bw = bmp.getWidth(), bh = bmp.getHeight();
        float sx = w / bw, sy = h / bh;
        float big = Math.max(sx, sy), small = Math.min(sx, sy);
        float r = big / small;                       // 1 = same shape as the slot
        int mode = FIT;
        if (mode == 3) mode = r <= (1 + MAX_STRETCH) * (1 + SMART_CROP) ? 2 : 1;
        if (mode == 1 && r < 1.005f) mode = 0;
        if (mode == 1) {
            Bitmap bl = blur;
            if (bl != null) {
                float s = Math.max((float) w / bl.getWidth(), (float) h / bl.getHeight()) * 1.15f;
                mx.setScale(s, s);
                mx.postTranslate((w - bl.getWidth() * s) / 2f, (h - bl.getHeight() * s) / 2f);
                c.drawBitmap(bl, mx, paint);
            }
            paint.setColor(0x66000000);
            c.drawRect(0, 0, w, h, paint);
            paint.setColor(0xFFFFFFFF);
            mx.setScale(small, small);
            mx.postTranslate((w - bw * small) / 2f, (h - bh * small) / 2f);
            c.drawBitmap(bmp, mx, paint);
            return;
        }
        float ax, ay;
        if (mode == 2) {
            // stretch the short axis up to the limit; whatever is left over is cropped
            float k = Math.min(r, 1 + MAX_STRETCH);
            if (sx >= sy) { ax = sx; ay = Math.max(sy, sx / k); } else { ay = sy; ax = Math.max(sx, sy / k); }
        } else { ax = ay = big; }
        mx.setScale(ax, ay);
        mx.postTranslate((w - bw * ax) / 2f, (h - bh * ay) / 2f);
        c.drawBitmap(bmp, mx, paint);
    }

    /** Small, soft copy of the cover for the fit + blur backdrop. */
    static Bitmap blurOf(String k, Bitmap src) {
        if (k == null) return null;
        Bitmap b = BLUR.get(k);
        if (b != null) return b;
        try {
            int w = 18, h = Math.max(1, Math.round(18f * src.getHeight() / src.getWidth()));
            Bitmap s = Bitmap.createScaledBitmap(src, w, h, true);
            int[] px = new int[w * h];
            s.getPixels(px, 0, w, 0, 0, w, h);
            for (int pass = 0; pass < 3; pass++) px = box(px, w, h);
            b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
            if (s != src) s.recycle();
            BLUR.put(k, b);
            return b;
        } catch (Throwable t) { return null; }
    }

    static int[] box(int[] in, int w, int h) {
        int[] out = new int[in.length];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int r = 0, g = 0, bl = 0, n = 0;
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                int xx = Math.min(w - 1, Math.max(0, x + dx)), yy = Math.min(h - 1, Math.max(0, y + dy));
                int p = in[yy * w + xx];
                r += (p >> 16) & 255; g += (p >> 8) & 255; bl += p & 255; n++;
            }
            out[y * w + x] = 0xFF000000 | ((r / n) << 16) | ((g / n) << 8) | (bl / n);
        }
        return out;
    }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) setMeasuredDimension(width, MeasureSpec.getSize(h));
        else setMeasuredDimension(width, Math.round(width * 1.5f));
    }

    @Override protected void onDraw(Canvas c) {
        if (book == null) return;
        // the paint is shared by every step below and keeps its last colour; a leftover see-through colour
        // (selection dim, progress track, check circle) would fade the next cover bitmap drawn with it
        paint.setShader(null); paint.setColorFilter(null); paint.setStyle(Paint.Style.FILL); paint.setColor(0xFFFFFFFF); paint.setAlpha(255);
        int w = getWidth(), h = getHeight();
        rf.set(0, 0, w, h);
        clip.reset();
        clip.addRoundRect(rf, radius, radius, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        if (bmp != null) {
            drawArt(c, w, h);
            // gentle sheen
            paint.setShader(new LinearGradient(0, 0, w, h, 0x18FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawRect(rf, paint);
            paint.setShader(null);
        } else {
            drawGenerated(c, w, h);
        }
        if (showProgress && (book.progress > 0.001f || book.finished)) {
            float ph = Math.max(Ui.dp(3), 3);
            paint.setColor(0x99000000);
            c.drawRect(0, h - ph, w, h, paint);
            paint.setColor(book.finished ? 0xFF7CF2B5 : Ui.ACCENT);
            c.drawRect(0, h - ph, w * (book.finished ? 1f : book.progress), h, paint);
        }
        if (showProgress && book.isNew() && !selecting) drawBadge(c, w);
        if (selecting) {
            if (selected) { paint.setColor(Ui.alpha(Ui.ACCENT, 0x40)); c.drawRect(0, 0, w, h, paint); }
            else { paint.setColor(0x55000000); c.drawRect(0, 0, w, h, paint); }
        }
        c.restore();
        rf.inset(stroke.getStrokeWidth() / 2, stroke.getStrokeWidth() / 2);
        if (selecting && selected) {
            stroke.setColor(Ui.ACCENT); stroke.setStrokeWidth(Ui.dp(2.5f));
            c.drawRoundRect(rf, radius, radius, stroke);
            stroke.setColor(0x24FFFFFF); stroke.setStrokeWidth(Math.max(1, Ui.dp(0.8f)));
        } else c.drawRoundRect(rf, radius, radius, stroke);
        if (selecting) drawCheck(c, w);
    }

    void drawBadge(Canvas c, int w) {
        tp.setTypeface(Ui.MED);
        tp.setTextSize(Ui.dp(9.5f));
        tp.setLetterSpacing(0.12f);
        String t = "NEW";
        float tw = tp.measureText(t), ph = Ui.dp(17), pw = tw + Ui.dp(12), m = Ui.dp(6);
        paint.setColor(Ui.ACCENT);
        c.drawRoundRect(m, m, m + pw, m + ph, ph / 2, ph / 2, paint);
        tp.setColor(Ui.ON_ACCENT);
        Paint.FontMetrics fm = tp.getFontMetrics();
        c.drawText(t, m + Ui.dp(6), m + ph / 2 - (fm.ascent + fm.descent) / 2, tp);
        tp.setLetterSpacing(0f);
    }

    void drawCheck(Canvas c, int w) {
        float r = Ui.dp(11), cx = w - Ui.dp(8) - r, cy = Ui.dp(8) + r;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(selected ? Ui.ACCENT : 0x66000000);
        c.drawCircle(cx, cy, r, paint);
        Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
        st.setStyle(Paint.Style.STROKE);
        st.setStrokeWidth(Ui.dp(1.6f));
        st.setColor(selected ? Ui.ACCENT : 0xDDFFFFFF);
        c.drawCircle(cx, cy, r, st);
        if (selected) {
            st.setColor(Ui.ON_ACCENT);
            st.setStrokeWidth(Ui.dp(2.2f));
            st.setStrokeCap(Paint.Cap.ROUND);
            st.setStrokeJoin(Paint.Join.ROUND);
            Path p = new Path();
            p.moveTo(cx - r * .42f, cy + r * .02f);
            p.lineTo(cx - r * .1f, cy + r * .34f);
            p.lineTo(cx + r * .45f, cy - r * .3f);
            c.drawPath(p, st);
        }
    }

    void drawGenerated(Canvas c, int w, int h) {
        int hash = (book.title == null ? "" : book.title).hashCode();
        float hue = ((hash & 0x7fffffff) % 360);
        boolean note = book.isNote();
        boolean office = Office.is(book.fmt);
        if (note) hue = 190 + (hash & 0x7fffffff) % 40;
        if (office) {
            int base = "docx".equals(book.fmt) ? 214 : "xlsx".equals(book.fmt) ? 146 : 16;
            hue = (base + ((hash & 0x7fffffff) % 17) - 8 + 360) % 360;
        }
        int c1 = Color.HSVToColor(new float[]{hue, note ? .45f : office ? .62f : .6f, note ? .26f : office ? .36f : .38f});
        int c2 = Color.HSVToColor(new float[]{(hue + 35) % 360, .65f, .12f});
        paint.setShader(new LinearGradient(0, 0, w * .6f, h, c1, c2, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, paint);
        paint.setShader(new RadialGradient(w * .85f, h * .1f, w * .9f, 0x2EFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        float pad = w * .11f;
        // accent rule
        paint.setColor(note ? Ui.ACCENT : office ? Color.HSVToColor(new float[]{hue, .5f, 1f}) : 0xB3FFFFFF);
        c.drawRect(pad, pad, pad + w * .16f, pad + Math.max(2, w * .012f), paint);
        tp.setColor(0xF2FFFFFF);
        tp.setTypeface(note || office ? Ui.MED : Typeface.create("serif", Typeface.NORMAL));
        tp.setTextSize(w * (note || office ? .1f : .115f));
        int tw = (int) (w - pad * 2);
        String title = book.title == null ? "" : book.title;
        StaticLayout sl = StaticLayout.Builder.obtain(title, 0, title.length(), tp, Math.max(1, tw))
                .setMaxLines(5).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(0, 1.05f)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
        c.save();
        c.translate(pad, pad + w * .07f);
        sl.draw(c);
        c.restore();
        tp.setTypeface(Ui.MED);
        tp.setTextSize(w * .068f);
        tp.setColor(0x99FFFFFF);
        String foot = book.author != null && !book.author.isEmpty() ? book.author : book.kindLabel();
        foot = TextUtils.ellipsize(foot, tp, tw, TextUtils.TruncateAt.END).toString();
        c.drawText(foot, pad, h - pad, tp);
    }
}
