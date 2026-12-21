package com.ev.folio;

import android.app.Application;
import android.content.Intent;
import android.os.Build;
import java.io.*;

/** Catches any crash and shows it on a plain screen (separate process) so it can be copied. */
public class App extends Application {
    @Override public void onCreate() {
        super.onCreate();
        try { Store.get(this).applyCoverFit(); } catch (Throwable ignored) {}
        // kept from Moonglass: Duskfall has no ambient effects, so these calls do nothing
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            int resumed;
            public void onActivityResumed(android.app.Activity a) { resumed++; Fx.setResumed(true); }
            public void onActivityPaused(android.app.Activity a) { resumed = Math.max(0, resumed - 1); if (resumed == 0) Fx.setResumed(false); }
            public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {}
            public void onActivityStarted(android.app.Activity a) {}
            public void onActivityStopped(android.app.Activity a) {}
            public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
            public void onActivityDestroyed(android.app.Activity a) {}
        });
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    StringWriter sw = new StringWriter();
                    PrintWriter pw = new PrintWriter(sw);
                    pw.println("Folio " + versionName() + " · Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") · " + Build.MODEL);
                    pw.println("Thread: " + t.getName());
                    e.printStackTrace(pw);
                    pw.flush();
                    String trace = sw.toString();
                    try (FileOutputStream o = new FileOutputStream(new File(getFilesDir(), "last_crash.txt"))) { o.write(trace.getBytes("UTF-8")); }
                    Intent i = new Intent(App.this, CrashActivity.class);
                    i.putExtra("trace", trace);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(i);
                } catch (Throwable ignored) {
                    if (prev != null) { prev.uncaughtException(t, e); return; }
                }
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        });
    }

    String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }
}
