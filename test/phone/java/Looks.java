package com.ev.folio;

import android.app.Activity;
import android.graphics.*;
import android.text.Layout;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

/** Reads a screen the way a careful eye would: words cut short, clipped, broken, on top of each other, at the edge or hard to read, and buttons too small to hit. */
final class Looks {
    final Activity a;
    final String set;
    final Set<String> found = new LinkedHashSet<>();
    int screens;
    /** Titles and names from the books themselves may end in dots. */
    static final Set<String> MAY_END = new HashSet<>(Arrays.asList(Rig.LONG, "Weekly meeting notes and long follow-up list", "Various Artists and Very Many Contributors", "Chapter 42. The Whiteness of the Whale", "To Read This Winter",
            "Annual Report 2025", "Square Cover Book", "The Colour of Magic", "The Light Fantastic", "Equal Rites", "White Cover", "Locked Book", "Herman Melville", "Terry Pratchett", "Big Publisher", "Bram Stoker", "Plain Days", "Books and papers"));
    static boolean mayEnd(String t) { return MAY_END.contains(t) || t.startsWith("Book ") && t.contains("Terry Pratchett") || t.contains("Internal storage/Documents")
            || t.contains("heading that needs") || t.contains("nobody in the house"); }

    Looks(Activity a, String set) { this.a = a; this.set = set; }

    static final class Leaf { TextView v; RectF box; Object branch; boolean floats; }

    void check(String screen) throws Exception {
        screens++;
        View decor = a.getWindow().getDecorView();
        View top = Sheet.current != null ? Sheet.current.panel : decor;
        Bitmap pic = Rig.picture(a);
        if (!Rig.OUT.isEmpty()) {
            new File(Rig.OUT).mkdirs();
            try (FileOutputStream o = new FileOutputStream(Rig.OUT + "/" + set + "-" + screen + ".png")) { pic.compress(Bitmap.CompressFormat.PNG, 100, o); }
        }
        List<Leaf> leaves = new ArrayList<>();
        walk(top, screen, pic, leaves, null, 1f);
        for (int i = 0; i < leaves.size(); i++) for (int k = i + 1; k < leaves.size(); k++) {
            Leaf x = leaves.get(i), y = leaves.get(k);
            if (x.floats != y.floats) continue;             // a bar floats over the list on purpose
            RectF r = new RectF();
            if (r.setIntersect(x.box, y.box) && r.width() > Ui.dp(2) && r.height() > Ui.dp(3)) say(screen, "on top of each other: " + name(x.v) + " and " + name(y.v));
        }
    }

    void say(String screen, String what) { found.add(set + " " + screen + ": " + what); }

    static String name(TextView v) { String s = v.getText().toString().replace('\n', ' '); return "\"" + (s.length() > 40 ? s.substring(0, 40) + "…" : s) + "\""; }

