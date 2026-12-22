package com.ev.folio;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewParent;

/**
 * The Duskfall 2.1 card where it stands on the art: the same card as {@link Glass}'s, with its piece of the blurred art
 * ({@link Art#blurred}) under the fill. The card and the art scroll together, so a card keeps the same piece wherever
 * the page is.
 *
 * CARD   the card: blurred art, #090D1B at 46%, the 145° sheen, the faint outline and the raised shadow.
 * CIRCLE a round icon button: the same fill and outline, no shadow (small things on the art are not raised).
 *
 * With Android's "Reduce blur effects" on, the fill is solid #0E1424, as the standard asks.
 */
final class Frost extends Drawable {
    static final int CARD = 0, CIRCLE = 1;

    final int mode;
    final Art art;
    /** The view this is the background of, and the scrolling page it sits in: they say which piece of the art is behind it. */
    final View on, page;
    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    final RectF box = new RectF();
    final Path shape = new Path();
    final Matrix m = new Matrix();
    LinearGradient sheen;
    float r;

    private Frost(int mode, Art art, View on, View page) {
        this.mode = mode; this.art = art; this.on = on; this.page = page;
    }

    /** Frosted glass for a view on the art; page is the list the art scrolls with. */
    static Frost glass(View on, View page, Art art, boolean circle) { return new Frost(circle ? CIRCLE : CARD, art, on, page); }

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
        sheen = slant(box, 145, Glass.SHEEN, null);
        shape.reset();
        shape.addRoundRect(box, r, r, Path.Direction.CW);
    }

    void fill(Canvas c, int color, Shader s) {
        p.setColor(s == null ? color : 0xFFFFFFFF);
        p.setShader(s);
        c.drawRoundRect(box, r, r, p);
    }

    @Override public void draw(Canvas c) {
        if (box.isEmpty()) return;
        if (mode == CARD) Glass.shadow(c, box, r, shape);
        if (art.blurred == null || reduced(on.getContext())) fill(c, Glass.SOLID, null);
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
            fill(c, Glass.FROST, null);
        }
        fill(c, 0, sheen);
        p.setShader(null);
        Glass.outline(c, box, r, Glass.LINE);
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
        o.setAlpha(0f);     // the shadow is drawn here
    }

    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(ColorFilter cf) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
