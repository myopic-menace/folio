package com.ev.folio;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;

/**
 * The Moonglass night sky behind the library: sky top to sky, the palette's two faint glows (top left, bottom right),
 * a quiet starfield (one layer twinkles), thin orbit rings every 120dp from the top-right corner that fade out across
 * the screen, two small moons travelling them (48s and 90s a turn), and a comet streaking across every 11 to 13
 * seconds, never two at once.
 *
 * This drawable is the window background and is drawn once: the soft gradients go into a half-size bitmap, the still
 * stars and rings are a few hundred cheap vector draws. In the library the things that move live in {@link Motion},
 * a layer of small views just above it that the clock only slides and fades, so a moving moon or comet never makes
 * the screen draw itself again. The reader and PDF windows use the still sky (moons in place, nothing moving).
 */
public class Backdrop extends Drawable {
    final boolean animated;
    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    int lw, lh;
    Bitmap cache;

    /** animated: the library's sky, whose twinkling stars, moons and comets are drawn by a {@link Motion} layer. */
    public Backdrop(boolean animated) {
        this.animated = animated;
        ring.setStyle(Paint.Style.STROKE);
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
        stars(c, star, lw, lh, STILL, 200, 210, 1f);
        orbits(c, lw, lh);
        if (!animated) {   // the still sky: the twinkling layer at full and the moons where they start
            stars(c, star, lw, lh, TWINKLE, 317, 293, 1f);
            Paint m = new Paint(Paint.ANTI_ALIAS_FLAG);
            for (int i = 0; i < 2; i++) {
                float[] at = moonAt(i, 0, lw);
                moon(c, m, at[0], at[1], i == 0 ? Ui.MINT : Ui.VIOLET);
            }
        }
        c.restore();
    }

    /** Twinkling layer opacity: 1 → .25 and back, 3.6s each way, ease-in-out. */
    static float twinkle(float t) {
        float ph = (t % 7.2f) / 3.6f;
        if (ph > 1) ph = 2 - ph;
        return 1f - 0.75f * Fx.EASE.getInterpolation(ph);
    }

    /** Where moon i is at time t (x, y in the sky's pixels): 240dp from the corner every 48s, 480dp every 90s. */
    static float[] moonAt(int i, float t, int w) {
        float d = Ui.density, r = (i == 0 ? 240 : 480) * d;
        float deg = i == 0 ? 90 + 360f * (t % 48f) / 48f : 180 + 360f * (t % 90f) / 90f;
        double a = Math.toRadians(deg);
        return new float[]{w + (float) Math.cos(a) * r, (float) Math.sin(a) * r};
    }

    static boolean moonShows(float[] at, int w) {
        float d = Ui.density;
        return !(at[1] < -10 * d || at[0] > w + 10 * d);
    }

    /** 0..1 through a comet's flight, or -1 when it is not in the sky (flight is the first 12% of each period). */
    static float cometAt(float t, float delay, float period) {
        if (t < delay) return -1;
        float u = ((t - delay) % period) / period;
        return u < 0.12f ? u / 0.12f : -1;
    }

