package com.ev.folio;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;

/**
 * Keeps the screen on while a page is being read, and lets it sleep once nothing has been touched for as long as was
 * chosen. From then on the phone's own screen timeout runs, so the screen dims and turns off the usual way.
 */
final class Awake {
    static final int[] MINUTES = {10, 30, 0};        // 0: never sleeps
    static final String[] NAMES = {"10 min", "30 min", "Always"};

    final Activity a;
    final Store st;
    final Handler h = new Handler(Looper.getMainLooper());
    boolean on;
    final Runnable rest = new Runnable() { public void run() { set(false); } };

    Awake(Activity a, Store st) { this.a = a; this.st = st; }

    static int choice(Store st) {
        int m = st.awake();
        for (int i = 0; i < MINUTES.length; i++) if (MINUTES[i] == m) return i;
        return 0;
    }

    /** A touch, a key or coming back to the page: the time starts again. */
    void touched() {
        set(true);
        h.removeCallbacks(rest);
        int m = st.awake();
        if (m > 0) h.postDelayed(rest, m * 60000L);
    }

    void pause() { h.removeCallbacks(rest); }

    private void set(boolean want) {
        if (on == want) return;
        on = want;
        if (want) a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
