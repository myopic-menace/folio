package com.ev.folio;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/**
 * The Duskfall backdrop, the window background of every Folio screen: one fixed vertical fade from sky top #04091A
 * through dusk blue #141F38 at 55% to true black #000103. The library, which has the art ({@link Art}) at its top, uses
 * the darker fade that meets it: #0D1529 at 46% and #0B1224 at 62%. Nothing moves.
 */
public class Backdrop extends Drawable {
    final Paint p = new Paint(Paint.DITHER_FLAG);
    int lh = -1, ltop;

    static final int[] FADE = {Ui.SKY_TOP, Ui.SKY_MID, Ui.BG}, UNDER = {Ui.SKY_TOP, 0xFF0D1529, 0xFF0B1224, Ui.BG};
    static final float[] FADE_AT = {0f, 0.55f, 1f}, UNDER_AT = {0f, 0.46f, 0.62f, 1f};
    final boolean under;

    /** under = the darker fade for the screen with the art. */
    public Backdrop(boolean under) { this.under = under; }

    public Backdrop() { this(false); }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) return;
        if (b.height() != lh || b.top != ltop) {
            lh = b.height(); ltop = b.top;
            p.setShader(new LinearGradient(0, b.top, 0, b.bottom, under ? UNDER : FADE, under ? UNDER_AT : FADE_AT, Shader.TileMode.CLAMP));
        }
        c.drawRect(b, p);
    }

    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(ColorFilter cf) {}
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
