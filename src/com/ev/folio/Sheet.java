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

/**
 * Duskfall overlays. A sheet is anchored full width at the bottom with 22dp top corners and a handle, for quick
 * actions, editing, settings and long forms (they scroll above the keyboard); drag the handle or the top of the sheet
 * down, tap outside or press Back to close it. A dialog is centred, for confirmations, consequential decisions and
 * destructive actions, with Cancel always visible and the choice spelled out. Both dim the screen behind them
 * (#00030B at 40%) and blur it 5dp, and rise into place over 480ms (in place when motion is off). No X buttons.
 */
public class Sheet {
    final Activity act;
    final FrameLayout host;
    final FrameLayout scrim;
    final DragPanel panel;
    final View content;
    final View blurTarget;
    final boolean centered;
    final View opener;
    Runnable onDismiss;
    Object backCb;
    boolean closing;
    int scrimColor = 0x6600030B;
    static Sheet current;
    /** The next sheet replaces the current one in place (no slide), as when a sheet switches tabs. */
    static boolean nextInPlace;
    /** The next overlay is a centred dialog. */
    static boolean nextCentered;

    public static Sheet show(Activity a, FrameLayout host, View content, View blurTarget) {
        boolean c = nextCentered;
        nextCentered = false;
        // a dialog asked from inside an open sheet sits on top of it; anything else replaces what is open
        Sheet under = null;
        if (current != null) {
            if (c && !current.centered && !current.closing) under = current;
            else current.dismissNow();
        }
        Sheet s = new Sheet(a, host, content, blurTarget, c);
        s.under = under;
        current = s;
        return s;
    }

    /** The sheet under this dialog, if it was opened from one. */
    Sheet under;
    /** Says whether the sheet holds unsaved work; set by {@link #guard}. */
    java.util.function.BooleanSupplier dirty;

    /**
     * Never silently discards unsaved work: while the fields in the sheet differ from how they opened (or the given
     * check says so), tapping outside, Back or dragging it down asks "Discard changes?" first. Cancel and Save stay
     * explicit. Call after show().
     */
    public Sheet guard(final java.util.function.BooleanSupplier extra) {
        final java.util.Map<EditText, String> was = new java.util.HashMap<>();
        snapshot(content, was);
        dirty = new java.util.function.BooleanSupplier() { public boolean getAsBoolean() {
            if (extra != null && extra.getAsBoolean()) return true;
            return changed(content, was);
        } };
        return this;
    }