    static void stars(Canvas c, Paint star, int w, int h, float[] s, float tw, float th, float alpha) {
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

    /** A small moon: a faint halo, a brighter ring and the bright core. */
    static void moon(Canvas c, Paint m, float x, float y, int color) {
        float d = Ui.density;
        m.setColor(Ui.alpha(color, 0x2E));
        c.drawCircle(x, y, 8 * d, m);
        m.setColor(Ui.alpha(color, 0x73));
        c.drawCircle(x, y, 4.5f * d, m);
        m.setColor(color);
        c.drawCircle(x, y, 2.6f * d, m);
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

    /**
     * The sky's moving parts, as a layer of views just above the window background: the twinkling stars (one
     * full-screen view whose opacity changes about eight times a second), two moons and two comets (small views that
     * are only moved, turned and faded). Moving a view this way needs no new drawing, so the frames it asks for are
     * nearly free and only the strip a moon or comet crosses is put on screen again.
     */
    public static final class Motion extends FrameLayout {
        final View twinkles;
        final MoonView[] moons = new MoonView[2];
        final CometView[] comets = new CometView[2];
        long twinkledAt;

        public Motion(Context c) {
            super(c);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            setClickable(false);
            setFocusable(false);
            twinkles = new View(c) {
                final Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas cv) { stars(cv, sp, getWidth(), getHeight(), TWINKLE, 317, 293, 1f); }
                @Override public boolean hasOverlappingRendering() { return false; }
            };
            addView(twinkles, new LayoutParams(-1, -1));
            for (int i = 0; i < 2; i++) {
                moons[i] = new MoonView(c, i);
                addView(moons[i], new LayoutParams(Ui.dp(18), Ui.dp(18)));
            }
            comets[0] = new CometView(c, 180, 0.06f, 0, 11);
            comets[1] = new CometView(c, 130, 0.38f, 5.5f, 13);
            for (CometView cv : comets) addView(cv, new LayoutParams(Ui.dp(cv.lenDp), Math.round(6 * Ui.density)));
            Fx.register(this, Fx.BACKDROP);
        }

        @Override public boolean hasOverlappingRendering() { return false; }

        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); place(); Fx.wake(); }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) { super.onSizeChanged(w, h, ow, oh); place(); }

        /** Puts everything where it is now (or where it starts, when less motion is asked for). */
        void place() {
            if (getWidth() == 0) return;
            twinkledAt = 0;
            if (Fx.motion()) step();
            else {
                twinkles.setAlpha(1f);
                for (MoonView m : moons) m.place(0);
                for (CometView cv : comets) cv.setVisibility(INVISIBLE);
            }
        }

        /** Moves the sky to now; answers how soon the next step is wanted (every frame while a comet flies). */
        long step() {
            int w = getWidth();
            if (w == 0) return 250;
            float t = Fx.now();
            long ms = SystemClock.uptimeMillis();
            if (ms - twinkledAt >= 120) { twinkles.setAlpha(twinkle(t)); twinkledAt = ms; }
            boolean moon = false;
            for (MoonView m : moons) moon |= m.place(t);
            float a = cometAt(t, comets[0].delay, comets[0].period), b = cometAt(t, comets[1].delay, comets[1].period);
            // never two on screen: the one that set out first keeps the sky
            if (a >= 0 && b >= 0) { if (a * 11 * 0.12f > b * 13 * 0.12f) b = -1; else a = -1; }
            comets[0].place(a, w, getHeight());
            comets[1].place(b, w, getHeight());
            if (a >= 0 || b >= 0) return 16;
            return moon ? 33 : 120;
        }
    }

    static final class MoonView extends View {
        final int index;
        final Paint m = new Paint(Paint.ANTI_ALIAS_FLAG);
        MoonView(Context c, int index) { super(c); this.index = index; }
        @Override protected void onDraw(Canvas c) { moon(c, m, getWidth() / 2f, getHeight() / 2f, index == 0 ? Ui.MINT : Ui.VIOLET); }
        @Override public boolean hasOverlappingRendering() { return false; }
        /** Moves the moon to time t; true when it is in the sky. */
        boolean place(float t) {
            View sky = (View) getParent();
            int w = sky.getWidth();
            float[] at = moonAt(index, t, w);
            boolean shows = moonShows(at, w);
            setVisibility(shows ? VISIBLE : INVISIBLE);
            if (shows) {   // sized by its layout params, which hold before its first layout too
                setTranslationX(at[0] - getLayoutParams().width / 2f);
                setTranslationY(at[1] - getLayoutParams().height / 2f);
            }
            return shows;
        }
    }

    /** A streak at 24°, tail fading in from nothing, crossing 130% of the width in the first 12% of its period. */
    static final class CometView extends View {
        final float lenDp, top, delay, period;
        final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        int shaderW = -1;
        CometView(Context c, float lenDp, float top, float delay, float period) {
            super(c);
            this.lenDp = lenDp; this.top = top; this.delay = delay; this.period = period;
            setRotation(24);
            setVisibility(INVISIBLE);
        }
        @Override public boolean hasOverlappingRendering() { return false; }
        @Override protected void onDraw(Canvas c) {
            float len = getWidth(), th = 1.5f * Ui.density, cy = getHeight() / 2f;
            if (shaderW != getWidth()) {
                shaderW = getWidth();
                int sc = Ui.STAR;
                LinearGradient g = new LinearGradient(0, 0, len, 0, Ui.alpha(sc, 0), Ui.alpha(sc, 0xF2), Shader.TileMode.CLAMP);
                core.setColor(0xFFFFFFFF);
                core.setShader(g);
                glow.setShader(g);
                glow.setAlpha(60);
            }
            c.drawRoundRect(0, cy - th * 2, len, cy + th * 2, th * 2, th * 2, glow);
            c.drawRoundRect(0, cy - th / 2, len, cy + th / 2, th / 2, th / 2, core);
        }
        /** f: 0..1 through the flight, or -1 when this comet is not in the sky. */
        void place(float f, int w, int h) {
            if (f < 0) { setVisibility(INVISIBLE); return; }
            float d = Ui.density, len = lenDp * d, th = 1.5f * d;
            float u = f * 0.12f;   // fraction of the whole period
            float op = u < 0.02f ? u / 0.02f : 1f - (u - 0.02f) / 0.10f;
            float cx = -0.2f * w + len / 2 + 1.3f * w * f, cy = top * h + th / 2 + 0.58f * w * f;
            setTranslationX(cx - getLayoutParams().width / 2f);
            setTranslationY(cy - getLayoutParams().height / 2f);
            setAlpha(Math.max(0f, Math.min(1f, op)));
            setVisibility(VISIBLE);
        }
    }
}
