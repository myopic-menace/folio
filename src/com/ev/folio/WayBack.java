package com.ev.folio;

import android.app.Activity;
import android.os.Build;
import android.os.SystemClock;
import java.util.*;

/**
 * After a link was followed, Back returns to the page it was on, one link at a time, instead of closing the book. Reading on
 * from there lets go of it: then Back closes the book as always.
 */
final class WayBack {
    interface To { void back(String pos); }

    final Activity a;
    final Store st;
    final To to;
    final ArrayDeque<String> from = new ArrayDeque<>();
    /** Where the link led to; NaN until the first place is reported. */
    double landed = Double.NaN;
    long left;
    Object callback;

    WayBack(Activity a, Store st, To to) { this.a = a; this.st = st; this.to = to; }

    /** A link is being followed from this place. The first few times a message says how to return. */
    void leave(String pos, String toWhere) {
        from.push(pos);
        if (from.size() > 50) from.removeLast();
        fresh();
        int told = st.prefs.getInt("back_hint", 0);
        if (told < 3) {
            st.put("back_hint", told + 1);
            Ui.toast(a, "Go back to return to " + toWhere);
        }
    }

    private void fresh() {
        landed = Double.NaN;
        left = SystemClock.uptimeMillis();
        listen(!from.isEmpty());
    }

    /** The place on the screen now, in any measure, and how far from the link's target still counts as looking it up. */
    void at(double where, double far) {
        if (from.isEmpty()) return;
        if (Double.isNaN(landed) || SystemClock.uptimeMillis() - left < 800) landed = where;
        else if (Math.abs(where - landed) > far) { from.clear(); listen(false); }
    }

    /** Is there a page to return to? */
    boolean going() { return !from.isEmpty(); }

    /** False when there is nowhere to return to. */
    boolean back() {
        if (from.isEmpty()) return false;
        String pos = from.pop();
        fresh();
        to.back(pos);
        return true;
    }

    private void listen(boolean on) {
        if (Build.VERSION.SDK_INT < 33 || on == (callback != null)) return;
        if (on) {
            android.window.OnBackInvokedCallback cb = new android.window.OnBackInvokedCallback() { public void onBackInvoked() { back(); } };
            callback = cb;
            a.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        } else {
            a.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) callback);
            callback = null;
        }
    }
}
