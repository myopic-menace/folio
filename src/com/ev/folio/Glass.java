package com.ev.folio;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/**
 * Folio's surfaces. Duskfall 2.1 has one card everywhere (the frosted card standing on the art is {@link Frost}, which
 * shares the outline and shadow drawn here):
 *
 *   fill      #090D1B at 46% under a 145° sheen, #D6E2FF 14% to #A0AAE6 4%
 *   outline   1px inside the edge, white 13%
 *   shadow    -5 -6 16 white 9%,  8 11 19 -3 black 80%,  2 4 6 black 38%
 *
 * The fill lets what is behind show, so the shadow is only drawn outside the card's own shape. The shadows are drawn
 * past the drawable's bounds, so the screens let their views draw outside themselves ({@link Ui#unclip}).
 *
 * CARD   cards and lists standing on the backdrop or a sheet: the card above, 22dp corners.
 * FLOAT  bars and cards that books scroll under (search, selecting, Optimize, busy): the same card with the standard's
 *        solid fill, #0E1424, since Android cannot blur what scrolls behind and covers must not show through.
 * SHEET  bottom sheets: 22dp top corners, the sheet fill rgba(9,13,25,.96), as in 2.0.
 * DIALOG centred confirmations: the sheet fill with 22dp corners all round.
 * TOAST  toasts and undo bars: the sheet fill as a full pill.
 * PAGE   the bars, dock and pills over a page being read, and text fields: the soft raised surface of Duskfall 1.1,
 *        opaque #0A0E18 with its five-part shading. Reading pages are left alone on purpose.
 * CIRCLE a round PAGE surface.
 */
public class Glass extends Drawable {
    public static final int CARD = 0, FLOAT = 1, SHEET = 2, CIRCLE = 3, DIALOG = 4, TOAST = 5, PAGE = 6;
    /** The 1.1 raised fill and the sheet fill. */
    public static final int RAISED = 0xFF0A0E18, SHEET_FILL = 0xF5090D19;
    /** The 2.1 card: its see-through fill, its solid fill, the sheen's two ends and the outline. */
    public static final int FROST = 0x75090D1B, SOLID = 0xFF0E1424, LINE = 0x21FFFFFF;
    static final int[] SHEEN = {0x24D6E2FF, 0x0AA0AAE6};
    final int mode;
    final float rDp;
    boolean solid, shade = true;
    int edge = 0;
    final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    final Paint sh = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Path path = new Path(), edgePath = new Path(), lightRing = new Path(), darkRing = new Path();
    final RectF box = new RectF(), tmp = new RectF();
    LinearGradient sheen;
    float rad;

    public Glass(int mode, float radiusDp) {
        this.mode = mode;
        this.rDp = radiusDp;
        line.setStyle(Paint.Style.STROKE);
    }

    /** A sheet with nothing blurred behind it is fully opaque. */
    public Glass solid(boolean s) { solid = s; invalidateSelf(); return this; }
    /** Kept for older call sites: Duskfall cards have no inner line. */
    public Glass inner(boolean on) { return this; }
    /** An edge line (accent 2 on a focused field); 0 for none. */
    public Glass edge(int color) { if (color == Ui.STROKE) color = 0; edge = color; invalidateSelf(); return this; }
    /** Kept for older call sites: nothing glares any more. */
    public Glass noGlare() { return this; }
    /** No outer shadows (a surface sitting inside another one). */
    public Glass flat() { shade = false; invalidateSelf(); return this; }

    boolean topOnly() { return mode == SHEET; }
    /** The 2.1 card, see-through or solid. */
    boolean card() { return mode == CARD || mode == FLOAT; }

    static final Paint SH = new Paint(Paint.ANTI_ALIAS_FLAG), LN = new Paint(Paint.ANTI_ALIAS_FLAG);
    static final RectF T = new RectF();

    /** The 2.1 shadow around a rounded box, drawn only outside it (the card is see-through). */
    static void shadow(Canvas c, RectF box, float rad, Path shape) {
        masks();
        int save = c.save();
        c.clipOutPath(shape);
        cast(c, box, rad, -5, -6, 0, 0x17FFFFFF, mLight);
        cast(c, box, rad, 8, 11, -3, 0xCC000000, mCast);
        cast(c, box, rad, 2, 4, 0, 0x61000000, mContact);
        SH.setMaskFilter(null);
        c.restoreToCount(save);
    }

    static void cast(Canvas c, RectF box, float rad, float dx, float dy, float spread, int color, BlurMaskFilter m) {
        SH.setColor(color);
        SH.setMaskFilter(m);
        T.set(box);
        T.offset(Ui.dp(dx), Ui.dp(dy));
        T.inset(-Ui.dp(spread), -Ui.dp(spread));
        float r = Math.max(0, rad + Ui.dp(spread));
        c.drawRoundRect(T, r, r, SH);
    }

    /** The 2.1 outline: one pixel just inside the edge. */
    static void outline(Canvas c, RectF box, float rad, int color) {
        float px = Math.max(1, Ui.dp(1));
        LN.setStyle(Paint.Style.STROKE);
        LN.setStrokeWidth(px);
        LN.setColor(color);
        T.set(box);
        T.inset(px / 2, px / 2);
        c.drawRoundRect(T, Math.max(0, rad - px / 2), Math.max(0, rad - px / 2), LN);
    }

    float radius(float w, float h) {
        if (mode == CIRCLE || mode == TOAST) return Math.min(w, h) / 2f;
        return Math.min(Ui.dp(rDp), Math.min(w, h) / 2f);
    }

