package com.ev.folio;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;

/** Hue/saturation/brightness picker: a saturation–brightness pad over a hue strip. */
public class ColorPicker extends LinearLayout {
    public interface Listener { void changed(int color, boolean fromUser); }

    final float[] hsv = new float[3];
    final Listener listener;
    final Pad pad;
    final HueBar hue;

    public ColorPicker(Context c, int color, Listener l) {
        super(c);
        listener = l;
        setOrientation(VERTICAL);
        Color.colorToHSV(color, hsv);
        pad = new Pad(c);
        addView(pad, new LayoutParams(-1, Ui.dp(190)));
        hue = new HueBar(c);
        LayoutParams hl = new LayoutParams(-1, Ui.dp(30));
        hl.topMargin = Ui.dp(16);
        addView(hue, hl);
    }

    public int color() { return Color.HSVToColor(hsv); }

    public void set(int color) {
        Color.colorToHSV(color, hsv);
        pad.invalidate();
        hue.invalidate();
        listener.changed(color(), false);
    }

    void changed() {
        pad.invalidate();
        hue.invalidate();
        listener.changed(color(), true);
    }

    static void ring(Canvas c, float x, float y, float r, int fill) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0x55000000);
        c.drawCircle(x, y + Ui.dp(1), r + Ui.dp(1.5f), p);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(x, y, r, p);
        p.setColor(fill);
        c.drawCircle(x, y, r - Ui.dp(3), p);
    }

    /** Saturation left→right, brightness top→bottom. */
    class Pad extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path clip = new Path();
        final RectF rf = new RectF();
        Pad(Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = Ui.dp(16);
            rf.set(0, 0, w, h);
            clip.reset();
            clip.addRoundRect(rf, r, r, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            p.setShader(null);
            p.setColor(Color.HSVToColor(new float[]{hsv[0], 1, 1}));
            c.drawRect(rf, p);
            p.setShader(new LinearGradient(0, 0, w, 0, 0xFFFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawRect(rf, p);
            p.setShader(new LinearGradient(0, 0, 0, h, 0x00000000, 0xFF000000, Shader.TileMode.CLAMP));
            c.drawRect(rf, p);
            p.setShader(null);
            c.restore();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1, Ui.dp(0.8f)));
            p.setColor(Ui.STROKE);
            c.drawRoundRect(rf, r, r, p);
            p.setStyle(Paint.Style.FILL);
            ring(c, hsv[1] * w, (1 - hsv[2]) * h, Ui.dp(12), color());
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
            hsv[1] = Math.max(0, Math.min(1, e.getX() / getWidth()));
            hsv[2] = Math.max(0, Math.min(1, 1 - e.getY() / getHeight()));
            changed();
            return true;
        }
    }

    /** Rainbow strip for hue. */
    class HueBar extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rf = new RectF();
        HueBar(Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), pad = h / 2;
            rf.set(0, h * 0.2f, w, h * 0.8f);
            p.setShader(new LinearGradient(pad, 0, w - pad, 0, rainbow(), null, Shader.TileMode.CLAMP));
            c.drawRoundRect(rf, h * 0.3f, h * 0.3f, p);
            p.setShader(null);
            float x = pad + (w - 2 * pad) * hsv[0] / 360f;
            ring(c, x, h / 2, h / 2 - Ui.dp(1), Color.HSVToColor(new float[]{hsv[0], 1, 1}));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
            float pad = getHeight() / 2f;
            hsv[0] = Math.max(0, Math.min(359.9f, (e.getX() - pad) / (getWidth() - 2 * pad) * 360f));
            changed();
            return true;
        }
    }

    static int[] rainbow() {
        int[] c = new int[13];
        for (int i = 0; i < c.length; i++) c[i] = Color.HSVToColor(new float[]{i * 30 % 360, 1, 1});
        c[12] = c[0];
        return c;
    }

    /** Swatch for "Custom": a rainbow ring, with the chosen colour inside once one is set. */
    public static class RainbowDot extends Drawable {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int inner;
        public RainbowDot(int inner) { this.inner = inner; }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float cx = b.exactCenterX(), cy = b.exactCenterY(), r = Math.min(b.width(), b.height()) / 2f;
            p.setShader(new SweepGradient(cx, cy, rainbow(), null));
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);
            p.setColor(0xFF10151F);
            c.drawCircle(cx, cy, r * 0.74f, p);
            if (inner != 0) {
                p.setColor(inner);
                c.drawCircle(cx, cy, r * 0.58f, p);
            } else {
                p.setColor(Ui.TEXT);
                p.setStrokeWidth(r * 0.12f);
                p.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(cx - r * 0.28f, cy, cx + r * 0.28f, cy, p);
                c.drawLine(cx, cy - r * 0.28f, cx, cy + r * 0.28f, p);
            }
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
