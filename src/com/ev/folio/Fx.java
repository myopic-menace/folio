package com.ev.folio;

import android.animation.ValueAnimator;

/**
 * Duskfall has no ambient effects: no shimmer, no glare, no sparks and nothing that moves at rest ("avoid bounce,
 * flashes, ripples and perpetual motion"). What is left is the one question every animation asks first: does the
 * device want motion? With Remove animations on, everything renders its final state at once.
 */
public final class Fx {
    private Fx() {}

    /** False when the device asks for less motion: everything appears in place, with no rise, scale or travel. */
    public static boolean motion() {
        try { return ValueAnimator.areAnimatorsEnabled(); } catch (Throwable t) { return true; }
    }
}
