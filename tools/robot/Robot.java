package robot.tapper;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Taps through the real, signed app on an Android emulator, the way a finger would. It visits every screen named in
 * tour.json, then tries the buttons it finds there, and writes down anything that goes wrong. See README.md.
 */
public class Robot extends Instrumentation {
    /** One thing on the screen. */
    static final class Thing {
        AccessibilityNodeInfo node;
        Rect box = new Rect();
        String label = "", cls = "", id = "";
        boolean web, scrolled, tappable, editable, scrollable, holdable, seen, leaf, inside;
        Thing parent;
        int depth, order, end; // things between this one and `end` are inside it
        String key() { return (label.isEmpty() ? id + "@" + box.centerX() / 60 + "," + box.centerY() / 60 : label.replaceAll("\\d+", "#")) + "|" + cls; }
        String kind() { return cls + "|" + id + "|" + box.width() / 24 + "|" + box.height() / 24; }
    }
    static final class Missing extends Exception { Missing(String s) { super(s); } }

    private UiAutomation ua;
    private JSONObject cfg;
    private String app, launch;
    private int W, H, top, bottom;
    private File out;
    private Pattern home, first, avoid, odd, oddWhole, okErrors;
    private final Random random = new Random(7);
    private final List<String> trail = new ArrayList<>();
    private final Map<String, JSONObject> problems = new LinkedHashMap<>();
    private final List<String> seenLogs = Collections.synchronizedList(new ArrayList<String>());
    private final Map<String, Integer> tapped = new HashMap<>(), kinds = new HashMap<>();
    private final JSONArray visited = new JSONArray();
    private final Map<String, Long> fileSizes = new HashMap<>();
    private String where = "start", mode;
    private int shots, taps, part, parts;
    private long endAt;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        mode = args.getString("mode", "tour");
        part = Integer.parseInt(args.getString("part", "1")); parts = Integer.parseInt(args.getString("parts", "1"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            begin();
            if (mode.equals("open")) open(); else tour();
        } catch (Throwable t) {
            problem("robot", "The robot itself stopped: " + android.util.Log.getStackTraceString(t));
        }
        try { report(); } catch (Throwable t) { result.putString("report", "could not write: " + t); }
        result.putString("problems", String.valueOf(problems.size()));
        finish(Activity.RESULT_OK, result);
    }

    // ---------- setting up

    private void begin() throws Exception {
        ua = getUiAutomation();
        AccessibilityServiceInfo info = ua.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        ua.setServiceInfo(info);
        cfg = new JSONObject(shell("cat /data/local/tmp/robot/tour.json"));
        app = cfg.getString("app");
        launch = cfg.optString("launch", "monkey -p " + app + " -c android.intent.category.LAUNCHER 1");
        home = pattern("home", ".");
        first = pattern("first", null);
        avoid = pattern("avoid", null);
        odd = pattern("oddWords", "\\bNaN\\b|\\bundefined\\b|\\[object |\\bInfinity\\b");
        oddWhole = Pattern.compile("null|undefined|NaN|Infinity");
        okErrors = pattern("okErrors", null);
        endAt = SystemClock.uptimeMillis() + cfg.optInt("minutes", 18) * 60000L;
        out = getContext().getExternalFilesDir(null);
        size();
        listen();
        errorFiles(true); checkExits(true);
    }

    private Pattern pattern(String name, String or) { String s = cfg.optString(name, ""); return s.isEmpty() ? or == null ? null : Pattern.compile(or) : Pattern.compile(s, Pattern.CASE_INSENSITIVE); }

    private void size() {
        Bitmap b = ua.takeScreenshot();
        if (b == null) { W = 1080; H = 2400; } else { W = b.getWidth(); H = b.getHeight(); }
        int bar = Math.round(24 * getContext().getResources().getDisplayMetrics().density);
        top = bar; bottom = H - bar;
    }

    /** Runs a command as adb's shell user and gives back what it printed. */
    private String shell(String command) {
        ParcelFileDescriptor[] p = ua.executeShellCommandRw("sh");
        try (OutputStream in = new ParcelFileDescriptor.AutoCloseOutputStream(p[1])) { in.write((command + "\n").getBytes(StandardCharsets.UTF_8)); } catch (Exception e) { return ""; }
        try (InputStream o = new ParcelFileDescriptor.AutoCloseInputStream(p[0])) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream(); byte[] buf = new byte[65536]; int n;
            while ((n = o.read(buf)) > 0) b.write(buf, 0, n);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }
    private String root(String command) { return shell("su 0 sh -c '" + command + "'"); }

