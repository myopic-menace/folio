package com.ev.folio;

import android.app.Activity;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

/**
 * After a jump (the slider, Contents, a bookmark, a highlight, a search result): where you were, and a button that goes back
 * there. It leaves by itself. Several jumps in a row keep the place you started from.
 */
final class JumpBar {
    interface To { void back(String pos); }

    final Activity a;
    final FrameLayout root;
    LinearLayout bar;
    String from;
    To to;
    Object callback;
    final Runnable leave = new Runnable() { public void run() { hide(); } };

    JumpBar(Activity a, FrameLayout root) { this.a = a; this.root = root; }

    void left(final String pos, String words, final To to) {
        if (bar != null) { root.removeCallbacks(leave); root.postDelayed(leave, 9000); return; }
        from = pos; this.to = to;
        listen(true);
        bar = new LinearLayout(a);
        bar.setTag("jumpbar");
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(new Glass(Glass.TOAST, 999));
        bar.setPadding(Ui.dp(20), Ui.dp(4), Ui.dp(6), Ui.dp(4));
        bar.setElevation(Ui.dp(12));
        Ui.solid(bar);
        TextView t = Ui.text(a, words, 14, Ui.TEXT, Ui.REG);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(t, new LinearLayout.LayoutParams(-2, -2, 1f));
        TextView u = Ui.text(a, "Go back", 14, Ui.ACCENT, Ui.MED);
        u.setPadding(Ui.dp(16), Ui.dp(12), Ui.dp(16), Ui.dp(12));
        u.setBackground(Ui.ripple(null, 18));
        u.setSingleLine(true);
        u.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { back(); } });
        bar.addView(u);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.leftMargin = lp.rightMargin = Ui.dp(20);
        root.addView(bar, lp);
        place();
        bar.setAlpha(0);
        bar.setTranslationY(Ui.dp(24));
        bar.animate().alpha(1).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
        root.postDelayed(leave, 9000);
    }

    /** While the bar is up the phone's Back does the same as its button. False when it isn't. */
    boolean back() {
        if (bar == null) return false;
        String p = from;
        hide();
        to.back(p);
        return true;
    }

    private void listen(boolean on) {
        if (android.os.Build.VERSION.SDK_INT < 33 || on == (callback != null)) return;
        if (on) {
            android.window.OnBackInvokedCallback cb = new android.window.OnBackInvokedCallback() { public void onBackInvoked() { back(); } };
            callback = cb;
            a.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        } else {
            a.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) callback);
            callback = null;
        }
    }

    /** Above the dock while that is shown, and above a search pill that sits at the bottom. */
    void place() {
        if (bar == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bar.getLayoutParams();
        int floor = ((Ui.Floor) a).floor(), nav = 0;
        WindowInsets wi = root.getRootWindowInsets();
        if (wi != null) nav = wi.getInsets(WindowInsets.Type.navigationBars()).bottom;
        int m = floor > 0 ? floor + Ui.dp(12) : nav + Ui.dp(48);
        if (lp.bottomMargin == m) return;
        lp.bottomMargin = m;
        bar.setLayoutParams(lp);
    }

    void hide() {
        root.removeCallbacks(leave);
        if (bar == null) return;
        listen(false);
        final View b = bar;
        bar = null;
        b.animate().alpha(0).translationY(Ui.dp(20)).setDuration(180).withEndAction(new Runnable() { public void run() { root.removeView(b); } }).start();
    }
}
