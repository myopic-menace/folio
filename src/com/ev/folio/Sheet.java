package com.ev.folio;

import android.app.Activity;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.*;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

/** Glass bottom sheet: slides up, frosts what's behind it, contents cascade in, swipe down to close. */
public class Sheet {
    final Activity act;
    final FrameLayout host;
    final FrameLayout scrim;
    final DragPanel panel;
    final View content;
    final View blurTarget;
    Runnable onDismiss;
    Object backCb;
    boolean closing;
    int scrimColor = 0x66000000;
    static Sheet current;

    public static Sheet show(Activity a, FrameLayout host, View content, View blurTarget) {
        if (current != null) current.dismissNow();
        Sheet s = new Sheet(a, host, content, blurTarget);
        current = s;
        return s;
    }

    public static boolean dismissCurrent() {
        if (current == null) return false;
        current.dismiss();
        return true;
    }

    Sheet(Activity a, FrameLayout host, View content, View blurTarget) {
        act = a; this.host = host; this.blurTarget = blurTarget; this.content = content;
        scrim = new FrameLayout(a);
        scrim.setBackgroundColor(scrimColor);
        scrim.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { dismiss(); } });
        panel = new DragPanel();
        panel.setOrientation(LinearLayout.VERTICAL);
        // Skyglass sheet glass: a brighter sheen over deep navy at 72% on the blurred screen (solid where nothing is blurred, so no page text shows through)
        int ga = Build.VERSION.SDK_INT >= 31 && blurTarget != null ? Ui.GLASS_A : 0xFF;
        float pr = Ui.dp(28);
        float[] radii = {pr, pr, pr, pr, 0, 0, 0, 0};
        android.graphics.drawable.GradientDrawable base = new android.graphics.drawable.GradientDrawable();
        base.setColor(Ui.alpha(0xFF0C1230, ga));
        base.setCornerRadii(radii);
        android.graphics.drawable.GradientDrawable sheen = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR, new int[]{0x2EFFFFFF, 0x0FFFFFFF, 0x0FFFFFFF});
        sheen.setCornerRadii(radii);
        sheen.setStroke(Math.max(1, Ui.dp(1)), Ui.STROKE);
        panel.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{base, sheen}));
        panel.setClickable(true);
        int navBottom = 0;
        WindowInsets wi = host.getRootWindowInsets();
        if (wi != null) navBottom = wi.getInsets(WindowInsets.Type.navigationBars()).bottom;
        panel.setPadding(0, Ui.dp(10), 0, navBottom + Ui.dp(12));
        View handle = new View(a);
        handle.setBackground(Ui.glass(3, 0x66FFFFFF, 0));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(5));
        hl.gravity = Gravity.CENTER_HORIZONTAL;
        hl.bottomMargin = Ui.dp(10);
        panel.addView(handle, hl);
        group(content);
        panel.addView(content, new LinearLayout.LayoutParams(-1, -2));
        int maxH = (int) (host.getHeight() * 0.85f);
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        scrim.addView(panel, pl);
        panel.measure(View.MeasureSpec.makeMeasureSpec(host.getWidth(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int h = panel.getMeasuredHeight();
        if (h > maxH && maxH > 0) {
            pl.height = maxH;
            content.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f));
            h = maxH;
        }
        host.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        // above everything else on screen (resume pill, undo bar), whatever their shadows
        scrim.setElevation(Ui.dp(40));
        final int nav = navBottom;
        scrim.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                int ime = in.getInsets(WindowInsets.Type.ime()).bottom;
                v.setPadding(0, 0, 0, Math.max(0, ime - nav));
                return in;
            }
        });
        scrim.requestApplyInsets();
        scrim.setAlpha(0);
        scrim.animate().alpha(1).setDuration(220).start();
        panel.setTranslationY(h + Ui.dp(24));
        panel.animate().translationY(0).setDuration(420).setInterpolator(Ui.easeOut()).start();
        cascade(content);
        if (blurTarget != null && Build.VERSION.SDK_INT >= 31)
            blurTarget.setRenderEffect(RenderEffect.createBlurEffect(Ui.dp(24), Ui.dp(24), Shader.TileMode.CLAMP));
        if (Build.VERSION.SDK_INT >= 33) {
            OnBackInvokedCallback cb = new OnBackInvokedCallback() { public void onBackInvoked() { dismiss(); } };
            backCb = cb;
            act.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb);
        }
    }

    /** Tag that marks a list row, so a run of rows is gathered into one glass list. */
    static final String ROW = "skrow";

    /** Gathers each run of rows (Sheet.row, toggleRow) in the sheet into one glass list card with hairlines. */
    static void group(View content) {
        View v = content;
        if (v instanceof ScrollView && ((ScrollView) v).getChildCount() > 0) v = ((ScrollView) v).getChildAt(0);
        if (v instanceof LinearLayout) groupIn((LinearLayout) v);
    }

    public static void groupIn(LinearLayout ll) {
        if (ll.getOrientation() != LinearLayout.VERTICAL) return;
        int i = 0;
        while (i < ll.getChildCount()) {
            View ch = ll.getChildAt(i);
            if (!ROW.equals(ch.getTag()) || ch.getVisibility() == View.GONE) { i++; continue; }
            LinearLayout card = Ui.glassList(ll.getContext());
            int at = i;
            while (i < ll.getChildCount() && ROW.equals(ll.getChildAt(i).getTag())) {
                View r = ll.getChildAt(i);
                ll.removeViewAt(i);
                r.setPadding(0, r.getPaddingTop(), 0, r.getPaddingBottom());
                card.addView(r, new LinearLayout.LayoutParams(-1, -2));
            }
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
            int side = ll.getPaddingLeft() > Ui.dp(8) ? 0 : Ui.dp(16);
            cl.setMargins(side, Ui.dp(6), side, Ui.dp(8));
            ll.addView(card, at, cl);
            i = at + 1;
        }
    }

    /** Rows fade and rise in one after another. */
    static void cascade(View content) {
        View v = content;
        if (v instanceof ScrollView && ((ScrollView) v).getChildCount() > 0) v = ((ScrollView) v).getChildAt(0);
        if (!(v instanceof LinearLayout)) return;
        LinearLayout ll = (LinearLayout) v;
        int n = Math.min(ll.getChildCount(), 14);
        for (int i = 0; i < n; i++) {
            View c = ll.getChildAt(i);
            if (c instanceof AbsListView) continue;
            c.setAlpha(0f);
            c.setTranslationY(Ui.dp(14));
            c.animate().alpha(1f).translationY(0).setStartDelay(70 + i * 28L).setDuration(340).setInterpolator(Ui.easeOut()).start();
        }
    }

    public Sheet onDismiss(Runnable r) { onDismiss = r; return this; }

    public Sheet lightScrim() { scrimColor = 0x14000000; scrim.setBackgroundColor(scrimColor); return this; }

    public void dismiss() {
        if (closing) return;
        closing = true;
        unregister();
        scrim.animate().alpha(0).setDuration(220).start();
        panel.animate().translationY(panel.getHeight() + Ui.dp(40)).setDuration(240).setInterpolator(Ui.easeIn())
                .withEndAction(new Runnable() { public void run() { finish(); } }).start();
    }

    void dismissNow() {
        if (closing) return;
        closing = true;
        unregister();
        finish();
    }

    void unregister() {
        if (Build.VERSION.SDK_INT >= 33 && backCb != null)
            act.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((OnBackInvokedCallback) backCb);
        if (blurTarget != null && Build.VERSION.SDK_INT >= 31) blurTarget.setRenderEffect(null);
    }

    void finish() {
        host.removeView(scrim);
        if (current == this) current = null;
        if (onDismiss != null) onDismiss.run();
    }

    /** Panel that can be dragged down to close when its content is scrolled to the top. */
    class DragPanel extends LinearLayout {
        float downX, downY;
        boolean dragging, tracking;
        VelocityTracker vt;
        final int slop;

        DragPanel() {
            super(act);
            slop = ViewConfiguration.get(act).getScaledTouchSlop();
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX(); downY = e.getRawY(); dragging = false; tracking = true;
                    if (vt != null) vt.recycle();
                    vt = VelocityTracker.obtain();
                    vt.addMovement(e);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (vt != null) vt.addMovement(e);
                    float dy = e.getRawY() - downY, dx = e.getRawX() - downX;
                    if (!dragging && tracking && dy > slop && dy > Math.abs(dx) * 1.2f && !scrollableAbove(this, e.getRawX(), e.getRawY())) {
                        dragging = true;
                        downY = e.getRawY();
                        getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                    break;
            }
            return false;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (vt == null) vt = VelocityTracker.obtain();
            vt.addMovement(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX(); downY = e.getRawY(); dragging = false; tracking = true;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dy = e.getRawY() - downY;
                    if (!dragging && dy > slop) { dragging = true; downY = e.getRawY(); dy = 0; }
                    if (dragging) {
                        float t = Math.max(0, dy);
                        setTranslationY(t);
                        scrim.setAlpha(1f - Math.min(0.7f, t / Math.max(1, getHeight())));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        vt.computeCurrentVelocity(1000);
                        float v = vt.getYVelocity();
                        if (getTranslationY() > getHeight() * 0.25f || v > Ui.dp(900)) dismiss();
                        else {
                            animate().translationY(0).setDuration(320).setInterpolator(new OvershootInterpolator(1.1f)).start();
                            scrim.animate().alpha(1).setDuration(200).start();
                        }
                    }
                    dragging = false; tracking = false;
                    return true;
            }
            return true;
        }
    }

    /** True if a scrollable view under the finger can still scroll up (so the drag belongs to it). */
    static boolean scrollableAbove(View v, float rx, float ry) {
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        if (rx < loc[0] || ry < loc[1] || rx > loc[0] + v.getWidth() || ry > loc[1] + v.getHeight()) return false;
        if (v.canScrollVertically(-1)) return true;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) if (scrollableAbove(g.getChildAt(i), rx, ry)) return true;
        }
        return false;
    }

    public interface OnToggle { void toggled(boolean on); }

    /** A row with a label and a Skyglass switch. */
    public static View toggleRow(Activity a, String label, String sub, boolean value, final OnToggle cb) {
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), Ui.dp(8));
        r.setMinimumHeight(Ui.dp(sub != null ? 60 : 52));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.text(a, Ui.titleCase(label), 15, Ui.TEXT, Ui.SEMI));
        if (sub != null) {
            TextView s = Ui.text(a, sub, 13, Ui.TEXT2, Ui.REG);
            s.setPadding(0, Ui.dp(3), 0, 0);
            s.setMaxLines(2);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(s);
        }
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1f);
        cl.rightMargin = Ui.dp(12);
        r.addView(col, cl);
        final Switch sw = new Switch(a, value);
        r.addView(sw, new LinearLayout.LayoutParams(Ui.dp(56), Ui.dp(32)));
        r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            sw.set(!sw.on);
            cb.toggled(sw.on);
        } });
        r.setTag(ROW);
        r.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    /** Skyglass switch: 56 by 32, faint glass with a 30% edge when off, aurora when on, a white knob that springs across. */
    static class Switch extends View {
        boolean on;
        float pos;
        final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        Switch(android.content.Context c, boolean on) { super(c); this.on = on; pos = on ? 1 : 0; }
        void set(boolean v) {
            on = v;
            android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(pos, v ? 1 : 0);
            va.setDuration(380);
            va.setInterpolator(new android.view.animation.PathInterpolator(0.3f, 1.5f, 0.5f, 1f));
            va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(android.animation.ValueAnimator an) { pos = (Float) an.getAnimatedValue(); invalidate(); }
            });
            va.start();
        }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2;
            float t = Math.max(0, Math.min(1, pos));
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setShader(null);
            p.setColor(0x1AFFFFFF);
            c.drawRoundRect(0, 0, w, h, r, r, p);
            if (t > 0) {
                p.setShader(Ui.auroraShader(0, 0, w, 0));
                p.setAlpha(Math.round(255 * t));
                c.drawRoundRect(0, 0, w, h, r, r, p);
                p.setShader(null);
                p.setAlpha(255);
            }
            if (t < 1) {
                float sw = Math.max(1, Ui.dp(1));
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(sw);
                p.setColor(Ui.alpha(0xFFFFFFFF, Math.round(0x4D * (1 - t))));
                c.drawRoundRect(sw / 2, sw / 2, w - sw / 2, h - sw / 2, r - sw / 2, r - sw / 2, p);
                p.setStyle(android.graphics.Paint.Style.FILL);
            }
            float knobR = Ui.dp(12);
            float x = Ui.dp(3) + knobR + (w - 2 * Ui.dp(3) - 2 * knobR) * pos;
            p.setColor(0xFFFFFFFF);
            c.drawCircle(x, r, knobR, p);
        }
    }

    // ---------- shared row builders ----------
    public static TextView title(Activity a, String s) {
        TextView t = Ui.heading(a, Ui.titleCase(s), 20);
        t.setPadding(Ui.dp(22), Ui.dp(4), Ui.dp(22), Ui.dp(10));
        return t;
    }

    /** A section heading inside a sheet: Sora 17, white, Title Case. */
    public static TextView label(Activity a, String s) {
        TextView t = Ui.heading(a, Ui.titleCase(s), 17);
        t.setPadding(Ui.dp(22), Ui.dp(18), Ui.dp(22), Ui.dp(4));
        return t;
    }

    public static View row(Activity a, int icon, String label, int color, View.OnClickListener l) {
        return row(a, icon, label, null, color, l);
    }

    /** A list row: the icon in a small glass tile, a white label in Title Case and an optional muted line under it. */
    public static View row(Activity a, int icon, String label, String sub, int color, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(22), Ui.dp(7), Ui.dp(22), Ui.dp(7));
        if (icon != 0) {
            FrameLayout tile = new FrameLayout(a);
            tile.setBackground(Ui.glass(12, 0x14FFFFFF, 0x24FFFFFF));
            ImageView iv = new ImageView(a);
            iv.setImageDrawable(new Ic(icon, color == Ui.TEXT ? Ui.TEXT : color));
            tile.addView(iv, new FrameLayout.LayoutParams(Ui.dp(20), Ui.dp(20), Gravity.CENTER));
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(38), Ui.dp(38));
            il.rightMargin = Ui.dp(14);
            r.addView(tile, il);
        }
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView lt = Ui.text(a, Ui.titleCase(label), 15, color, Ui.SEMI);
        lt.setSingleLine(true);
        lt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(lt);
        if (sub != null) {
            TextView s = Ui.text(a, sub, 13, Ui.TEXT2, Ui.REG);
            s.setPadding(0, Ui.dp(2), 0, 0);
            s.setMaxLines(2);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(s);
        }
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        r.setOnClickListener(l);
        Ui.pressable(r);
        r.setMinimumHeight(Ui.dp(sub != null ? 60 : 52));
        r.setTag(ROW);
        r.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return r;
    }
}
