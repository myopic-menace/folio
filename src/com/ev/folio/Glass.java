package com.ev.folio;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/**
 * Moonglass Frosted Satin glass, drawn in one pass.
 *
 * CARD   cards, the hero and lists: the panel fill .55 at the top to .66 at the bottom, laid over a frost of the sky
 *        (Android cannot blur what scrolls behind a card cheaply, so the frost hides stars and rings the way a 38px
 *        blur would), a white sheen 13% to 3% at 150°, a 21% white edge, a 20% line just inside the top, and the inner
 *        line: 1px white 10%, 6dp inside.
 * FLOAT  bars, docks and pills that float over pages and covers: the same layers on a denser panel (92%), so a white
 *        page never shows through the words on them. No inner line (they are not cards).
 * SHEET  bottom sheets: 34dp top corners, the sheet panel (85% over the blurred screen, solid where nothing is
 *        blurred), the brighter sheet sheen (18% to 6%). Sheets and toasts do not glare.
 * CIRCLE round glass buttons.
 *
 * Everything but sheets glares: a reflection glides across every 8 seconds, all glass in step.
 */
public class Glass extends Drawable {
    public static final int CARD = 0, FLOAT = 1, SHEET = 2, CIRCLE = 3;
    final int mode;
    final float rDp;
    boolean inner, glare, solid;
    int edge = 0x36FFFFFF;
    final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint gl = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Path path = new Path(), edgePath = new Path(), topPath = new Path(), innerPath = new Path();
    final RectF box = new RectF();
    LinearGradient panelShader, sheenShader, topShader;

    public Glass(int mode, float radiusDp) {
        this.mode = mode;
        this.rDp = radiusDp;
        inner = mode == CARD;
        glare = mode != SHEET;
        line.setStyle(Paint.Style.STROKE);
        if (glare) Fx.register(this, Fx.GLARE);
    }

    /** A sheet with nothing blurred behind it is solid, so no page text shows through. */
    public Glass solid(boolean s) { solid = s; onBoundsChange(getBounds()); return this; }
    public Glass inner(boolean on) { inner = on; return this; }
    /** The edge colour (a focused field takes accent 2). */
    public Glass edge(int color) { edge = color; invalidateSelf(); return this; }
    /** Toasts do not glare. */
    public Glass noGlare() { glare = false; Fx.unregister(this); return this; }

    float radius(float w, float h) {
        if (mode == CIRCLE) return Math.min(w, h) / 2f;
        return Math.min(Ui.dp(rDp), Math.min(w, h) / 2f);
    }

    void shape(Path p, RectF r, float rad) {
        p.reset();
        if (mode == SHEET) p.addRoundRect(r, new float[]{rad, rad, rad, rad, 0, 0, 0, 0}, Path.Direction.CW);
        else p.addRoundRect(r, rad, rad, Path.Direction.CW);
    }

    @Override protected void onBoundsChange(Rect b) {
        if (b.width() <= 0 || b.height() <= 0) return;
        box.set(b);
        float w = box.width(), h = box.height(), rad = radius(w, h), px = Math.max(1, Ui.dp(1));
        shape(path, box, rad);
        RectF e = new RectF(box); e.inset(px / 2, px / 2);
        shape(edgePath, e, Math.max(0, rad - px / 2));
        RectF t = new RectF(box); t.inset(px * 1.5f, px * 1.5f);
        shape(topPath, t, Math.max(0, rad - px * 1.5f));
        float in = Ui.dp(6);
        RectF ir = new RectF(box); ir.inset(in + px / 2, in + px / 2);
        shape(innerPath, ir, Math.max(Ui.dp(4), rad - in));
        int pc = Ui.PANEL_RGB;
        if (mode == CARD || mode == CIRCLE) panelShader = new LinearGradient(0, box.top, 0, box.bottom, Ui.alpha(pc, 0x8C), Ui.alpha(pc, 0xA8), Shader.TileMode.CLAMP);
        else panelShader = null;
        // 150°: towards the bottom right, mostly down; the gradient line runs through the centre
        float dx = 0.5f, dy = 0.866f, len = w * dx + h * dy, cx = box.centerX(), cy = box.centerY();
        int a0 = mode == SHEET ? 0x29 : 0x20, a1 = mode == SHEET ? 0x0E : 0x07;
        sheenShader = new LinearGradient(cx - dx * len / 2, cy - dy * len / 2, cx + dx * len / 2, cy + dy * len / 2,
                new int[]{Ui.alpha(0xFFFFFF, a0), Ui.alpha(0xFFFFFF, a1), Ui.alpha(0xFFFFFF, a1)}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        topShader = new LinearGradient(0, box.top, 0, box.top + Math.max(px * 3, Math.min(rad, h / 2) * 0.7f), 0x33FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
    }

    @Override public void draw(Canvas c) {
        if (box.isEmpty()) return;
        fill.setShader(null);
        if (mode == CARD || mode == CIRCLE) {
            fill.setColor(Ui.alpha(Ui.BG, 0xB0));       // the frost: what a blur would do to stars behind
            c.drawPath(path, fill);
            fill.setColor(0xFFFFFFFF);
            fill.setShader(panelShader);
            c.drawPath(path, fill);
        } else {
            int a = mode == SHEET ? (solid ? 0xFF : 0xD9) : 0xF2;
            fill.setColor(Ui.alpha(Ui.PANEL_RGB, a));
            c.drawPath(path, fill);
        }
        fill.setColor(0xFFFFFFFF);
        fill.setShader(sheenShader);
        c.drawPath(path, fill);
        fill.setShader(null);
        if (glare) Fx.glare(c, box, null, path, gl);
        float px = Math.max(1, Ui.dp(1));
        line.setStrokeWidth(px);
        line.setShader(null);
        line.setColor(edge);
        c.drawPath(edgePath, line);
        line.setColor(0xFFFFFFFF);
        line.setShader(topShader);
        c.drawPath(topPath, line);
        line.setShader(null);
        if (inner) {
            line.setColor(0x1AFFFFFF);
            c.drawPath(innerPath, line);
        }
    }

    @Override public void getOutline(Outline o) {
        Rect b = getBounds();
        if (mode == CIRCLE) o.setOval(b);
        else if (mode == SHEET) o.setRect(b);
        else o.setRoundRect(b, radius(b.width(), b.height()));
    }

    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(ColorFilter cf) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