    /** Follows the phone's own log, where Android writes crashes and freezes, and web pages their errors. */
    private void listen() {
        final InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ua.executeShellCommand("logcat -b main,system,crash -T 1 -v brief chromium:V AndroidRuntime:E ActivityManager:V libc:F DEBUG:F *:S"));
        Thread t = new Thread() { @Override public void run() {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) { String l; while ((l = r.readLine()) != null) seenLogs.add(l); } catch (Exception ignored) { }
        } };
        t.setDaemon(true); t.start();
    }

    // ---------- what went wrong

    private void problem(String kind, String text) {
        String key = kind + "|" + text.replaceAll("\\d+", "#").split("\n")[0];
        if (problems.containsKey(key)) return;
        if (kind.equals("missing") || kind.equals("stuck")) text += "\nOn the screen: " + shown();
        say("PROBLEM (" + kind + ") in " + where + ": " + text.replace('\n', ' '));
        try {
            JSONObject o = new JSONObject(); o.put("kind", kind); o.put("where", where); o.put("text", text);
            o.put("picture", picture("problem-" + where));
            JSONArray a = new JSONArray(); for (String s : trail.subList(Math.max(0, trail.size() - 14), trail.size())) a.put(s);
            o.put("steps", a); problems.put(key, o);
        } catch (Exception ignored) { }
    }

    private static final Pattern CONSOLE = Pattern.compile("CONSOLE[^\"]*\"(.*(?:Uncaught|Error).*)", Pattern.DOTALL);

    private void checkLogs() {
        List<String> l; synchronized (seenLogs) { l = new ArrayList<>(seenLogs); }
        boolean crash = false;
        for (String s : l) if (s.contains("FATAL EXCEPTION") || s.contains("Fatal signal")) crash = true;
        if (crash) { pause(1200); synchronized (seenLogs) { l = new ArrayList<>(seenLogs); } }
        synchronized (seenLogs) { seenLogs.subList(0, l.size()).clear(); }
        for (int i = 0; i < l.size(); i++) {
            String s = l.get(i);
            if (s.contains("FATAL EXCEPTION") || s.contains("Fatal signal")) {
                StringBuilder b = new StringBuilder(); boolean ours = false;
                for (int k = i; k < Math.min(l.size(), i + 45); k++) {
                    if (k > i && l.get(k).contains("FATAL EXCEPTION")) break;
                    if (l.get(k).contains(app)) ours = true;
                    if (l.get(k).contains("AndroidRuntime") || l.get(k).contains("libc") || l.get(k).contains("DEBUG")) b.append(l.get(k).replaceFirst("^./\\w+\\s*\\(\\s*\\d+\\): ?", "")).append('\n');
                }
                if (ours) problem("crash", b.toString().replaceFirst("^FATAL EXCEPTION: \\S+\n(Process: .*\n)?", "").trim());
            } else if (s.contains("ANR in " + app)) problem("freeze", "The app stopped answering for seconds. " + s.substring(s.indexOf("ANR in")));
            else {
                Matcher m = CONSOLE.matcher(s);
                if (m.find() && ours()) error(m.group(1));
            }
        }
    }
    private static final Pattern EXIT = Pattern.compile("timestamp=(\\S+ \\S+) pid=.*?reason=(\\d+).*?description=(.*?)(?: state=|\\n)", Pattern.DOTALL);
    private final Set<String> exits = new HashSet<>();

    /** Android's own list of why the app stopped, so that no crash goes by unseen. */
    private void checkExits(boolean quiet) {
        Matcher m = EXIT.matcher(shell("dumpsys activity exit-info " + app));
        while (m.find()) if (exits.add(m.group(1)) && !quiet) {
            boolean known = false; for (JSONObject o : problems.values()) known |= o.optString("where").equals(where) && o.optString("kind").matches("crash|freeze");
            if (known) continue;
            if (m.group(2).matches("4|5")) problem("crash", "Android says: " + m.group(3)); else if (m.group(2).equals("6")) problem("freeze", "Android says: " + m.group(3));
        }
    }
    private boolean ours() { return app.equals(front); }
    private void error(String text) { if (okErrors == null || !okErrors.matcher(text).find()) problem("error", text); }

    /** Apps that keep their own list of errors: anything added since last time counts. */
    private void errorFiles(boolean quiet) {
        JSONArray a = cfg.optJSONArray("errorFiles"); if (a == null) return;
        for (int i = 0; i < a.length(); i++) {
            String f = "/data/data/" + app + "/" + a.optString(i), t = root("cat " + f + " 2>/dev/null");
            long was = fileSizes.containsKey(f) ? fileSizes.get(f) : 0; if (t.length() < was) was = 0;
            fileSizes.put(f, (long) t.length());
            if (!quiet && t.length() > was) for (String l : t.substring((int) was).split("\n")) if (!l.trim().isEmpty()) error(l.trim());
        }
    }

    private void check(List<Thing> l) {
        checkLogs();
        if (!ours()) return;
        for (Thing t : l) if (t.leaf && t.seen && !t.editable && !t.label.isEmpty()) {
            Matcher m = odd.matcher(t.label);
            if (oddWhole.matcher(t.label.trim()).matches() || m.find()) problem("words", "The screen says \"" + cut(t.label, 120) + "\"");
        }
    }

    // ---------- looking

    private String front = "";

    private List<Thing> look() {
        for (int go = 0; go < 6; go++) {
            List<Thing> l = new ArrayList<>();
            try {
                ua.clearCache();
                AccessibilityNodeInfo r = null; int layer = -1; bottom = H - top;
                for (AccessibilityWindowInfo w : ua.getWindows()) if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) { Rect b = new Rect(); w.getBoundsInScreen(b); if (b.top > H / 4) bottom = Math.min(bottom, b.top); }
                for (AccessibilityWindowInfo w : ua.getWindows()) if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && w.getLayer() > layer && w.getRoot() != null) { Rect b = new Rect(); w.getBoundsInScreen(b); if (b.width() > 40 && b.height() > 40) { r = w.getRoot(); layer = w.getLayer(); } }
                if (r == null) r = ua.getRootInActiveWindow();
                if (r != null) { front = String.valueOf(r.getPackageName()); walk(r, l, 0, false); return l; }
            } catch (Exception ignored) { } // the screen changed while it was being read
            pause(300);
        }
        front = ""; return new ArrayList<>();
    }

    private void walk(AccessibilityNodeInfo n, List<Thing> l, int depth, boolean inside) {
        if (n == null || l.size() > 4000 || depth > 80) return;
        Thing t = new Thing(); t.node = n; t.depth = depth; t.inside = inside; t.order = n.getDrawingOrder();
        for (int i = l.size() - 1; i >= 0 && t.parent == null && depth > 0; i--) if (l.get(i).depth == depth - 1) t.parent = l.get(i);
        n.getBoundsInScreen(t.box);
        t.cls = String.valueOf(n.getClassName()).replaceFirst(".*\\.", "");
        t.web = t.cls.equals("WebView") || t.parent != null && t.parent.web;
        t.id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName().replaceFirst(".*[:/]", "");
        t.editable = n.isEditable(); t.scrollable = n.isScrollable(); t.holdable = n.isLongClickable();
        CharSequence s = n.getText(); if (s == null || s.length() == 0) s = n.getContentDescription();
        t.label = s == null ? "" : s.toString().trim();
        boolean big = (long) t.box.width() * t.box.height() > (long) W * H * 6 / 10;
        t.tappable = n.isEnabled() && !big && (n.isClickable() || n.isCheckable() || t.editable);
        t.seen = n.isVisibleToUser() && t.box.width() > 4 && t.box.height() > 4 && Rect.intersects(t.box, new Rect(0, 0, W, H));
        int at = l.size(); l.add(t);
        int c = n.getChildCount(); t.leaf = c == 0;
        for (int i = 0; i < c; i++) walk(n.getChild(i, AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_DEPTH_FIRST), l, depth + 1, inside || t.tappable);
        t.end = l.size();
        if (t.tappable && t.label.isEmpty()) {
            StringBuilder b = new StringBuilder();
            for (int i = at + 1; i < t.end && b.length() < 120; i++) if (!l.get(i).label.isEmpty() && b.indexOf(l.get(i).label) < 0) b.append(b.length() > 0 ? " " : "").append(l.get(i).label);
            t.label = b.toString();
        }
    }

    private String sign(List<Thing> l) { StringBuilder b = new StringBuilder(front); for (Thing t : l) if (t.seen && (t.tappable || !t.label.isEmpty())) b.append(t.label).append(t.box.toShortString()); return Integer.toHexString(b.toString().hashCode()) + b.length(); }

    /** Waits for the screen to stop changing, at most a few seconds: some screens never do. */
    private List<Thing> settle() {
        long end = SystemClock.uptimeMillis() + cfg.optInt("settleMs", 2200);
        pause(250); List<Thing> l = look(); String a = sign(l);
        while (SystemClock.uptimeMillis() < end) { pause(180); l = look(); String b = sign(l); if (b.equals(a)) break; a = b; }
        return l;
    }

    private static boolean has(List<Thing> l, Pattern p) { if (p == null) return false; for (Thing t : l) if (t.seen && p.matcher(t.label).find()) return true; return false; }

    // ---------- touching

    private void touch(int action, long down, float x, float y) {
        MotionEvent.PointerProperties[] pp = { new MotionEvent.PointerProperties() }; pp[0].id = 0; pp[0].toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords[] pc = { new MotionEvent.PointerCoords() }; pc[0].x = x; pc[0].y = y; pc[0].pressure = 1; pc[0].size = 1;
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, pp, pc, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        ua.injectInputEvent(e, true); e.recycle();
    }
    private void press(float x, float y, long ms) { long d = SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, d, x, y); pause(ms); touch(MotionEvent.ACTION_UP, d, x, y); taps++; }
    private void drag(float x, float y, float x2, float y2) {
        long d = SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, d, x, y);
        for (int i = 1; i <= 12; i++) { pause(14); touch(MotionEvent.ACTION_MOVE, d, x + (x2 - x) * i / 12, y + (y2 - y) * i / 12); }
        pause(60); touch(MotionEvent.ACTION_UP, d, x2, y2);
    }
    private void swipe(String way) {
        float cx = W / 2f, cy = H / 2f, dx = W * .34f, dy = H * .24f;
        if (way.equals("up")) drag(cx, cy + dy, cx, cy - dy); else if (way.equals("down")) drag(cx, cy - dy, cx, cy + dy);
        else if (way.equals("left")) drag(cx + dx, cy, cx - dx, cy); else drag(cx - dx, cy, cx + dx, cy);
    }
    private void key(int code) {
        long d = SystemClock.uptimeMillis();
        ua.injectInputEvent(new KeyEvent(d, d, KeyEvent.ACTION_DOWN, code, 0), true); ua.injectInputEvent(new KeyEvent(d, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0), true);
    }
    private void back() { did("back"); key(KeyEvent.KEYCODE_BACK); }

    /** True when something else, like a bar at the bottom, lies over the middle of this. */
    private boolean covered(List<Thing> l, int at) {
        Thing t = l.get(at); int x = middle(t).centerX(), y = middle(t).centerY(); if (y < top || y > bottom) return true;
        for (int i = 0; i < l.size(); i++) { Thing o = l.get(i); if ((i < at || i >= t.end) && o.tappable && o.seen && o.box.contains(x, y) && !t.label.contains(o.label) && above(o, t, i > at)) return true; }
        return false;
    }
    /** Whether o is drawn over t. Things are listed in reading order, so what counts is the drawing order where their parents part. A web page has none. */
    private static boolean above(Thing o, Thing t, boolean later) {
        while (o.depth > t.depth) { if (o.parent == t) return false; o = o.parent; }
        while (t.depth > o.depth) { if (t.parent == o) return false; t = t.parent; }
        while (o.parent != t.parent) { o = o.parent; t = t.parent; }
        return o.order == t.order ? later : o.order > t.order;
    }
    private Rect middle(Thing t) { Rect r = new Rect(t.box); if (!r.intersect(0, 0, W, H)) return t.box; return r; }

    private void tap(Thing t, boolean hold) {
        Rect r = middle(t);
        did((hold ? "hold " : "tap ") + (t.label.isEmpty() ? t.cls + (t.id.isEmpty() ? "" : " " + t.id) + " at " + r.centerX() + "," + r.centerY() : "\"" + cut(t.label, 60) + "\""));
        // On the emulator a page that scrolls inside itself can take a touch as if it had not scrolled. Asking the button itself is sure.
        if (t.web && t.scrolled && !hold && !t.editable && t.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { taps++; pause(50); return; }
        press(r.centerX(), r.centerY(), hold ? 1800 : 50);
    }

    /** Finds something by what it says, scrolling to it when it is further down. */
    private Thing find(String what, boolean must) throws Missing {
        boolean re = what.startsWith("~"); String w = re ? what.substring(1) : what; int nth = 1;
        Matcher m = Pattern.compile("^(.*)#(\\d+)$").matcher(w); if (m.matches()) { w = m.group(1); nth = Integer.parseInt(m.group(2)); }
        Pattern p = Pattern.compile(re ? w : Pattern.quote(w), Pattern.CASE_INSENSITIVE);
        String before = "";
        long end = SystemClock.uptimeMillis() + (must ? 30000 : 1500); int scrolls = 0, shown = 0, away = 0, moved = 0;
        while (true) {
            List<Thing> l = settle(); check(l);
            if (!ours()) { if (system(l)) continue; if (must && SystemClock.uptimeMillis() > end - 20000 && away++ < 2) { start(false); continue; } }
            int best = -1, score = 0, off = -1;
            for (int pass = 4; pass > 0 && best < 0; pass--) { int n = 0; for (int i = 0; i < l.size(); i++) {
                Thing t = l.get(i); if (t.label.isEmpty()) continue;
                int s = re ? p.matcher(t.label).find() ? 3 : 0 : t.label.equalsIgnoreCase(w) ? 3 : p.matcher(t.label).lookingAt() ? 2 : p.matcher(t.label).find() ? 1 : 0;
                if (s > 0 && t.tappable) s++;
                if (s < pass || s == 0 || (s > pass)) continue;
                if (t.inside && !t.tappable && twin(l, i, p)) continue;
                if (!t.seen || covered(l, i)) { if (off < 0) off = i; continue; }
                if (++n == nth) { best = i; score = s; break; }
            } }
            if (best >= 0) { // a page can say where a thing was before it scrolled
                Thing t = l.get(best); Rect r = new Rect(); t.scrolled = scrolls + shown > 0; pause(scrolls + shown > 0 ? 500 : 60);
                if (t.node.refresh()) { t.node.getBoundsInScreen(r); if (r.equals(t.box)) return t; } else if (SystemClock.uptimeMillis() > end) return t;
                if (++moved > 5) return t;
                continue;
            }
            if (SystemClock.uptimeMillis() > end) break;
            if (off >= 0 && shown++ < 8) {
                Thing t = l.get(off); boolean down = t.box.centerY() > H / 2;
                // The way a person gets there. A thing off to the side, or one a swipe can't reach, is asked to show itself.
                if (shown > 5 || t.box.right <= 0 || t.box.left >= W) t.node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId()); else swipe(down ? "up" : "down");
                pause(600); continue;
            }
            if (!must && scrolls == 0) break;
            String now = sign(l);
            if (scrolls < 14) { swipe(now.equals(before) || scrolls > 9 ? "down" : "up"); scrolls++; } else pause(500);
            before = now;
        }
        if (must) throw new Missing("Could not find \"" + what + "\"");
        return null;
    }
    private boolean twin(List<Thing> l, int at, Pattern p) { for (int i = at - 1; i >= 0; i--) if (l.get(i).end > at && l.get(i).tappable) return p.matcher(l.get(i).label).find(); return false; }

    /** Android's own questions (may Octave read your music?) are answered yes. Anything else in front is another app. */
    private boolean system(List<Thing> l) {
        if (front.contains("permissioncontroller")) {
            for (String s : new String[] { "While using the app", "Allow all", "Allow", "Only this time", "OK", "Done" }) for (Thing t : l) if (t.tappable && t.seen && t.label.equalsIgnoreCase(s)) { tap(t, false); settle(); return true; }
        }
        if (front.equals("android")) for (Thing t : l) if (t.tappable && t.seen && t.label.matches("(?i)wait|ok|close app")) { tap(t, false); settle(); return true; }
        return false;
    }

    /** Back to the app after a button opened something else. */
    private List<Thing> stay(List<Thing> l) {
        for (int i = 0; i < 4 && !ours(); i++) { if (system(l)) { l = settle(); continue; } did("(in " + front + ")"); if (i < 2) back(); else { root("am force-stop " + (front.isEmpty() || front.contains("systemui") || front.contains("launcher") ? "robot.none" : front)); start(false); } l = settle(); }
        return l;
    }

    private void start(boolean fresh) {
        if (fresh) shell("am force-stop " + app);
        did(fresh ? "open the app" : "return to the app"); shell(launch);
        long end = SystemClock.uptimeMillis() + 30000; while (SystemClock.uptimeMillis() < end) { look(); if (ours() || front.contains("permissioncontroller")) break; pause(300); }
    }

    // ---------- the tour

    private void open() throws Exception {
        where = "opening the app"; start(true);
        long end = SystemClock.uptimeMillis() + 45000; boolean ok = false; List<Thing> l = null;
        while (!ok && SystemClock.uptimeMillis() < end) { l = settle(); if (!ours()) { system(l); continue; } ok = has(l, home) || has(l, first); }
        pause(4000); check(settle()); errorFiles(false); checkExits(false); picture("opened"); words("opened");
        if (!ok) problem("missing", "The app did not get to its first screen");
        else visited.put("First screen");
    }

    private void tour() throws Exception {
        where = "first run"; start(true);
        try { steps(cfg.optJSONArray("setup")); atHome("After setting up"); } catch (Missing e) { problem("missing", e.getMessage()); words("first-run"); return; }
        picture("home"); words("home"); visited.put("Home"); errorFiles(false);
        shell("am force-stop " + app); snapshot(true);
        // Several phones can share the tour: each takes every so many-th screen.
        JSONArray every = cfg.getJSONArray("tour"), all = new JSONArray(); for (int i = part - 1; i < every.length(); i += parts) all.put(every.get(i));
        for (int i = 0; i < all.length(); i++) screen(all.getJSONObject(i), Math.max(15000, (endAt - SystemClock.uptimeMillis()) / (all.length() - i)));
        // A crash is a crash, but a slow phone can look like a missing screen. Those screens get another go, and what happens again counts.
        for (int i = 0; i < all.length(); i++) {
            JSONObject s = all.getJSONObject(i); boolean again = false;
            for (Iterator<JSONObject> it = problems.values().iterator(); it.hasNext(); ) { JSONObject o = it.next(); if (o.getString("where").equals(s.getString("name")) && o.getString("kind").matches("missing|freeze|stuck|blank")) { it.remove(); again = true; } }
            if (again) { say("Once more, to be sure: " + s.getString("name")); screen(s, 60000); }
        }
        if (part == 1) shake();
    }

    private void screen(JSONObject s, long share) throws Exception {
        where = s.getString("name"); trail.clear();
        long stop = SystemClock.uptimeMillis() + share;
        for (int go = 1; ; go++) {
            snapshot(false); start(true);
            try {
                atHome("On opening"); steps(s.optJSONArray("steps"));
                if (s.has("see")) see(s.getString("see"));
                List<Thing> l = settle(); check(l); blank(l); visited.put(where);
                picture(where); words(where);
                break;
            } catch (Missing e) {
                if (go < 2 && ours()) { say("Trying " + where + " again: " + e.getMessage()); continue; }
                words(where + "-missing"); problem("missing", e.getMessage() + ". If the app calls it something else now, change tour.json."); break;
            }
        }
        explore(s.optInt("explore", cfg.optInt("explore", 25)), stop);
        leave(); errorFiles(false); checkExits(false);
        say(where + ": done, " + taps + " taps so far, " + problems.size() + " problems");
    }

    private void atHome(String when) throws Missing {
        long end = SystemClock.uptimeMillis() + 30000;
        while (SystemClock.uptimeMillis() < end) { List<Thing> l = settle(); check(l); if (!ours()) { if (!system(l)) start(false); continue; } if (has(l, home)) return; }
        throw new Missing(when + ", the home screen did not come up");
    }

    private void see(String what) throws Missing {
        Pattern p = Pattern.compile(what, Pattern.CASE_INSENSITIVE); long end = SystemClock.uptimeMillis() + 15000;
        do { List<Thing> l = settle(); check(l); if (has(l, p)) return; } while (SystemClock.uptimeMillis() < end);
        throw new Missing("Expected to see \"" + what + "\"");
    }

    private void steps(JSONArray a) throws Missing {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i), v = s.substring(s.indexOf(':') + 1); String verb = s.indexOf(':') > 0 ? s.substring(0, s.indexOf(':')) : "";
            if (s.equals("back")) back();
            else if (verb.equals("see")) see(v);
            else if (verb.equals("maybe")) { Thing t = find(v, false); if (t != null) tap(t, false); }
            else if (verb.equals("hold")) tap(find(v, true), true);
            else if (verb.equals("swipe")) { did(s); swipe(v); }
            else if (verb.equals("wait")) pause(Long.parseLong(v));
            else if (verb.equals("type")) { did(s); AccessibilityNodeInfo f = ua.findFocus(AccessibilityNodeInfo.FOCUS_INPUT); if (f == null) for (Thing t : look()) if (t.editable && t.seen) { f = t.node; break; } if (f != null) set(f, v); }
            else if (verb.equals("at")) { did(s); String[] p = v.split(","); press(W * Float.parseFloat(p[0]) / 100, H * Float.parseFloat(p[1]) / 100, 50); }
            else if (verb.equals("holdat")) { did(s); String[] p = v.split(","); press(W * Float.parseFloat(p[0]) / 100, H * Float.parseFloat(p[1]) / 100, 1800); }
            else if (verb.equals("play")) play(Integer.parseInt(v));
            else if (verb.equals("shell")) { String r = shell(v + " 2>&1").trim(); did(s + (r.isEmpty() ? "" : " (" + cut(r, 900) + ")")); }
            else tap(find(verb.equals("tap") ? v : s, true), false);
            check(settle());
        }
    }

    /** Anywhere taps and swipes, for the parts of a screen that are one drawing, like a game. */
    private void play(int n) {
        for (int i = 0; i < n; i++) {
            float x = W * (.08f + random.nextFloat() * .84f), y = H * (.16f + random.nextFloat() * .7f); int k = random.nextInt(10);
            if (k < 6) { did("tap at " + (int) x + "," + (int) y); press(x, y, 40); } else { double a = random.nextDouble() * 6.28; float d = W * .3f; did("swipe from " + (int) x + "," + (int) y); drag(x, y, x + (float) Math.cos(a) * d, y + (float) Math.sin(a) * d); }
            pause(120); if (i % 6 == 5) { List<Thing> l = look(); check(l); if (!ours()) stay(l); }
        }
    }

    private static final String[] TYPE = { "12", "Robot test", "1,250.5", "A longer line with an emoji 🙂 and \"quotes\" <b>&amp;</b>" };

    private void set(AccessibilityNodeInfo n, String s) { Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, s); n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b); }

    /** Tries what has been tried least, over and over, wherever that leads. */
    private void explore(int n, long stop) {
        int stale = 0; String before = "";
        for (int i = 0; i < n && SystemClock.uptimeMillis() < stop; i++) {
            List<Thing> l = settle(); check(l);
            if (!ours()) { l = stay(l); if (!ours()) return; }
            blank(l);
            Thing best = null; int low = Integer.MAX_VALUE; boolean hold = false;
            for (int k = 0; k < l.size(); k++) {
                Thing t = l.get(k); if (!t.seen || !(t.tappable || t.leaf && !t.inside && !t.label.isEmpty()) || t.box.width() < 12 || t.box.height() < 12) continue;
                if (avoid != null && avoid.matcher(t.label).find() || covered(l, k)) continue;
                int s = times(tapped, t.key()) * 12 + Math.min(11, times(kinds, t.kind())) + (t.tappable ? 0 : 8);
                if (s < low) { low = s; best = t; }
            }
            if (best == null || low >= 12) {
                String now = sign(l);
                if (stale++ < 3 && !now.equals(before)) { did("swipe up"); swipe("up"); } else { if (has(l, home) && stale > 4) return; back(); stale = 0; if (!ours()) stay(settle()); }
                before = now; continue;
            }
            stale = 0;
            tapped.put(best.key(), times(tapped, best.key()) + 1); kinds.put(best.kind(), times(kinds, best.kind()) + 1);
            hold = best.holdable && random.nextInt(4) == 0;
            tap(best, hold);
            if (best.editable) { pause(300); String s = TYPE[random.nextInt(TYPE.length)]; did("type " + s); set(best.node, s); }
        }
        check(settle());
    }
    private static int times(Map<String, Integer> m, String k) { Integer i = m.get(k); return i == null ? 0 : i; }

    /** Back has to lead out of every screen. */
    private void leave() {
        for (int i = 0; i < 14; i++) { List<Thing> l = settle(); check(l); if (!ours() || has(l, home)) return; back(); }
        List<Thing> l = settle(); if (ours() && !has(l, home)) problem("stuck", "Pressing back 14 times does not lead out of this screen");
    }

    private void blank(List<Thing> l) {
        if (!ours()) return;
        for (Thing t : l) if (t.seen && (!t.label.isEmpty() || t.tappable)) return;
        pause(6000); l = look(); if (!ours()) return;
        for (Thing t : l) if (t.seen && (!t.label.isEmpty() || t.tappable)) return;
        Bitmap b = ua.takeScreenshot(); if (b == null) return;
        Bitmap s = Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), 24, 48, true); int lo = 255, hi = 0;
        for (int y = 4; y < 44; y++) for (int x = 0; x < 24; x++) { int c = s.getPixel(x, y), v = ((c >> 16 & 255) + (c >> 8 & 255) + (c & 255)) / 3; lo = Math.min(lo, v); hi = Math.max(hi, v); }
        if (hi - lo < 14) problem("blank", "The screen is empty");
    }

    /** Things that happen to a phone while an app is open. */
    private void shake() throws Exception {
        String[][] all = {
            { "Turned sideways", "settings put system accelerometer_rotation 0; settings put system user_rotation 1", "settings put system user_rotation 0" },
            { "Largest text", "settings put system font_scale 1.5", "settings put system font_scale 1.0" },
            { "Light and dark", "cmd uimode night no", "cmd uimode night yes" },
            { "Left and came back", "input keyevent KEYCODE_HOME", launch },
            { "Closed by Android in the background", "input keyevent KEYCODE_HOME; sleep 2; am kill " + app, launch } };
        for (String[] s : all) {
            where = s[0]; trail.clear(); snapshot(false); start(true);
            try {
                atHome("On opening"); did(s[0]); shell(s[1]); pause(2500); size(); List<Thing> l = settle(); check(l); boolean here = ours(); if (here) { blank(l); picture(where); }
                shell(s[2]); pause(1500); size(); if (!ours()) start(false); atHome("Afterwards"); if (!here) picture(where); visited.put(where);
            } catch (Missing e) { problem("missing", e.getMessage()); }
            finally { shell(s[2]); }
            errorFiles(false); checkExits(false);
        }
    }

    /** Every screen starts from the same saved data, whatever the robot did on the one before. */
    private void snapshot(boolean make) {
        String d = "/data/data/" + app, s = "/data/local/tmp/robot-snap";
        if (make) root("rm -rf " + s + "; cp -R --preserve=a " + d + " " + s);
        else { shell("am force-stop " + app); root("rm -rf " + d + "/* ; cp -R --preserve=a " + s + "/. " + d + "/"); fileSizes.clear(); errorFiles(true); }
    }

    // ---------- writing it down

    private void did(String s) { trail.add(s); }
    private void say(String s) { Bundle b = new Bundle(); b.putString("say", s); sendStatus(1, b); }
    private static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) + "…" : s; }
    private static void pause(long ms) { SystemClock.sleep(ms); }

    private String picture(String name) {
        String f = String.format(Locale.ROOT, "%03d-%s.jpg", ++shots, name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-"));
        try (FileOutputStream o = new FileOutputStream(new File(out, f))) {
            Bitmap b = ua.takeScreenshot(); if (b == null) return "";
            b = b.copy(Bitmap.Config.ARGB_8888, false); Bitmap.createScaledBitmap(b, b.getWidth() / 2, b.getHeight() / 2, true).compress(Bitmap.CompressFormat.JPEG, 70, o); return f;
        } catch (Exception e) { return ""; }
    }

    private String shown() {
        StringBuilder b = new StringBuilder();
        for (Thing t : look()) if (t.seen && !t.inside && !t.label.isEmpty() && b.length() < 700) b.append(b.length() > 0 ? " | " : "").append(cut(t.label.replace('\n', ' '), 50));
        return (ours() ? "" : "(" + front + ") ") + b;
    }

    /** What the robot can read and tap on this screen, for whoever writes tour.json. */
    private void words(String name) throws Exception {
        StringBuilder b = new StringBuilder("in " + front + "\n");
        for (Thing t : look()) if (!t.label.isEmpty() || t.tappable) b.append(t.seen ? "" : "(off) ").append(t.tappable ? "* " : "  ").append(t.cls).append(t.id.isEmpty() ? "" : "#" + t.id).append(t.inside ? " in" : "").append("  ").append(cut(t.label.replace('\n', ' '), 140)).append("  ").append(t.box.toShortString()).append('\n');
        try (FileOutputStream o = new FileOutputStream(new File(out, name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-") + ".txt"))) { o.write(b.toString().getBytes(StandardCharsets.UTF_8)); }
    }

    private void report() throws Exception {
        JSONObject r = new JSONObject(); r.put("app", app); r.put("mode", mode); r.put("taps", taps); r.put("controls", tapped.size()); r.put("visited", visited); r.put("problems", new JSONArray(problems.values()));
        try (FileOutputStream o = new FileOutputStream(new File(out, "report-" + mode + ".json"))) { o.write(r.toString(1).getBytes(StandardCharsets.UTF_8)); }
    }
}
