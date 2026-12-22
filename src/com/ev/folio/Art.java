package com.ev.folio;

import android.content.Context;
import android.graphics.*;

/**
 * Fan, the Duskfall 2.0 art, at the top of the library and nowhere else. It is a still picture (made once from the
 * standard's own drawing code, see docs/folio-notes.md), drawn by the library list behind its rows, so it scrolls away
 * with the page. It is whole down to 330dp and gone at 520dp. {@link Frost} cards are cut from the small blurred copy
 * made here: nothing is blurred live.
 *
 * Phones held upright use fan.webp (412dp across); wider windows use fan-wide.webp, the same drawing with more of its
 * sides showing, at the standard's largest scale (1.3).
 */
final class Art {
    /** Where the fade starts and ends, and where a card stops being "over art". */
    static final int FADE_DP = 330, END_DP = 520;
    /** The picture's own dimming behind the title runs from here to there (at 412dp wide). */
    static final float DIM_FROM = 84, DIM_TO = 180, DIM = 0.6f, TITLE_DP = 110;
    static final float UPRIGHT_DP = 412, UPRIGHT_MAX_DP = 412 * 1.3f, WIDE_DP = 960;
    /** One pixel of the blurred copy stands for this many dp. */
    static final int SMALL = 4;

    static Bitmap upright, wide;

