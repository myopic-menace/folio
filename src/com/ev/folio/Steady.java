package com.ev.folio;

import android.app.*;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.util.Log;
import java.util.*;

/**
 * Lets work on books finish when another app is opened or the screen goes off. Android stops an app in its tracks a few
 * seconds after it leaves the screen, unless a service of this kind was started while it was still in sight. It asks
 * you nothing and reaches nothing outside the phone. Its silent note only shows if Folio may post notifications.
 */
public final class Steady extends Service {
    static final int NOTE = 45;
    /** Quick work is over before this, and never needs the service while Folio stays on the screen. */
    static final long SOON_MS = 3000;
    /** Longer than any run takes; after this the phone may sleep again whatever happened. */
    static final long LONGEST_MS = 3 * 3600000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** What is being done now, by who asked. The last one is named in the note. */
    private static final Map<Object, String> works = new LinkedHashMap<>();
    private static Context app;
    /** The service was asked for / it is up. */
    private static boolean asked, up;
    private static final Runnable SOON = new Runnable() { public void run() { hold(); } };

    /** Once, when Folio starts. */
    static void watch(Application a) {
        app = a;
        a.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            public void onActivityCreated(Activity x, Bundle b) {}
            public void onActivityStarted(Activity x) {}
            public void onActivityResumed(Activity x) {}
            public void onActivityPaused(Activity x) { hold(); }        // the last moment Android allows it
            public void onActivityStopped(Activity x) {}
            public void onActivitySaveInstanceState(Activity x, Bundle b) {}
            public void onActivityDestroyed(Activity x) {}
        });
    }

    /** Runs work on a thread of its own and lets it finish. title: "Adding books". */
    static Thread run(Context c, String title, final Runnable work) {
        final Object who = on(c, title);
        Thread t = new Thread(new Runnable() { public void run() {
            try { work.run(); } finally { off(who); }
        } }, "folio-work");
        t.start();
        return t;
    }

    static synchronized Object on(Context c, String title) {
        if (app == null) app = c.getApplicationContext();
        Object who = new Object();
        works.put(who, title);
        MAIN.removeCallbacks(SOON);
        if (!asked) MAIN.postDelayed(SOON, SOON_MS);
        return who;
    }

    static synchronized void off(Object who) {
        if (works.remove(who) == null || !works.isEmpty()) return;
        MAIN.removeCallbacks(SOON);
        // a service told to stop before it has shown its note takes Folio down with it: that one sees there is no work and ends itself
        if (up) try { app.stopService(new Intent(app, Steady.class)); } catch (RuntimeException e) { Log.w("Folio", "service", e); }
        asked = up = false;
    }

    /** Starts the service if there is work and it isn't there yet. */
    private static synchronized void hold() {
        if (works.isEmpty() || asked || app == null) return;
        try { app.startForegroundService(new Intent(app, Steady.class)); asked = true; }
        catch (RuntimeException e) { Log.w("Folio", "Android doesn't let the work go on in the background", e); }   // it goes on for as long as it can
    }

    private PowerManager.WakeLock awake;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        synchronized (Steady.class) {
            // whoever starts this is promised a note within seconds, even when the work is over already
            try { startForeground(NOTE, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC); up = true; }
            catch (RuntimeException e) { Log.w("Folio", "Android doesn't let the work go on in the background", e); }
            if (works.isEmpty() || !up) { up = false; stopSelf(); return START_NOT_STICKY; }
        }
        if (awake == null) {
            awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "folio:work");
            awake.setReferenceCounted(false);
        }
        awake.acquire(LONGEST_MS);
        return START_NOT_STICKY;
    }

    /** Android's own limit on this kind of work (hours a day) is reached: it ends an app that goes on. */
    public void onTimeout(int id, int type) { stopSelf(); }

    @Override public void onDestroy() {
        if (awake != null && awake.isHeld()) awake.release();
        synchronized (Steady.class) { if (!works.isEmpty()) asked = up = false; }
        super.onDestroy();
    }

    private Notification note() {
        String title = "Folio";
        for (String s : works.values()) title = s;
        NotificationChannel ch = new NotificationChannel("work", "Working on books", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        Notification.Builder b = new Notification.Builder(this, "work")
                .setSmallIcon(getResources().getIdentifier("icon_mono", "drawable", getPackageName()))
                .setContentTitle(title).setCategory(Notification.CATEGORY_PROGRESS).setOngoing(true);
        if (open != null) b.setContentIntent(PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE));
        return b.build();
    }
}