    static void snapshot(View v, java.util.Map<EditText, String> was) {
        if (v instanceof EditText) was.put((EditText) v, ((EditText) v).getText().toString());
        else if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) snapshot(((ViewGroup) v).getChildAt(i), was);
    }

    static boolean changed(View v, java.util.Map<EditText, String> was) {
        if (v instanceof EditText) {
            String now = ((EditText) v).getText().toString(), then = was.get(v);
            return then == null ? !now.trim().isEmpty() : !then.equals(now);
        }
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (changed(((ViewGroup) v).getChildAt(i), was)) return true;
        return false;
    }

    /** Tap outside, Back or a drag asked to close: closes, unless that would lose unsaved work (then it asks). */
    void requestClose() {
        if (closing) return;
        if (dirty != null && dirty.getAsBoolean()) {
            if (panel.getTranslationY() != 0) panel.animate().translationY(0).setDuration(Ui.SLIDE / 2).setInterpolator(Ui.floaty()).start();
            scrim.setAlpha(1f);
            final Sheet self = this;
            confirm(act, host, null, "Discard changes?", "What you typed here hasn't been saved.", "Discard", true,
                    new Runnable() { public void run() { self.dirty = null; self.dismiss(); } }, "Keep editing", null);
            return;
        }
        dismiss();
    }

    /** A centred dialog holding the given content (see {@link #confirm}). */
    public static Sheet dialog(Activity a, FrameLayout host, View content, View blurTarget) {
        nextCentered = true;
        return show(a, host, content, blurTarget);
    }

    /**
     * A centred confirmation: the question as a heading, the explanation, then Cancel as quiet text and the action
     * spelled out. A destructive action is a rose outlined button; any other is the gradient main action.
     */
    public static Sheet confirm(Activity a, FrameLayout host, View blurTarget, String question, CharSequence message,
                                String action, boolean destructive, final Runnable onAction, String cancel, final Runnable onCancel) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.h2(a, question, 16);
        t.setLineSpacing(Ui.dp(3), 1f);
        c.addView(t);
        if (message != null) {
            TextView m = Ui.text(a, message, 15, Ui.TEXT2, Ui.REG);
            m.setLineSpacing(Ui.dp(4), 1f);
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, -2);
            ml.topMargin = Ui.dp(14);
            if (message.length() > 360) {
                ScrollView sv = new ScrollView(a);
                sv.setVerticalScrollBarEnabled(false);
                sv.addView(m);
                ml.height = 0; ml.weight = 1f;
                c.addView(sv, ml);
            } else c.addView(m, ml);
        }
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final TextView no = Ui.quiet(a, cancel == null ? "Cancel" : cancel);
        no.setPadding(Ui.dp(8), 0, Ui.dp(8), 0);
        no.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { dismissCurrent(); if (onCancel != null) onCancel.run(); } });
        row.addView(no, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView yes = destructive ? Ui.outline(a, action, Ui.LOW) : Ui.primary(a, action);
        yes.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { dismissCurrent(); onAction.run(); } });
        LinearLayout.LayoutParams yl = new LinearLayout.LayoutParams(0, -2, 1f);
        yl.leftMargin = Ui.dp(12);
        row.addView(yes, yl);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = Ui.dp(24);
        c.addView(row, rl);
        Sheet s = dialog(a, host, c, blurTarget);
        yes.post(new Runnable() { public void run() { no.requestFocus(); } });
        return s;
    }

    public static boolean dismissCurrent() {
        if (current == null) return false;
        current.dismiss();
        return true;
    }

    Sheet(Activity a, FrameLayout host, View content, View blurTarget, boolean centered) {
        act = a; this.host = host; this.blurTarget = blurTarget; this.content = content; this.centered = centered;
        View f = a.getCurrentFocus();
        opener = f;
        scrim = new FrameLayout(a);
        scrim.setBackgroundColor(scrimColor);
        scrim.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { requestClose(); } });
        scrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel = new DragPanel();
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        panel.setFocusable(false);
        int navBottom = 0;
        WindowInsets wi = host.getRootWindowInsets();
        if (wi != null) navBottom = wi.getInsets(WindowInsets.Type.navigationBars()).bottom;
        int maxH;
        FrameLayout.LayoutParams pl;
        if (centered) {
            panel.setBackground(new Glass(Glass.DIALOG, Ui.R_CARD).solid(true));
            int pad = Ui.dp(26);
            panel.setPadding(pad, pad, pad, Ui.dp(20));
            panel.addView(content, new LinearLayout.LayoutParams(-1, -2));
            int w = Math.min(Math.round(host.getWidth() * 0.9f), Ui.dp(410));
            pl = new FrameLayout.LayoutParams(w > 0 ? w : -1, -2, Gravity.CENTER);
            maxH = (int) (host.getHeight() * 0.85f);
        } else {
            boolean blurred = Build.VERSION.SDK_INT >= 31 && blurTarget != null;
            panel.setBackground(new Glass(Glass.SHEET, Ui.R_SHEET).solid(!blurred));
            panel.setPadding(0, Ui.dp(12), 0, navBottom + Ui.dp(14));
            View handle = new View(a);
            handle.setBackground(Ui.glass(3, 0x59FFFFFF, 0));
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(5));
            hl.gravity = Gravity.CENTER_HORIZONTAL;
            hl.bottomMargin = Ui.dp(12);
            panel.addView(handle, hl);
            group(content);
            panel.addView(content, new LinearLayout.LayoutParams(-1, -2));
            pl = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            maxH = (int) (host.getHeight() * 0.85f);
        }
        scrim.addView(panel, pl);
        panel.measure(View.MeasureSpec.makeMeasureSpec(pl.width > 0 ? pl.width : host.getWidth(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int h = panel.getMeasuredHeight();
        if (h > maxH && maxH > 0) {
            pl.height = maxH;
            content.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f));
            h = maxH;
        }
        host.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        // above everything else on screen (resume card, undo bar), whatever their shadows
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
        // the screen underneath is out of reach while the overlay is up
        setInert(true);
        boolean inPlace = nextInPlace;
        nextInPlace = false;
        if (!inPlace && Fx.motion()) {
            scrim.setAlpha(0);
            scrim.animate().alpha(1).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
            if (centered) {
                panel.setAlpha(0f);
                panel.setTranslationY(Ui.dp(Ui.RISE_DP));
                panel.animate().alpha(1f).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
            } else {
                panel.setTranslationY(h + Ui.dp(24));
                panel.animate().translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
            }
        }
        if (!centered) cascade(content);
        if (blurTarget != null && Build.VERSION.SDK_INT >= 31)
            blurTarget.setRenderEffect(RenderEffect.createBlurEffect(Ui.dp(5), Ui.dp(5), Shader.TileMode.CLAMP));
        if (Build.VERSION.SDK_INT >= 33) {
            OnBackInvokedCallback cb = new OnBackInvokedCallback() { public void onBackInvoked() { requestClose(); } };
            backCb = cb;
            act.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb);
        }
    }

    /** Hides the screen under the overlay from touch-exploration and keyboard focus (the scrim already takes touches). */
    void setInert(boolean on) {
        for (int i = 0; i < host.getChildCount(); i++) {
            View v = host.getChildAt(i);
            if (v == scrim) continue;
            v.setImportantForAccessibility(on ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            if (v instanceof ViewGroup) ((ViewGroup) v).setDescendantFocusability(on ? ViewGroup.FOCUS_BLOCK_DESCENDANTS : ViewGroup.FOCUS_AFTER_DESCENDANTS);
        }
    }

    /** Tag that marks a list row, so a run of rows is gathered into one raised list. */
    static final String ROW = "skrow";

    /** Gathers each run of rows (Sheet.row, toggleRow) in the sheet into one raised list card with hairlines. */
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
            int side = ll.getPaddingLeft() > Ui.dp(8) ? 0 : Ui.dp(20);
            cl.setMargins(side, Ui.dp(8), side, Ui.dp(10));
            ll.addView(card, at, cl);
            i = at + 1;
        }
    }

    /** New content rises in: 24dp over 900ms, one block after another (65ms apart, at most five steps). */
    static void cascade(View content) {
        View v = content;
        if (v instanceof ScrollView && ((ScrollView) v).getChildCount() > 0) v = ((ScrollView) v).getChildAt(0);
        if (!(v instanceof LinearLayout)) return;
        LinearLayout ll = (LinearLayout) v;
        int n = Math.min(ll.getChildCount(), 14);
        for (int i = 0; i < n; i++) {
            View c = ll.getChildAt(i);
            if (c instanceof AbsListView) continue;
            Ui.rise(c, i);
        }
    }

    public Sheet onDismiss(Runnable r) { onDismiss = r; return this; }

    public Sheet lightScrim() { scrimColor = 0x1400030B; scrim.setBackgroundColor(scrimColor); return this; }

    public void dismiss() {
        if (closing) return;
        closing = true;
        unregister();
        if (!Fx.motion()) { finish(); return; }
        scrim.animate().alpha(0).setDuration(Ui.SLIDE / 2 + 60).start();
        if (centered) panel.animate().alpha(0f).translationY(Ui.dp(Ui.RISE_DP / 2)).setDuration(Ui.SLIDE / 2 + 60).setInterpolator(Ui.floaty())
                .withEndAction(new Runnable() { public void run() { finish(); } }).start();
        else panel.animate().translationY(panel.getHeight() + Ui.dp(40)).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty())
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
        setInert(false);
        if (under != null && !under.closing) under.setInert(true);   // the sheet below is still open
    }

    void finish() {
        host.removeView(scrim);
        if (current == this) current = under != null && !under.closing ? under : null;
        if (opener != null && opener.isAttachedToWindow()) opener.requestFocus();   // focus goes back to what opened it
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
            if (centered) return false;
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
            if (centered) return true;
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
                        if (getTranslationY() > getHeight() * 0.25f || v > Ui.dp(900)) requestClose();
                        else {
                            animate().translationY(0).setDuration(Ui.SLIDE / 2).setInterpolator(Ui.floaty()).start();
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

    /** A row with a label and a Duskfall switch; turning it gives a light tick of feedback (if the device allows it). */
    public static View toggleRow(Activity a, String label, String sub, boolean value, final OnToggle cb) {
        final LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), Ui.dp(8));
        r.setMinimumHeight(Ui.dp(58));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.text(a, label, 15, Ui.TEXT, Ui.REG));
        if (sub != null) {
            TextView s = Ui.text(a, sub, 13, Ui.TEXT2, Ui.REG);
            s.setPadding(0, Ui.dp(3), 0, 0);
            s.setMaxLines(3);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(s);
        }
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1f);
        cl.rightMargin = Ui.dp(12);
        r.addView(col, cl);
        final Switch sw = new Switch(a, value);
        r.addView(sw, new LinearLayout.LayoutParams(Ui.dp(54), Ui.dp(32)));
        r.setFocusable(true);
        r.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Switch");
                info.setCheckable(true);
                info.setChecked(sw.on);
            }
        });
        r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            sw.set(!sw.on);
            r.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            cb.toggled(sw.on);
        } });
        r.setTag(ROW);
        r.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    /** The Duskfall switch: 54 by 32, white 12% with a 30% edge when off, periwinkle to lilac when on, a white 24dp knob gliding 480ms. */
    static class Switch extends View {
        boolean on;
        float pos;
        final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        Switch(android.content.Context c, boolean on) { super(c); this.on = on; pos = on ? 1 : 0; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        void set(boolean v) {
            on = v;
            if (!Fx.motion()) { pos = v ? 1 : 0; invalidate(); return; }
            android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(pos, v ? 1 : 0);
            va.setDuration(Ui.SLIDE);
            va.setInterpolator(Ui.floaty());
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
            p.setColor(0x1FFFFFFF);
            c.drawRoundRect(0, 0, w, h, r, r, p);
            if (t > 0) {
                p.setColor(0xFFFFFFFF);
                p.setShader(new android.graphics.LinearGradient(0, 0, w, 0, Ui.BLUE, Ui.VIOLET, android.graphics.Shader.TileMode.CLAMP));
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
            float knobR = Ui.dp(12), in = Ui.dp(4);
            float x = in + knobR + (w - 2 * in - 2 * knobR) * pos;
            p.setColor(0x59000000);
            c.drawCircle(x, r + Ui.dp(1), knobR + Ui.dp(0.5f), p);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(x, r, knobR, p);
        }
    }

    // ---------- shared row builders ----------
    /** A sheet's heading: Jost 400 in tracked capitals. */
    public static TextView title(Activity a, String s) {
        TextView t = Ui.h2(a, s, 16);
        t.setPadding(Ui.dp(22), Ui.dp(4), Ui.dp(22), Ui.dp(12));
        t.setLineSpacing(Ui.dp(3), 1f);
        return t;
    }

    /** A section heading inside a sheet: an 11sp tracked label in muted capitals. */
    public static TextView label(Activity a, String s) {
        TextView t = Ui.kicker(a, s, true);
        t.setPadding(Ui.dp(22), Ui.dp(20), Ui.dp(22), Ui.dp(6));
        return t;
    }

    public static View row(Activity a, int icon, String label, int color, View.OnClickListener l) {
        return row(a, icon, label, null, color, l);
    }

    /** A list row, at least 58dp: a 22dp line icon, the label in sentence case and an optional muted line under it. */
    public static View row(Activity a, int icon, String label, String sub, int color, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), Ui.dp(8));
        if (icon != 0) {
            ImageView iv = new ImageView(a);
            iv.setImageDrawable(new Ic(icon, color == Ui.TEXT ? Ui.TEXT2 : color));
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22));
            il.rightMargin = Ui.dp(16);
            r.addView(iv, il);
        }
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView lt = Ui.text(a, label, 15, color, color == Ui.TEXT ? Ui.REG : Ui.MED);
        lt.setSingleLine(true);
        lt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(lt);
        if (sub != null) {
            TextView s = Ui.text(a, sub, 13, Ui.TEXT2, Ui.REG);
            s.setPadding(0, Ui.dp(3), 0, 0);
            s.setMaxLines(2);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(s);
        }
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        r.setOnClickListener(l);
        r.setFocusable(true);
        Ui.pressable(r);
        r.setMinimumHeight(Ui.dp(58));
        r.setTag(ROW);
        r.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return r;
    }
}
