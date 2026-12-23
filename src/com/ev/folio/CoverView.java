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
    /** Covers being read right now, so a list refreshed mid-load doesn't read the same file twice. */
    static final java.util.Set<String> LOADING = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    /** Covers that could not be read: they keep the generated cover instead of a blank slot. */
    static final java.util.Set<String> FAILED = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    Store.Book book;
    String key;
    Bitmap bmp;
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
    /** True while the cover file is being read: the slot shows a quiet glass tile, not the generated cover. */
    boolean waiting;
    LinearGradient sheen;
    int sheenW, sheenH;

    public CoverView(Context c) {
        super(c);
        radius = Ui.dp(10);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1, Ui.dp(0.8f)));
        stroke.setColor(0x24FFFFFF);
    }

    /** What a cover standing up out of a glass card casts: 0 14 28 -4, black 85%. */
    static class Shadow extends android.graphics.drawable.Drawable {
        final float rDp;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();
        Shadow(float radiusDp) { rDp = radiusDp; p.setColor(0xD9000000); p.setMaskFilter(Glass.blur(28)); }
        @Override public void draw(Canvas c) {
            r.set(getBounds());
            r.inset(Ui.dp(4), Ui.dp(4));
            r.offset(0, Ui.dp(14));
            c.drawRoundRect(r, Ui.dp(rDp), Ui.dp(rDp), p);
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public void setRadius(float dp) { radius = Ui.dp(dp); invalidate(); }
    public void setShowProgress(boolean s) { showProgress = s; invalidate(); }
    public void setSelection(boolean selecting, boolean selected) {
        if (this.selecting == selecting && this.selected == selected) return;
        this.selecting = selecting; this.selected = selected;
        invalidate();
    }

    public void setBook(final Store.Book b) {
        final String path = b.cover;
        // keyed by the file's timestamp too, so a re-extracted cover at the same path isn't served stale from cache
        String k = path == null ? null : keyOf(path);
        Bitmap cached = k == null ? null : CACHE.get(k);
        // the same cover, dropped from the cache meanwhile: it is still in hand, so it doesn't blink
        if (cached == null && k != null && k.equals(key) && bmp != null) { cached = bmp; CACHE.put(k, cached); }
        if (getAlpha() < 1f) { animate().cancel(); setAlpha(1f); }
        book = b;
        key = k;
        bmp = cached;
        waiting = false;
        if (k != null && cached == null && !FAILED.contains(k)) {
            waiting = true;
            load(path, k, new Runnable() { public void run() {
                if (!k.equals(key)) return;
                Bitmap bm = CACHE.get(k);
                waiting = false;
                if (bm != null) {
                    bmp = bm;
                    // the picture fades in over the quiet tile instead of popping in
                    if (Fx.motion() && isShown()) { setAlpha(0.35f); animate().alpha(1f).setDuration(220).setInterpolator(Ui.floaty()).start(); }
                }
                invalidate();
            } });
        }
        invalidate();
    }

    static String keyOf(String path) { return path + "@" + new java.io.File(path).lastModified(); }

    /** Reads a cover into the cache on a background thread, then runs done on the main thread (if given). */
    static void load(final String path, final String k, final Runnable done) {
        if (!LOADING.add(k)) {
            // already being read: check back once it has had time to land
            if (done != null) MAIN.postDelayed(new Runnable() { public void run() {
                if (LOADING.contains(k)) MAIN.postDelayed(this, 60); else done.run();
            } }, 60);
            return;
        }
        IO.execute(new Runnable() {
            public void run() {
                Bitmap bm = null;
                try {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    bm = BitmapFactory.decodeFile(path, o);
                } catch (Throwable ignored) {}
                if (bm != null) {
                    bm.prepareToDraw();   // upload to the GPU now, not on the frame that first shows it
                    CACHE.put(k, bm);
                } else FAILED.add(k);
                LOADING.remove(k);
                if (done != null) MAIN.post(done);
            }
        });
    }

    /** Reads the covers of the first books on a screen ahead of time, so scrolling finds them ready. */
    static void prefetch(final java.util.List<Store.Book> books, final int max) {
        final java.util.List<String> paths = new java.util.ArrayList<>();
        for (Store.Book b : books) { if (paths.size() >= max) break; if (b.cover != null) paths.add(b.cover); }
        if (paths.isEmpty()) return;
        IO.execute(new Runnable() { public void run() {
            for (String p : paths) {
                // never push the covers already on screen out of the cache to make room for ones further down
                if (CACHE.size() > CACHE.maxSize() * 3L / 4) break;
                String k = keyOf(p);
                if (CACHE.get(k) == null && !FAILED.contains(k)) load(p, k, null);
            }
        } });
    }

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
            Bitmap bl = blurOf(key, bmp);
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
            if (sheen == null || sheenW != w || sheenH != h) { sheen = new LinearGradient(0, 0, w, h, 0x18FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP); sheenW = w; sheenH = h; }
            paint.setShader(sheen);
            c.drawRect(rf, paint);
            paint.setShader(null);
        } else if (waiting) {
            // the picture is on its way: a quiet glass tile, so a generated cover doesn't flash up first
            paint.setColor(Ui.alpha(Ui.PANEL_RGB, 0xCC));
            c.drawRect(rf, paint);
            paint.setColor(0x0FFFFFFF);
            c.drawRect(rf, paint);
            paint.setColor(0xFFFFFFFF);
        } else {
            drawGenerated(c, w, h);
        }
        if (showProgress && (book.progress > 0.001f || book.finished)) {
            float ph = Math.max(Ui.dp(4), 4);
            paint.setColor(0x99000000);
            c.drawRect(0, h - ph, w, h, paint);
            // the accent gradient on progress, like every progress bar
            float pw = w * (book.finished ? 1f : book.progress);
            paint.setColor(0xFFFFFFFF);   // a shader takes the paint's alpha
            paint.setShader(Ui.auroraShader(0, 0, Math.max(pw, 1), 0));
            c.drawRect(0, h - ph, pw, h, paint);
            paint.setShader(null);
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

    /** The Duskfall checkbox on a cover: 26dp, 7dp corners, a 1.5dp 50% white edge; checked = the gradient (diagonal) with an ink tick. */
    void drawCheck(Canvas c, int w) {
        float r = Ui.dp(13), cx = w - Ui.dp(8) - r, cy = Ui.dp(8) + r, k = Ui.dp(Ui.R_CHECK);
        RectF box = new RectF(cx - r, cy - r, cx + r, cy + r);
        paint.setStyle(Paint.Style.FILL);
        if (selected) {
            paint.setColor(0xFFFFFFFF);
            paint.setShader(new LinearGradient(box.left, box.top, box.right, box.bottom, Ui.AURORA, Ui.AURORA_STOPS, Shader.TileMode.CLAMP));
            c.drawRoundRect(box, k, k, paint);
            paint.setShader(null);
        } else {
            // a dark backing under the 6% white so the box reads on bright covers too
            paint.setColor(0x66000000);
            c.drawRoundRect(box, k, k, paint);
            paint.setColor(0x0FFFFFFF);
            c.drawRoundRect(box, k, k, paint);
            Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
            st.setStyle(Paint.Style.STROKE);
            st.setStrokeWidth(Ui.dp(1.5f));
            st.setColor(0x80FFFFFF);
            box.inset(Ui.dp(0.75f), Ui.dp(0.75f));
            c.drawRoundRect(box, k, k, st);
            return;
        }
        Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
        st.setStyle(Paint.Style.STROKE);
        st.setColor(Ui.INK);
        st.setStrokeWidth(Ui.dp(2.5f));
        st.setStrokeCap(Paint.Cap.ROUND);
        st.setStrokeJoin(Paint.Join.ROUND);
        Path p = new Path();
        p.moveTo(cx - r * .42f, cy + r * .02f);
        p.lineTo(cx - r * .1f, cy + r * .34f);
        p.lineTo(cx + r * .45f, cy - r * .3f);
        c.drawPath(p, st);
    }

    void drawGenerated(Canvas c, int w, int h) {
        int hash = (book.title == null ? "" : book.title).hashCode() & 0x7fffffff;
        boolean note = book.isNote();
        boolean office = Office.is(book.fmt);
        // Frostline: books keep warm, distinct cover tones (dusk, ember, moss, clay); notes are slate and
        // office files take the tile colours (docx blue, xlsx teal, pptx rose), so a shelf never turns neon
        int tone = office ? ("docx".equals(book.fmt) ? 0xFF33507E : "xlsx".equals(book.fmt) ? 0xFF2F5A5D : 0xFF6A4562)
                : note ? 0xFF3A4660 : Ui.COVER_TONES[hash % Ui.COVER_TONES.length];
        int top = mix(tone, 0xFFFFFFFF, .10f), bottom = mix(tone, 0xFF0B1020, .48f);
        paint.setShader(new LinearGradient(0, 0, w * .35f, h, top, bottom, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, paint);
        paint.setShader(new RadialGradient(w * .85f, h * .08f, w * .9f, 0x24FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        if (!note && !office) drawMotif(c, w, h, hash);
        float pad = w * .11f;
        // accent rule
        paint.setColor(note || office ? 0xB3D3EFF7 : 0xB3E9DBC0);
        c.drawRect(pad, pad, pad + w * .16f, pad + Math.max(2, w * .012f), paint);
        tp.setColor(note || office ? 0xF2F0F4FA : 0xF5F3EAD9);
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
        tp.setColor(note || office ? 0x99F0F4FA : 0xA6E9DBC0);
        String foot = book.author != null && !book.author.isEmpty() ? book.author : book.kindLabel();
        foot = TextUtils.ellipsize(foot, tp, tw, TextUtils.TruncateAt.END).toString();
        c.drawText(foot, pad, h - pad, tp);
    }

    /** One quiet line drawing per cover (a ring, a leaf or a rising arc), so generated covers read as designed, not blank. */
    void drawMotif(Canvas c, int w, int h, int hash) {
        Paint m = new Paint(Paint.ANTI_ALIAS_FLAG);
        m.setStyle(Paint.Style.STROKE);
        m.setStrokeWidth(Math.max(1.5f, w * .012f));
        m.setColor(0x38F3EAD9);
        float cx = w * .5f, cy = h * .66f, r = w * .3f;
        switch ((hash / 7) % 3) {
            case 0:
                c.drawCircle(cx, cy, r, m);
                m.setColor(0x1FF3EAD9);
                c.drawCircle(cx, cy, r * 1.32f, m);
                break;
            case 1: {
                Path leaf = new Path();
                leaf.moveTo(cx, cy - r * 1.15f);
                leaf.cubicTo(cx + r * 1.05f, cy - r * .55f, cx + r * .7f, cy + r * .85f, cx, cy + r * 1.1f);
                leaf.cubicTo(cx - r * .7f, cy + r * .85f, cx - r * 1.05f, cy - r * .55f, cx, cy - r * 1.15f);
                c.drawPath(leaf, m);
                m.setColor(0x1FF3EAD9);
                c.drawLine(cx, cy - r * .8f, cx, cy + r * .95f, m);
                break;
            }
            default: {
                RectF arc = new RectF(cx - r * 1.4f, cy - r * .6f, cx + r * 1.4f, cy + r * 2.2f);
                c.drawArc(arc, 200, 140, false, m);
                m.setColor(0x1FF3EAD9);
                arc.inset(-r * .3f, -r * .3f);
                c.drawArc(arc, 205, 130, false, m);
                c.drawCircle(cx + r * .55f, cy - r * .35f, r * .12f, m);
            }
        }
    }

    static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255, br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000 | (Math.round(ar + (br - ar) * t) << 16) | (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
    }
}