    void shape(Path p, RectF r, float rr) {
        p.reset();
        if (topOnly()) p.addRoundRect(r, new float[]{rr, rr, rr, rr, 0, 0, 0, 0}, Path.Direction.CW);
        else p.addRoundRect(r, rr, rr, Path.Direction.CW);
    }

    /** The ring between a big rectangle and the shape moved by (dx, dy): blurred and clipped to the shape, it is an inset shadow. */
    void ring(Path out, float dx, float dy) {
        out.reset();
        out.setFillType(Path.FillType.EVEN_ODD);
        tmp.set(box);
        tmp.inset(-Ui.dp(12), -Ui.dp(12));
        out.addRect(tmp, Path.Direction.CW);
        Path s = new Path();
        tmp.set(box);
        tmp.offset(dx, dy);
        shape(s, tmp, rad);
        out.addPath(s);
    }

    @Override protected void onBoundsChange(Rect b) {
        if (b.width() <= 0 || b.height() <= 0) return;
        box.set(b);
        float w = box.width(), h = box.height();
        rad = radius(w, h);
        shape(path, box, rad);
        float px = Math.max(1, Ui.dp(1));
        RectF e = new RectF(box); e.inset(px / 2, px / 2);
        shape(edgePath, e, Math.max(0, rad - px / 2));
        ring(lightRing, Ui.dp(1), Ui.dp(1));
        ring(darkRing, -Ui.dp(1), -Ui.dp(2));
        // 145°: towards the bottom right; the gradient line runs through the centre, white 7% to nothing
        double a = Math.toRadians(145 - 90);
        float dx = (float) Math.cos(a), dy = (float) Math.sin(a), len = Math.abs(w * dx) + Math.abs(h * dy), cx = box.centerX(), cy = box.centerY();
        sheen = card() ? new LinearGradient(cx - dx * len / 2, cy - dy * len / 2, cx + dx * len / 2, cy + dy * len / 2, SHEEN, null, Shader.TileMode.CLAMP)
                : new LinearGradient(cx - dx * len / 2, cy - dy * len / 2, cx + dx * len / 2, cy + dy * len / 2, 0x12FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
    }

    // CSS blur B is a Gaussian of sigma B/2; Android's mask filter radius r gives sigma 0.57735r + 0.5
    static float density;
    static BlurMaskFilter mLight, mCast, mContact, mEdge1, mEdge3;
    static BlurMaskFilter blur(float cssDp) {
        float sigma = Ui.dp(cssDp) / 2f;
        return new BlurMaskFilter(Math.max(0.5f, (sigma - 0.5f) / 0.57735f), BlurMaskFilter.Blur.NORMAL);
    }
    static void masks() {
        if (density == Ui.density && mLight != null) return;
        density = Ui.density;
        mLight = blur(16); mCast = blur(19); mContact = blur(6); mEdge1 = blur(1); mEdge3 = blur(3);
    }

    void outer(Canvas c, float dx, float dy, float spread, int color, BlurMaskFilter m) {
        sh.setColor(color);
        sh.setMaskFilter(m);
        tmp.set(box);
        tmp.offset(Ui.dp(dx), Ui.dp(dy));
        tmp.inset(-Ui.dp(spread), -Ui.dp(spread));
        float r = Math.max(0, rad + Ui.dp(spread));
        if (topOnly()) {
            Path p = new Path();
            p.addRoundRect(tmp, new float[]{r, r, r, r, 0, 0, 0, 0}, Path.Direction.CW);
            c.drawPath(p, sh);
        } else c.drawRoundRect(tmp, r, r, sh);
    }

    @Override public void draw(Canvas c) {
        if (box.isEmpty()) return;
        masks();
        if (card()) {
            if (shade) shadow(c, box, rad, path);
            fill.setShader(null);
            fill.setColor(mode == FLOAT ? SOLID : FROST);
            c.drawPath(path, fill);
            fill.setColor(0xFFFFFFFF);
            fill.setShader(sheen);
            c.drawPath(path, fill);
            fill.setShader(null);
            outline(c, box, rad, edge != 0 ? edge : LINE);
            return;
        }
        if (shade) {
            outer(c, -5, -6, 0, 0x18FFFFFF, mLight);
            if (!topOnly()) {
                outer(c, 8, 11, -3, 0xCF000000, mCast);
                outer(c, 2, 4, 0, 0x61000000, mContact);
            }
            sh.setMaskFilter(null);
        }
        fill.setShader(null);
        boolean sheet = mode == SHEET || mode == DIALOG || mode == TOAST;
        fill.setColor(sheet ? (solid ? SHEET_FILL | 0xFF000000 : SHEET_FILL) : RAISED);
        c.drawPath(path, fill);
        fill.setColor(0xFFFFFFFF);
        fill.setShader(sheen);
        c.drawPath(path, fill);
        fill.setShader(null);
        // the two inset edges: light along the top and left, dark along the bottom and right
        int save = c.save();
        c.clipPath(path);
        sh.setColor(0x20FFFFFF); sh.setMaskFilter(mEdge1); c.drawPath(lightRing, sh);
        sh.setColor(0x38000000); sh.setMaskFilter(mEdge3); c.drawPath(darkRing, sh);
        sh.setMaskFilter(null);
        c.restoreToCount(save);
        if (edge != 0) {
            line.setStrokeWidth(Math.max(1, Ui.dp(1)));
            line.setColor(edge);
            c.drawPath(edgePath, line);
        }
    }

    @Override public void getOutline(Outline o) {
        Rect b = getBounds();
        if (mode == CIRCLE) o.setOval(b);
        else if (mode == SHEET) o.setRect(b);
        else o.setRoundRect(b, radius(b.width(), b.height()));
        o.setAlpha(0f);   // the shading is drawn here; no system shadow on top of it
    }

    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(ColorFilter cf) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