    private void walk(View v, String screen, Bitmap pic, List<Leaf> leaves, Object branch, float alpha) {
        if (v.getVisibility() != View.VISIBLE || (alpha *= v.getAlpha()) < 0.1f || v.getWidth() == 0) return;
        if (v instanceof android.webkit.WebView) return;
        Rect seen = new Rect();
        if (!v.getGlobalVisibleRect(seen)) return;
        if (v.isClickable() && v.isEnabled() && !(v instanceof AbsListView) && !(v instanceof TextView && ((TextView) v).isTextSelectable())) {
            float w = v.getWidth() / Ui.density, h = v.getHeight() / Ui.density;
            if (Math.min(w, h) < 36) say(screen, "too small to hit (" + Math.round(w) + " by " + Math.round(h) + "): " + (v instanceof TextView ? name((TextView) v) : v.getContentDescription()));
        }
        if (v instanceof TextView && ((TextView) v).getText().length() > 0) text((TextView) v, seen, screen, pic, leaves, alpha);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) walk(((ViewGroup) v).getChildAt(i), screen, pic, leaves, branch, alpha);
    }

    private void text(TextView v, Rect seen, String screen, Bitmap pic, List<Leaf> leaves, float alpha) {
        Layout l = v.getLayout();
        if (l == null) return;
        String t = v.getText().toString();
        boolean field = v instanceof EditText;
        float left = Float.MAX_VALUE, right = 0;
        int n = Math.min(l.getLineCount(), v.getMaxLines() > 0 ? v.getMaxLines() : Integer.MAX_VALUE);
        for (int i = 0; i < n; i++) {
            left = Math.min(left, l.getLineLeft(i)); right = Math.max(right, l.getLineRight(i));
            int e = l.getLineEnd(i);
            if (i < l.getLineCount() - 1 && e > 0 && e < t.length() && Character.isLetterOrDigit(t.charAt(e - 1)) && Character.isLetterOrDigit(t.charAt(e))) say(screen, "a word broken in two: " + name(v));
            if (l.getEllipsisCount(i) > 0 && !mayEnd(t) && !field) say(screen, "cut short: " + name(v));
        }
        int inW = v.getWidth() - v.getTotalPaddingLeft() - v.getTotalPaddingRight(), inH = v.getHeight() - v.getCompoundPaddingTop() - v.getCompoundPaddingBottom();
        if (!field && right - left > inW + 2) say(screen, "wider than its place: " + name(v));
        if (!field && l.getLineBottom(n - 1) > inH + 2 && l.getLineBottom(n - 1) - inH > v.getTextSize() * .12f) say(screen, "taller than its place: " + name(v));
        // where the letters are on the screen
        int[] at = new int[2];
        v.getLocationInWindow(at);
        RectF box = new RectF(at[0] + v.getTotalPaddingLeft() + left - v.getScrollX(), at[1] + v.getTotalPaddingTop() + l.getLineTop(0), 0, 0);
        box.right = box.left + right - left;
        box.bottom = at[1] + v.getTotalPaddingTop() + l.getLineBottom(n - 1);
        boolean across = false, down = false, floats = true;
        for (Object p = v.getParent(); p instanceof View; p = ((View) p).getParent()) {
            if (p instanceof HorizontalScrollView) across = true;
            if (p instanceof ScrollView || p instanceof AbsListView) { down = true; if (p instanceof AbsListView) floats = false; }
        }
        View decor = a.getWindow().getDecorView();
        if (!across && !field && (box.left < Ui.dp(12) || box.right > decor.getWidth() - Ui.dp(12))) say(screen, "at the edge of the screen: " + name(v));
        if (!across && !field && (box.left < seen.left - 1 || box.right > seen.right + 1)) say(screen, "cut off at the side: " + name(v));
        if (!down && (box.top + v.getTextSize() * .1f < seen.top || box.bottom - v.getTextSize() * .3f > seen.bottom)) say(screen, "cut off above or below: " + name(v));
        if (!down && box.top < Ui.dp(Rig.TOP) - 2 && decor.getHeight() > decor.getWidth()) say(screen, "under the clock: " + name(v));
        if (field && !box.intersect(seen.left, seen.top, seen.right, seen.bottom)) return;       // a field scrolls inside itself: only its visible part counts
        Leaf f = new Leaf(); f.v = v; f.box = box; f.floats = floats;
        if (seen.height() >= v.getHeight() - 2) { leaves.add(f); if (v.isEnabled() && !covered(v, box)) contrast(v, box, seen, screen, pic, alpha); }
    }

    /** True when a bar or a message lies over the middle of these words. */
    private static boolean covered(View v, RectF box) {
        for (View p = v; p.getParent() instanceof ViewGroup; p = (View) p.getParent()) {
            ViewGroup g = (ViewGroup) p.getParent();
            for (int i = g.indexOfChild(p) + 1; i < g.getChildCount(); i++) {
                View o = g.getChildAt(i);
                Rect r = new Rect();
                if (o.getVisibility() == View.VISIBLE && o.getBackground() != null && o.getGlobalVisibleRect(r) && r.contains((int) box.centerX(), (int) box.centerY())) return true;
            }
        }
        return false;
    }

    /** The colour of the letters against what is really drawn around them. */
    private void contrast(TextView v, RectF box, Rect seen, String screen, Bitmap pic, float alpha) {
        int c = v.getCurrentTextColor();
        if (v instanceof EditText && v.getText().length() == 0) c = v.getCurrentHintTextColor();
        // the commonest colour just around the letters is what they stand on
        int x0 = Math.max(seen.left, (int) box.left - 4), x1 = Math.min(seen.right, (int) box.right + 4), y0 = Math.max(seen.top, (int) box.top), y1 = Math.min(seen.bottom, (int) box.bottom);
        if (x1 <= x0 || y1 <= y0) return;
        List<Double> all = new ArrayList<>();
        int letters = 0;
        float al = Color.alpha(c) / 255f * alpha;
        for (int y = y0; y < y1; y += 2) for (int x = x0; x < x1; x += 2) {
            if (x >= pic.getWidth() || y >= pic.getHeight() || x < 0 || y < 0) continue;
            int p = pic.getPixel(x, y), ink = Color.rgb(mix(Color.red(c), Color.red(p), al), mix(Color.green(c), Color.green(p), al), mix(Color.blue(c), Color.blue(p), al));
            if (Math.abs(Color.red(p) - Color.red(ink)) + Math.abs(Color.green(p) - Color.green(ink)) + Math.abs(Color.blue(p) - Color.blue(ink)) < 48) letters++;
            all.add(ratio(ink, p));
        }
        if (letters < 3) return;        // something lies over it: these words can't be seen at all
        // what most of the ground gives, so a pill of many colours is judged as a whole; the letters themselves are the smaller part
        Collections.sort(all);
        double k = all.get(all.size() * 7 / 10);
        if (k < (v.getTextSize() >= Ui.dp(18) ? 3 : 4)) say(screen, "hard to read (" + Math.round(k * 10) / 10.0 + " to 1): " + name(v));
    }
    private static int mix(int a, int b, float t) { return Math.round(a * t + b * (1 - t)); }
    private static double ratio(int a, int b) { double x = lum(a), y = lum(b); return (Math.max(x, y) + .05) / (Math.min(x, y) + .05); }
    private static double lum(int c) { return .2126 * lin(Color.red(c)) + .7152 * lin(Color.green(c)) + .0722 * lin(Color.blue(c)); }
    private static double lin(int v) { double s = v / 255.0; return s <= .03928 ? s / 12.92 : Math.pow((s + .055) / 1.055, 2.4); }
}
