package com.ev.folio;

import android.animation.ValueAnimator;
import android.graphics.*;
import android.view.View;

/**
 * Duskfall has no ambient effects: no shimmer, no glare, no sparks and nothing that moves at rest ("avoid bounce,
 * flashes, ripples and perpetual motion"). What is left is the one question every animation asks first: does the
 * device want motion? With Remove animations on, everything renders its final state at once. The other calls are kept
 * so older call sites need no change; they do nothing.
 */
public final class Fx {
    private Fx() {}

    public static final int SHIMMER = 1, GLARE = 2, BACKDROP = 3;
    /** Tag key for a control's corner radius in dp. */
    public static final int R_TAG = 0x7f0f0001;

    /** False when the device asks for less motion: everything appears in place, with no rise, scale or travel. */
    public static boolean motion() {
        try { return ValueAnimator.areAnimatorsEnabled(); } catch (Throwable t) { return true; }
    }

    public static void glareOnce() {}
    public static void spark(View v) {}
    public static void register(Object o, int kind) {}
    public static void unregister(Object o) {}
    public static void wake() {}
    public static void freeze(View v) {}
    static boolean isFrozen(View v) { return false; }
    public static void setResumed(boolean r) {}
    public static void shimmer(Canvas c, RectF box, float rx, float ry, Paint p) {}
    public static void glare(Canvas c, RectF box, float[] radii, Path clip, Paint p) {}
}
