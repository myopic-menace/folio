package com.ev.folio;

import android.animation.ValueAnimator;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewGroupOverlay;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Moonglass effects and their clock. Three effects run together: shimmer (a light sweep across palette fills every
 * 3.2s), glare (a reflection gliding across glass every 8s) and spark (a ring of light when a choice is made).
 * One shared clock drives them, so every card glares in step, as on the standard's page. The clock asks for a frame
 * only when something on screen moves: about 30 a second for the slow sweeps, every frame while a comet crosses,
 * and none at all when the device asks for less motion (Remove animations), when the app is in the background, or
 * when nothing that moves is showing.
 */
public final class Fx {
    private Fx() {}

    /** What a registered drawable or view does: sweeps continuously, glares on the shared 8s clock, or decides itself. */
    public static final int SHIMMER = 1, GLARE = 2, BACKDROP = 3;

    /** Seconds on the shared clock. */
    static final long T0 = SystemClock.uptimeMillis();
    public static float now() { return (SystemClock.uptimeMillis() - T0) / 1000f; }

    static boolean resumed = true;

    /** False when the device asks for less motion: everything appears in place and the effects stop. */
    public static boolean motion() {
        try { return ValueAnimator.areAnimatorsEnabled(); } catch (Throwable t) { return true; }
    }

