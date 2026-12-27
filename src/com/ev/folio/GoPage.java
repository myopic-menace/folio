package com.ev.folio;

import android.app.Activity;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

/** Going to a page of a PDF by the number that is printed on it. */
final class GoPage {
    private GoPage() {}

    interface To { void page(int page); }

    static void sheet(final Activity a, FrameLayout root, View blur, final PdfNumbers n, final To to) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(6));
        TextView title = Ui.h2(a, "Go to page", 16);
        title.setPadding(Ui.dp(2), Ui.dp(4), 0, Ui.dp(4));
        c.addView(title);
        final TextView hint = Ui.text(a, n.printed == null ? "1 to " + n.count : "The number printed on the page", 13.5f, Ui.TEXT3, Ui.REG);
        hint.setPadding(Ui.dp(2), 0, 0, Ui.dp(12));
        hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        c.addView(hint);
        final EditText et = new EditText(a);
        et.setSingleLine(true);
        et.setHint("Page");
        et.setInputType(n.letters() ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS : InputType.TYPE_CLASS_NUMBER);
        et.setImeOptions(EditorInfo.IME_ACTION_GO);
        Ui.fieldGlass(et, false);
        c.addView(et);
        TextView go = Ui.text(a, "Go", 15, Ui.TEXT, Ui.MED);
        go.setGravity(Gravity.CENTER);
        Ui.openPrimary(go);
        Ui.pressable(go);
        go.setPadding(Ui.dp(24), Ui.dp(13), Ui.dp(24), Ui.dp(13));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2);
        gl.topMargin = Ui.dp(16);
        c.addView(go, gl);
        final Runnable run = new Runnable() { public void run() {
            String t = et.getText().toString().trim();
            if (t.isEmpty()) return;
            int p = n.find(t);
            if (p < 0) { hint.setTextColor(Ui.DANGER); hint.setText("There is no page " + t); et.selectAll(); return; }
            Marks.hideKeyboard(a, et);
            Sheet.dismissCurrent();
            to.page(p);
        } };
        go.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { run.run(); } });
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() { public boolean onEditorAction(TextView v, int k, KeyEvent e) { run.run(); return true; } });
        Sheet.show(a, root, c, blur).onDismiss(new Runnable() { public void run() { Marks.hideKeyboard(a, et); } });
        Marks.keyboard(a, et);
    }

    /** The line above the search results that takes a number to its page; hidden until a number is typed. */
    static TextView row(Activity a) {
        TextView t = Ui.text(a, "", 15.5f, Ui.ACCENT, Ui.MED);
        t.setPadding(Ui.dp(24), Ui.dp(12), Ui.dp(24), Ui.dp(12));
        t.setBackground(Ui.ripple(null, 0));
        t.setVisibility(View.GONE);
        return t;
    }

    /** The page that what was typed in search may mean, or -1. */
    static int find(PdfNumbers n, String typed) { return n == null || !typed.trim().matches("[0-9]{1,4}|[ivxl]{2,7}") ? -1 : n.find(typed); }

    static void fill(TextView row, final PdfNumbers n, String typed, final To to) {
        final int p = find(n, typed);
        row.setVisibility(p < 0 ? View.GONE : View.VISIBLE);
        if (p < 0) return;
        row.setText("Go to page " + typed.trim());
        row.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { to.page(p); } });
    }

    /** "Page 23 (33 of 420)"; on a narrow screen or with larger letters only "Page 23". */
    static String name(Activity a, PdfNumbers n, int page) {
        android.content.res.Configuration c = a.getResources().getConfiguration();
        return n.printed != null && c.screenWidthDp / c.fontScale < 340 ? n.name(page) : n.place(page);
    }

    /** Room for a finger on the first line of the bar, taken from the space above it. */
    static void tall(TextView count, View dock) {
        count.setPadding(count.getPaddingLeft(), Ui.dp(8), count.getPaddingRight(), Ui.dp(5));
        count.setMinHeight(Ui.dp(40));
        count.setGravity(Gravity.CENTER_VERTICAL);
        dock.setPadding(dock.getPaddingLeft(), Ui.dp(5), dock.getPaddingRight(), dock.getPaddingBottom());
    }

    /** Makes the page count in the bar a button for it. */
    static void button(TextView count, final Runnable open) {
        count.setBackground(Ui.ripple(null, 12));
        count.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { open.run(); } });
        count.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View v, android.view.accessibility.AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(v, i);
                i.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, "Go to a page"));
            }
        });
    }
}
