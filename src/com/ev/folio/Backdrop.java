package com.ev.folio;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/**
 * The Moonglass night sky behind the library: sky top to sky, the palette's two faint glows (top left, bottom right),
 * a quiet starfield (one layer twinkles), thin orbit rings every 120dp from the top-right corner that fade out across
 * the screen, two small moons travelling them (48s and 90s a turn), and a comet streaking across every 11 to 13
 * seconds, never two at once.
 *
 * The soft gradients are painted once into a half-size bitmap; stars, rings, moons and comets are a few hundred cheap
 * vector draws. A still backdrop (the reader and PDF windows, or less motion asked for) never asks for frames.
 */
public class Backdrop extends Drawable {
    final boolean animated;
    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    int lw, lh;
    Bitmap cache;
    LinearGradient tailA, tailB;

    public Backdrop(boolean animated) {
        this.animated = animated;
        ring.setStyle(Paint.Style.STROKE);
        if (animated) Fx.register(this, Fx.BACKDROP);
    }

    /** Stars as CSS draws them: x, y, radius, alpha, on a tile 200×210 (still) and 317×293 (twinkling). */
    static final float[] STILL = {20, 30, 1.2f, .9f, 120, 80, 1, .6f, 60, 150, 1.4f, .8f, 170, 20, 1, .5f, 90, 190, 1, .7f, 185, 120, 1, .4f};
    static final float[] TWINKLE = {50, 60, 1.8f, 1f, 240, 210, 1.5f, .9f, 160, 260, 2f, .8f, 290, 40, 1.4f, .9f};

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) return;
        if (cache == null || b.width() != lw || b.height() != lh) {
            lw = b.width(); lh = b.height();
            int w = Math.max(1, lw / 2), h = Math.max(1, lh / 2);
            if (cache != null) cache.recycle();
            cache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            paintSky(new Canvas(cache), w, h);
        }
        p.setShader(null);
        c.drawBitmap(cache, null, b, p);
        c.save();
        c.translate(b.left, b.top);
        boolean move = animated && Fx.motion();
        float t = Fx.now();
        stars(c, lw, lh, STILL, 200, 210, 1f);
        float tw = 1f;
        if (move) {   // 1 → .25 and back, 3.6s each way, ease-in-out
            float ph = (t % 7.2f) / 3.6f;
            if (ph > 1) ph = 2 - ph;
            tw = 1f - 0.75f * Fx.EASE.getInterpolation(ph);
        }
        stars(c, lw, lh, TWINKLE, 317, 293, tw);
        orbits(c, lw, lh);
        moons(c, lw, move ? t : 0);
        if (move) comets(c, lw, lh, t);
        c.restore();
    }

    /** How soon the next frame is wanted: every frame while a comet flies, 30 a second for a moon, slower for stars. */
    long frameDelay() {
        if (!animated) return -1;
        float t = Fx.now();
        if (cometAt(t, 0, 11) >= 0 || cometAt(t, 5.5f, 13) >= 0) return 16;
        if (moonVisible(t, 90, 48) || moonVisible(t, 180, 90)) return 33;
        return 66;
    }

    static boolean moonVisible(float t, float start, float period) {
        float a = (start + 360f * (t % period) / period) % 360f;
        return a > 80 && a < 190;
    }

    /** 0..1 through a comet's flight, or -1 when it is not in the sky (flight is the first 12% of each period). */
    static float cometAt(float t, float delay, float period) {
        if (t < delay) return -1;
        float u = ((t - delay) % period) / period;
        return u < 0.12f ? u / 0.12f : -1;
    }

    void stars(Canvas c, int w, int h, float[] s, float tw, float th, float alpha) {
        float d = Ui.density, tx = tw * d, ty = th * d;
        int sc = Ui.STAR;
        for (float y0 = 0; y0 < h; y0 += ty)
            for (float x0 = 0; x0 < w; x0 += tx)
                for (int i = 0; i < s.length; i += 4) {
                    // a soft dot: the CSS radial fades to nothing at its radius, so it reads as a smaller solid dot
                    star.setColor(Ui.alpha(sc, Math.round(255 * s[i + 3] * alpha * 0.85f)));
                    c.drawCircle(x0 + s[i] * d, y0 + s[i + 1] * d, Math.max(0.6f, s[i + 2] * d * 0.55f), star);
                }
    }

    /** Rings every 120dp around the top-right corner, 10% white, fading out from 35% to 80% of the far corner. */
    void orbits(Canvas c, int w, int h) {
        float d = Ui.density, far = (float) Math.hypot(w, h);
        ring.setStrokeWidth(Math.max(1f, d * 0.75f));
        for (float r = 119.5f * d; r < 0.8f * far; r += 120 * d) {
            float m = r <= 0.35f * far ? 1f : 1f - (r - 0.35f * far) / (0.45f * far);
            ring.setColor(Ui.alpha(0xFFFFFF, Math.round(255 * 0.1f * m)));
            c.drawCircle(w, 0, r, ring);
        }
    }

    void moons(Canvas c, int w, float t) {
        float d = Ui.density;
        moon(c, w, 240 * d, 90 + 360f * (t % 48f) / 48f, Ui.MINT);
        moon(c, w, 480 * d, 180 + 360f * (t % 90f) / 90f, Ui.VIOLET);
    }

    void moon(Canvas c, int w, float r, float deg, int color) {
        double a = Math.toRadians(deg);
        float x = w + (float) Math.cos(a) * r, y = (float) Math.sin(a) * r, d = Ui.density;
        if (y < -10 * d || x > w + 10 * d) return;
        star.setColor(Ui.alpha(color, 0x2E));
        c.drawCircle(x, y, 8 * d, star);
        star.setColor(Ui.alpha(color, 0x73));
        c.drawCircle(x, y, 4.5f * d, star);
        star.setColor(color);
        c.drawCircle(x, y, 2.6f * d, star);
    }

    void comets(Canvas c, int w, int h, float t) {
        float a = cometAt(t, 0, 11), b = cometAt(t, 5.5f, 13);
        // never two on screen: the one that set out first keeps the sky
        if (a >= 0 && b >= 0) { if (a * 11 * 0.12f > b * 13 * 0.12f) b = -1; else a = -1; }
        if (a >= 0) comet(c, w, h, a, 0.06f, 180, 11 * 0.12f);
        if (b >= 0) comet(c, w, h, b, 0.38f, 130, 13 * 0.12f);
    }

    /** A streak at 24°, tail fading in from nothing, crossing 130% of the width in the first 12% of its period. */
    void comet(Canvas c, int w, int h, float f, float top, float lenDp, float flight) {
        float d = Ui.density, len = lenDp * d, th = 1.5f * d;
        float u = f * 0.12f;   // fraction of the whole period
        float op = u < 0.02f ? u / 0.02f : 1f - (u - 0.02f) / 0.10f;
        float cx = -0.2f * w + len / 2 + 1.3f * w * f, cy = top * h + th / 2 + 0.58f * w * f;
        c.save();
        c.translate(cx, cy);
        c.rotate(24);
        int sc = Ui.STAR;
        p.setShader(new LinearGradient(-len / 2, 0, len / 2, 0, Ui.alpha(sc, 0), Ui.alpha(sc, Math.round(0xF2 * op)), Shader.TileMode.CLAMP));
        p.setColor(0xFFFFFFFF);
        c.drawRoundRect(-len / 2, -th * 2, len / 2, th * 2, th * 2, th * 2, glowPaint(op));
        c.drawRoundRect(-len / 2, -th / 2, len / 2, th / 2, th / 2, th / 2, p);
        p.setShader(null);
        c.restore();
    }

    final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    Paint glowPaint(float op) {
        glow.setShader(p.getShader());
        glow.setAlpha(Math.round(60 * op));
        return glow;
    }

    /** Sky top to sky, a palette glow from the top left (90% wide, 55% tall) and one from the bottom right (80%, 50%). */
    static void paintSky(Canvas c, int w, int h) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, h, Ui.SKY_TOP, Ui.BG, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        glow(c, p, 0, 0, w * 0.9f, h * 0.55f, Ui.GLOW1);
        glow(c, p, w, h, w * 0.8f, h * 0.5f, Ui.GLOW2);
        p.setShader(null);
    }

    /** CSS radial-gradient(rx ry at x y, color, transparent 70%). */
    static void glow(Canvas c, Paint p, float x, float y, float rx, float ry, int color) {
        p.setShader(new RadialGradient(0, 0, 1f, new int[]{color, Ui.alpha(color, 0)}, new float[]{0f, 0.7f}, Shader.TileMode.CLAMP));
        c.save();
        c.translate(x, y);
        c.scale(rx, ry);
        c.drawRect(-1, -1, 1, 1, p);
        c.restore();
    }

    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(ColorFilter cf) {}
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