    // ---------------- Shimmer ----------------
    /**
     * Where the shimmer band is across a box w wide and h tall: draws a 110° band, 55% white at its centre, fading to
     * nothing 15% of the gradient line either side (CSS: 35% 50% 65% over a 250% wide layer, moving 150% to -60%).
     */
    public static void shimmer(Canvas c, RectF box, float rx, float ry, Paint p) {
        if (!motion()) return;
        float w = box.width(), h = box.height();
        if (w <= 0 || h <= 0) return;
        float t = (now() % 3.2f) / 3.2f;
        float pos = 1.5f - 2.1f * t;                       // background-position 150% → -60%
        float cx = box.left + (-1.5f * w * pos) + 1.25f * w; // centre of the 250% layer
        float cy = box.top + h / 2f;
        float dx = 0.9397f, dy = 0.3420f;                  // 110°
        float len = 2.5f * w * dx + h * dy, half = 0.15f * len;
        if (cx + half * 3 < box.left || cx - half * 3 > box.right) return;
        p.setShader(new LinearGradient(cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half,
                new int[]{0x00FFFFFF, 0x8CFFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        p.setColor(0xFFFFFFFF);
        c.drawRoundRect(box, rx, ry, p);
        p.setShader(null);
    }

    // ---------------- Glare ----------------
    static final android.view.animation.Interpolator EASE = new android.view.animation.PathInterpolator(0.42f, 0f, 0.58f, 1f);

    /** Glare position 1 (resting before) to 0 (resting after); moves between 15% and 60% of each 8s pass. */
    static float glarePos() {
        if (!motion()) return -1;
        float c = (now() % 8f) / 8f;
        if (c < 0.15f) return 1f;
        if (c > 0.6f) return 0f;
        return 1f - EASE.getInterpolation((c - 0.15f) / 0.45f);
    }

    static boolean glareMoving() {
        float c = (now() % 8f) / 8f;
        return c >= 0.15f && c <= 0.6f;
    }

    /**
     * A reflection across glass: a 115° band, 15% white at its centre, 8% of the gradient line either side, on a layer
     * three times as wide as the glass (CSS: 42% 50% 58%, 300% wide, moving 100% → 0%).
     */
    public static void glare(Canvas c, RectF box, float[] radii, Path clip, Paint p) {
        float pos = glarePos();
        if (pos < 0) return;
        float w = box.width(), h = box.height();
        if (w <= 0 || h <= 0) return;
        float cx = box.left + (-2f * w * pos) + 1.5f * w, cy = box.top + h / 2f;
        float dx = 0.9063f, dy = 0.4226f;                  // 115°
        float len = 3f * w * dx + h * dy, half = 0.08f * len;
        // skip when the band misses the glass entirely
        float s0 = Float.MAX_VALUE, s1 = -Float.MAX_VALUE;
        float[] xs = {box.left, box.right}, ys = {box.top, box.bottom};
        for (float x : xs) for (float y : ys) { float s = (x - cx) * dx + (y - cy) * dy; s0 = Math.min(s0, s); s1 = Math.max(s1, s); }
        if (s1 < -half || s0 > half) return;
        p.setShader(new LinearGradient(cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half,
                new int[]{0x00FFFFFF, 0x26FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        p.setColor(0xFFFFFFFF);
        c.drawPath(clip, p);
        p.setShader(null);
    }

    // ---------------- Spark ----------------
    /**
     * A ring of light the moment a choice is made: accent 2 at 75%, growing from the control's edge out to 14dp and
     * fading over 700ms. Drawn in the parent's overlay so it can spill past the control.
     */
    public static void spark(final View v) {
        if (v == null || !motion() || !(v.getParent() instanceof ViewGroup) || v.getWidth() == 0) return;
        final ViewGroup parent = (ViewGroup) v.getParent();
        float corner = v.getTag(R_TAG) instanceof Float ? Ui.dp((Float) v.getTag(R_TAG)) : Math.min(v.getWidth(), v.getHeight()) / 2f;
        final Spark d = new Spark(corner);
        d.setBounds(v.getLeft(), v.getTop(), v.getRight(), v.getBottom());
        final ViewGroupOverlay ov = parent.getOverlay();
        ov.add(d);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(700);
        a.setInterpolator(new android.view.animation.PathInterpolator(0f, 0f, 0.58f, 1f));   // ease-out
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator an) { d.t = (Float) an.getAnimatedValue(); d.invalidateSelf(); }
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) { ov.remove(d); }
        });
        a.start();
    }

    static final class Spark extends Drawable {
        float t;
        final float corner;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rf = new RectF();
        Spark(float corner) { this.corner = corner; p.setStyle(Paint.Style.STROKE); }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float spread = Ui.dp(14) * t;
            if (spread < 0.5f) return;
            p.setStrokeWidth(spread);
            p.setColor(Ui.alpha(Ui.BLUE, Math.round(0xBF * (1 - t))));
            rf.set(b.left - spread / 2, b.top - spread / 2, b.right + spread / 2, b.bottom + spread / 2);
            float cr = Math.min(corner, Math.min(b.width(), b.height()) / 2f) + spread / 2;
            c.drawRoundRect(rf, cr, cr, p);
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Tag key for a control's corner radius in dp (pills need none: they use half their height). */
    public static final int R_TAG = 0x7f0f0001;

    // ---------------- The clock ----------------
    static final Map<Object, Integer> clients = new WeakHashMap<>();
    static final Handler H = new Handler(Looper.getMainLooper());
    static boolean scheduled, glareWas;

    /** Registers a drawable or a view to be redrawn while its effect moves (only while it is on screen). */
    public static void register(Object o, int kind) {
        if (o == null) return;
        clients.put(o, kind);
        schedule(0);
    }

    public static void unregister(Object o) { clients.remove(o); }

    /** The app came to the front or went to the back. */
    public static void setResumed(boolean r) {
        resumed = r;
        if (r) schedule(0);
    }

    static final Choreographer.FrameCallback FRAME = new Choreographer.FrameCallback() {
        public void doFrame(long t) { scheduled = false; tick(); }
    };
    static final Runnable LATER = new Runnable() { public void run() { scheduled = false; tick(); } };

    static void schedule(long delayMs) {
        if (scheduled || !resumed) return;
        scheduled = true;
        if (delayMs <= 17) Choreographer.getInstance().postFrameCallback(FRAME);
        else H.postDelayed(LATER, delayMs);
    }

    static View viewOf(Object o) {
        if (o instanceof View) return (View) o;
        if (o instanceof Drawable) {
            Drawable.Callback cb = ((Drawable) o).getCallback();
            if (cb instanceof View) return (View) cb;
            if (cb instanceof Drawable) return viewOf(cb);
        }
        return null;
    }

    static boolean onScreen(View v) {
        return v != null && v.isAttachedToWindow() && v.getWindowVisibility() == View.VISIBLE && v.isShown();
    }

    static void tick() {
        if (!resumed || clients.isEmpty() || !motion()) return;
        long next = 250;
        boolean glare = glareMoving();
        boolean glareFrame = glare || glareWas;   // one more frame after the pass settles the band at rest
        glareWas = glare;
        ArrayList<Object> live = new ArrayList<>(clients.keySet());
        for (Object o : live) {
            Integer k = clients.get(o);
            if (k == null) continue;
            View v = viewOf(o);
            if (!onScreen(v)) continue;
            if (k == SHIMMER) { inval(o); next = Math.min(next, 33); }
            else if (k == GLARE) { if (glareFrame) inval(o); next = Math.min(next, glare ? 33 : untilGlare()); }
            else if (k == BACKDROP && o instanceof Backdrop) {
                long want = ((Backdrop) o).frameDelay();
                if (want >= 0) { inval(o); next = Math.min(next, want); }
            }
        }
        schedule(Math.max(8, next));
    }

    static long untilGlare() {
        float c = (now() % 8f) / 8f;
        float wait = c < 0.15f ? (0.15f - c) * 8f : (1.15f - c) * 8f;
        return Math.max(33, Math.round(wait * 1000));
    }

    static void inval(Object o) {
        if (o instanceof Drawable) ((Drawable) o).invalidateSelf();
        else if (o instanceof View) ((View) o).invalidate();
    }
}