    final Context ctx;
    final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG), shade = new Paint(Paint.DITHER_FLAG);
    int w = -1, screenH = -1;
    float titleBottom;
    /** How far down the picture reaches, in pixels. */
    float bottom;
    /** Counts up whenever the blurred copy changes. */
    int version;
    BitmapShader blurred;

    Art(Context c) { ctx = c; }

    static Bitmap load(Context c, boolean w) {
        Bitmap b = w ? wide : upright;
        if (b != null) return b;
        try (java.io.InputStream in = c.getAssets().open(w ? "art/fan-wide.webp" : "art/fan.webp")) {
            b = BitmapFactory.decodeStream(in);
        } catch (java.io.IOException | RuntimeException e) { return null; }
        if (b != null) b.prepareToDraw();
        if (w) wide = b; else upright = b;
        return b;
    }

    /** Fits the art to the window. titleBottom is where the title ends, in pixels: past 110dp the dimming reaches further down. Returns true if anything changed. */
    boolean fit(int width, int height, float titleBottom) {
        if (width <= 0 || height <= 0 || (width == w && height == screenH && Math.abs(titleBottom - this.titleBottom) < 1)) return false;
        w = width; screenH = height; this.titleBottom = titleBottom;
        float dpW = width / Ui.density;
        boolean broad = dpW > UPRIGHT_MAX_DP;
        Bitmap b = load(ctx, broad);
        if (b == null) { paint.setShader(null); blurred = null; return false; }
        float scale = broad ? Math.max(Ui.density * WIDE_DP / b.getWidth(), (float) width / b.getWidth()) : (float) width / b.getWidth();
        BitmapShader pic = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate((width - b.getWidth() * scale) / 2f, 0);
        pic.setLocalMatrix(m);
        // on a narrow screen the picture is shorter than 520dp: the fade ends with it
        bottom = Math.min(Ui.dp(END_DP), b.getHeight() * scale);
        float from = Math.min(Ui.dp(FADE_DP), bottom * FADE_DP / END_DP);
        paint.setShader(new ComposeShader(pic, new LinearGradient(0, from, 0, bottom, 0xFF000000, 0, Shader.TileMode.CLAMP), PorterDuff.Mode.DST_IN));
        // the dimming behind the title, moved down when the status bar or large text pushes the title down
        float unit = broad ? Ui.density * 1.3f : width / UPRIGHT_DP, more = Math.max(0, titleBottom - Ui.dp(TITLE_DP));
        shade.setShader(more <= 0 ? null : dimmer(unit, more));
        small();
        version++;
        return true;
    }

    static float dim(float y) {
        float t = Math.max(0, Math.min(1, (y - DIM_FROM) / (DIM_TO - DIM_FROM)));
        return DIM + (1 - DIM) * t * t * (3 - 2 * t);
    }

    /** Black over the top that turns the picture's own dimming into the same dimming reaching "more" pixels further down. */
    static LinearGradient dimmer(float unit, float more) {
        int n = 25;
        float end = DIM_TO * unit + more;
        int[] c = new int[n];
        float[] at = new float[n];
        for (int i = 0; i < n; i++) {
            at[i] = i / (n - 1f);
            float y = at[i] * end, k = dim((y - more) / unit) / dim(y / unit);
            c[i] = Math.round(255 * (1 - Math.min(1, k))) << 24;
        }
        return new LinearGradient(0, 0, 0, end, c, at, Shader.TileMode.CLAMP);
    }

    /** Draws the art from the canvas's top edge. alpha 0..1. */
    void draw(Canvas c, float alpha) {
        if (paint.getShader() == null || alpha <= 0) return;
        paint.setAlpha(Math.round(255 * alpha));
        c.drawRect(0, 0, w, bottom, paint);
        if (shade.getShader() == null) return;
        shade.setAlpha(Math.round(255 * alpha));
        c.drawRect(0, 0, w, Math.min(bottom, Ui.dp(FADE_DP)), shade);
    }

    /** The small copy frosted cards are cut from: the backdrop with the art on it, saturation 1.35, blurred 20dp. */
    void small() {
        float k = 1f / (SMALL * Ui.density);
        int sw = Math.max(1, (int) Math.ceil(w * k)), sh = (END_DP + 80) / SMALL;
        Bitmap b = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(k, k);
        Backdrop back = new Backdrop(true);
        back.setBounds(0, 0, w, Math.max(screenH, Ui.dp(END_DP)));
        back.draw(c);
        draw(c, 1f);
        int[] px = new int[sw * sh];
        b.getPixels(px, 0, sw, 0, 0, sw, sh);
        saturate(px, 1.35f);
        // three box passes stand in for a Gaussian of 20dp (5 pixels here)
        for (int r : new int[]{4, 5, 5}) px = box(box(px, sw, sh, r, true), sw, sh, r, false);
        b.setPixels(px, 0, sw, 0, 0, sw, sh);
        blurred = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
    }

    static void saturate(int[] px, float s) {
        for (int i = 0; i < px.length; i++) {
            float r = (px[i] >> 16) & 255, g = (px[i] >> 8) & 255, b = px[i] & 255, l = 0.213f * r + 0.715f * g + 0.072f * b;
            px[i] = 0xFF000000 | (level(l + (r - l) * s) << 16) | (level(l + (g - l) * s) << 8) | level(l + (b - l) * s);
        }
    }

    static int level(float v) { return Math.max(0, Math.min(255, Math.round(v))); }

    static int[] box(int[] in, int w, int h, int r, boolean across) {
        int[] out = new int[in.length];
        int lines = across ? h : w, len = across ? w : h, step = across ? 1 : w, jump = across ? w : 1, n = 2 * r + 1;
        for (int l = 0; l < lines; l++) {
            int at = l * jump, sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) { int p = in[at + step * Math.max(0, Math.min(len - 1, i))]; sr += (p >> 16) & 255; sg += (p >> 8) & 255; sb += p & 255; }
            for (int i = 0; i < len; i++) {
                out[at + step * i] = 0xFF000000 | ((sr + r) / n << 16) | ((sg + r) / n << 8) | (sb + r) / n;
                int a = in[at + step * Math.min(len - 1, i + r + 1)], z = in[at + step * Math.max(0, i - r)];
                sr += ((a >> 16) & 255) - ((z >> 16) & 255); sg += ((a >> 8) & 255) - ((z >> 8) & 255); sb += (a & 255) - (z & 255);
            }
        }
        return out;
    }
}
