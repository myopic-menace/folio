package com.ev.folio;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/**
 * The Duskfall backdrop, the window background of every Folio screen: one fixed vertical fade from sky top #04091A
 * through dusk blue #141F38 at 55% to true black #000103. Nothing else sits behind the cards: no stars, moons, comets,
 * glows or rings, and nothing moves.
 */
public class Backdrop extends Drawable {
    final Paint p = new Paint(Paint.DITHER_FLAG);
    int lh = -1, ltop;

    /** The flag is kept for older call sites; every screen has the same still backdrop. */
    public Backdrop(boolean ignored) {}

    public Backdrop() {}

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) return;
        if (b.height() != lh || b.top != ltop) {
            lh = b.height(); ltop = b.top;
            p.setShader(new LinearGradient(0, b.top, 0, b.bottom, new int[]{Ui.SKY_TOP, Ui.SKY_MID, Ui.BG}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        }
        c.drawRect(b, p);
    }

    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(ColorFilter cf) {}
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
