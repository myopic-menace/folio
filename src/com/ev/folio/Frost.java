package com.ev.folio;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewParent;

/**
 * Duskfall 2.0's glass. Not to be confused with {@link Glass}, which is the soft raised card.
 *
 * CARD   frosted glass, only for things standing on the art: its piece of the blurred art ({@link Art#blurred}), #090D1B
 *        at 46%, a 145° sheen (#D6E2FF 14% to #A0AAE6 4%) and the outline. The card and the art scroll together, so a
 *        card keeps the same piece wherever the page is.
 * CIRCLE the same as a round icon button.
 * BAR    Outline Glass, for bars that content moves under: #090D1B at 92%, a left to right tint and the outline.
 *
 * With Android's "Reduce blur effects" on, frosted glass is a solid #0E1424 panel, as the standard asks.
 */
final class Frost extends Drawable {
    static final int CARD = 0, CIRCLE = 1, BAR = 2;
    static final int SOLID = 0xFF0E1424, BASE = 0x75090D1B, BAR_BASE = 0xEB090D1B;
    static final int[] SHEEN = {0x24D6E2FF, 0x0AA0AAE6}, TINT = {0x3D8FE0DE, 0x3893A0F2, 0x3DCBA2EA};
    static final int[] LINE = {0xFFFFFFFF, 0x6BE3EAFF, 0xBFF3EBFF};
    static final float[] LINE_AT = {0f, 0.45f, 1f};

    final int mode;
    final Art art;
    /** The view this is the background of, and the scrolling page it sits in: they say which piece of the art is behind it. */
    final View on, page;
    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    final RectF box = new RectF(), edge = new RectF();
    final Matrix m = new Matrix();
    LinearGradient sheen;
    float r;

    private Frost(int mode, Art art, View on, View page) {
        this.mode = mode; this.art = art; this.on = on; this.page = page;
        line.setStyle(Paint.Style.STROKE);
    }

    /** Frosted glass for a view on the art; page is the list the art scrolls with. */
    static Frost glass(View on, View page, Art art, boolean circle) { return new Frost(circle ? CIRCLE : CARD, art, on, page); }

    /** Outline Glass for a bar. */
    static Frost bar() { return new Frost(BAR, null, null, null); }

    static boolean reduced(android.content.Context c) {
        try { return android.provider.Settings.Global.getInt(c.getContentResolver(), "disable_window_blurs", 0) == 1; }
        catch (RuntimeException e) { return false; }
    }

    /** A CSS linear-gradient at an angle across a box. */
    static LinearGradient slant(RectF b, float degrees, int[] colors, float[] at) {
        double a = Math.toRadians(degrees - 90);
        float dx = (float) Math.cos(a), dy = (float) Math.sin(a), len = (Math.abs(b.width() * dx) + Math.abs(b.height() * dy)) / 2;
        return new LinearGradient(b.centerX() - dx * len, b.centerY() - dy * len, b.centerX() + dx * len, b.centerY() + dy * len, colors, at, Shader.TileMode.CLAMP);
    }

    @Override protected void onBoundsChange(Rect b) {
        if (b.isEmpty()) return;
        box.set(b);
        r = mode == CIRCLE ? Math.min(box.width(), box.height()) / 2 : Math.min(Ui.dp(Ui.R_CARD), Math.min(box.width(), box.height()) / 2);
        sheen = mode == BAR ? slant(box, 100, TINT, null) : slant(box, 145, SHEEN, null);
        float w = Ui.density * 1.3f;
        edge.set(box);
        edge.inset(w / 2, w / 2);
        line.setStrokeWidth(w);
        line.setShader(slant(box, 140, LINE, LINE_AT));
        line.setAlpha(158);     // the whole line at 62%
    }

    void fill(Canvas c, int color, Shader s) {
        p.setColor(s == null ? color : 0xFFFFFFFF);
        p.setShader(s);
        c.drawRoundRect(box, r, r, p);
    }

    @Override public void draw(Canvas c) {
        if (box.isEmpty()) return;
        if (mode == BAR) fill(c, BAR_BASE, null);
        else if (art.blurred == null || reduced(on.getContext())) fill(c, SOLID, null);
        else {
            // where this view stands on the page, measured from the art's top edge; the row's own scroll position doesn't count
            float x = 0, y = page.getPaddingTop();
            for (View v = on; v != page; ) {
                x += v.getLeft();
                ViewParent up = v.getParent();
                if (!(up instanceof View) || up == page) break;
                y += v.getTop();
                v = (View) up;
            }
            m.setScale(Art.SMALL * Ui.density, Art.SMALL * Ui.density);
            m.postTranslate(-x, -y);
            art.blurred.setLocalMatrix(m);
            fill(c, 0, art.blurred);
            fill(c, BASE, null);
        }
        fill(c, 0, sheen);
        p.setShader(null);
        c.drawRoundRect(edge, r - Ui.density * 0.65f, r - Ui.density * 0.65f, line);
    }

    /** Redraws every piece of glass under a view, after the art or the page's top edge moved. */
    static void refresh(View v) {
        if (v == null) return;
        if (v.getBackground() instanceof Frost) v.getBackground().invalidateSelf();
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) refresh(((android.view.ViewGroup) v).getChildAt(i));
    }

    @Override public void getOutline(Outline o) {
        Rect b = getBounds();
        if (mode == CIRCLE) o.setOval(b); else o.setRoundRect(b, r);
        o.setAlpha(0f);     // glass throws no shadow
    }

    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(ColorFilter cf) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
