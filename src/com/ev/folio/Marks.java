package com.ev.folio;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;

/** What books and PDFs share for highlights and search: the highlight's sheet, the lists, the search field and the pill with the results. */
final class Marks {
    interface Changed { void changed(); void removed(); }
    interface Row { String where(Store.Highlight hl); void go(Store.Highlight hl); void open(Store.Highlight hl); }
    interface Pill { void step(int dir); void list(); void close(); }

    /** The colour a new highlight gets: the one picked last. */
    static String color(Store st) { String c = st.prefs.getString("hlcolor", "y"); return java.util.Arrays.asList(HL_KEYS).contains(c) ? c : "y"; }
    static final String[] HL_KEYS = {"y", "g", "b", "p"}, HL_NAMES = {"Yellow", "Green", "Blue", "Pink"};
    static int hlColor(String k) {
        switch (k) { case "g": return 0xFF34E2A0; case "b": return 0xFF5A96FF; case "p": return 0xFFFF6EB4; default: return 0xFFFFCD28; }
    }

    /** Colour, note, copy, share, delete for one highlight. */
    static void sheet(final Activity a, final FrameLayout root, final Store.Book book, final Store.Highlight hl, boolean focusNote, final Changed on) {
        final Store st = Store.get(a);
        final LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(6));
        LinearLayout quote = new LinearLayout(a);
        final View bar = new View(a);
        bar.setBackground(Ui.glass(2, hlColor(hl.color), 0));
        quote.addView(bar, new LinearLayout.LayoutParams(Ui.dp(4), -1));
        TextView q = Ui.text(a, hl.text, 15, Ui.TEXT, Typeface.create("serif", Typeface.NORMAL));
        q.setMaxLines(5);
        q.setEllipsize(TextUtils.TruncateAt.END);
        q.setLineSpacing(Ui.dp(3), 1f);
        q.setPadding(Ui.dp(14), Ui.dp(2), 0, Ui.dp(2));
        quote.addView(q, new LinearLayout.LayoutParams(0, -2, 1f));
        c.addView(quote);
        LinearLayout colors = new LinearLayout(a);
        colors.setGravity(Gravity.CENTER_VERTICAL);
        colors.setPadding(0, Ui.dp(12), 0, 0);
        final List<View> dots = new ArrayList<>();
        for (int i = 0; i < HL_KEYS.length; i++) {
            final String k = HL_KEYS[i];
            final View d = new View(a);
            dots.add(d);
            d.setContentDescription(HL_NAMES[i]);
            d.setTag(k);
            d.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                hl.color = k;
                Store.get(a).put("hlcolor", k);        // the next one starts in the colour chosen last
                st.save();
                on.changed();
                bar.setBackground(Ui.glass(2, hlColor(k), 0));
                paintDots(dots, k);
                v.animate().scaleX(1.2f).scaleY(1.2f).setDuration(110).withEndAction(new Runnable() { public void run() {
                    d.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(Ui.floaty()).start(); } }).start();
            } });
            // a 34dp dot in a 48dp target
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(48), Ui.dp(48));
            colors.addView(d, dl);
        }
        paintDots(dots, hl.color);
        colors.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        View copy = Ui.barButton(a, Ic.COPY, Ui.TEXT2);
        copy.setContentDescription("Copy");
        copy.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Highlight", hl.text));
            if (Build.VERSION.SDK_INT < 33) Ui.toast(a, "Copied");       // newer phones say so themselves
        } });
        colors.addView(copy);
        View del = Ui.barButton(a, Ic.TRASH, Ui.DANGER);
        del.setContentDescription("Delete highlight");
        final Sheet[] me = new Sheet[1];
        del.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            final Runnable go = new Runnable() { public void run() {
                book.highlights.remove(hl);
                st.save();
                on.removed();
                if (me[0] != null) me[0].dismiss();
                Ui.toast(a, "Highlight deleted");
            } };
            if (hl.note == null || hl.note.trim().isEmpty()) { go.run(); return; }
            hideKeyboard(a, v);
            Sheet.confirm(a, root, null, "Delete this highlight?", "The note you wrote on it goes with it.", "Delete", true, go, "Cancel", null);
        } });
        colors.addView(del);
        LinearLayout.LayoutParams rowl = new LinearLayout.LayoutParams(-1, -2);
        rowl.leftMargin = -Ui.dp(7);        // the dots line up with the quote above, the bin with the field below
        rowl.rightMargin = -Ui.dp(13);
        c.addView(colors, rowl);
        final EditText noteEt = new EditText(a);
        noteEt.setHint("Add a note…");
        Ui.fieldGlass(noteEt, false);
        noteEt.setTextSize(15);
        noteEt.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        noteEt.setMinLines(2);
        noteEt.setMaxLines(6);
        noteEt.setGravity(Gravity.TOP);
        noteEt.setText(hl.note == null ? "" : hl.note);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
        nl.topMargin = Ui.dp(12);
        c.addView(noteEt, nl);
        LinearLayout acts = new LinearLayout(a);
        acts.setGravity(Gravity.CENTER_VERTICAL);
        acts.setPadding(0, Ui.dp(14), 0, 0);
        TextView share = Ui.text(a, "Share", 15, Ui.TEXT2, Ui.MED);
        share.setPadding(Ui.dp(10), Ui.dp(12), Ui.dp(10), Ui.dp(12));
        share.setBackground(Ui.ripple(null, 16));
        share.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            Intent si = new Intent(Intent.ACTION_SEND);
            si.setType("text/plain");
            String body = "“" + hl.text + "”\n— " + book.title + (book.author != null && !book.author.isEmpty() ? ", " + book.author : "");
            if (hl.note != null && !hl.note.trim().isEmpty()) body += "\n\n" + hl.note;
            si.putExtra(Intent.EXTRA_TEXT, fits(body));
            a.startActivity(Intent.createChooser(si, "Share highlight"));
        } });
        acts.addView(share);
        acts.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView save = Ui.text(a, "Save note", 15, Ui.TEXT, Ui.MED);
        Ui.openPrimary(save);
        save.setPadding(Ui.dp(22), Ui.dp(12), Ui.dp(22), Ui.dp(12));
        save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            String n = noteEt.getText().toString().trim();
            hl.note = n.isEmpty() ? null : n;
            st.save();
            on.changed();
            hideKeyboard(a, noteEt);
            Sheet.dismissCurrent();
        } });
        Ui.pressable(save);
        acts.addView(save);
        c.addView(acts);
        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        me[0] = Sheet.show(a, root, sv, null).lightScrim().onDismiss(new Runnable() { public void run() { hideKeyboard(a, noteEt); } }).guard(null);
        if (focusNote) {
            noteEt.requestFocus();
            noteEt.postDelayed(new Runnable() { public void run() {
                ((android.view.inputmethod.InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(noteEt, 0);
            } }, 300);
        }
    }

    private static void paintDots(List<View> dots, String sel) {
        for (View d : dots) {
            String k = (String) d.getTag();
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(hlColor(k));
            if (k.equals(sel)) g.setStroke(Ui.dp(3), 0xFFFFFFFF);
            d.setBackground(new android.graphics.drawable.InsetDrawable(g, Ui.dp(7)));
            d.setSelected(k.equals(sel));
        }
    }

    /** Puts the cursor in a field and brings the keyboard up, once the sheet it is in has come. */
    static void keyboard(final Activity a, final EditText et) {
        et.requestFocus();
        et.postDelayed(new Runnable() { public void run() {
            ((android.view.inputmethod.InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(et, 0);
        } }, 280);
    }

    static void hideKeyboard(Activity a, View v) {
        ((android.view.inputmethod.InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    /** The highlights as a list: a tap goes to one, holding it opens it. */
    static void list(final Activity a, ListView lv, final Store.Book book, final Row on) {
        final List<Store.Highlight> items = book.highlights;
        if (items.size() > 1) {
            View all = Sheet.row(a, Ic.COPY, "Share all highlights", Ui.TEXT, new View.OnClickListener() { public void onClick(View v) {
                Intent si = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, book.title).putExtra(Intent.EXTRA_TEXT, allText(book, on));
                a.startActivity(Intent.createChooser(si, "Share highlights"));
            } });
            all.setLayoutParams(new AbsListView.LayoutParams(-1, -2));      // or Folio closes when the list is so long that this row isn't on the screen yet
            lv.addFooterView(all, null, false);
        }
        lv.setAdapter(new BaseAdapter() {
            public int getCount() { return items.size(); }
            public Object getItem(int p) { return items.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup parent) {
                Store.Highlight hl = items.get(p);
                LinearLayout row = new LinearLayout(a);
                row.setPadding(Ui.dp(22), Ui.dp(12), Ui.dp(22), Ui.dp(12));
                View bar = new View(a);
                bar.setBackground(Ui.glass(2, hlColor(hl.color), 0));
                row.addView(bar, new LinearLayout.LayoutParams(Ui.dp(4), -1));
                LinearLayout col = new LinearLayout(a);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(Ui.dp(14), 0, 0, 0);
                TextView t = Ui.text(a, hl.text, 15, Ui.TEXT, Typeface.create("serif", Typeface.NORMAL));
                t.setMaxLines(3);
                t.setEllipsize(TextUtils.TruncateAt.END);
                t.setLineSpacing(Ui.dp(2), 1f);
                col.addView(t);
                if (hl.note != null && !hl.note.trim().isEmpty()) {
                    TextView n = Ui.text(a, hl.note, 13.5f, Ui.ACCENT, Ui.REG);
                    n.setMaxLines(3);
                    n.setEllipsize(TextUtils.TruncateAt.END);
                    n.setPadding(0, Ui.dp(6), 0, 0);
                    col.addView(n);
                }
                TextView m = Ui.text(a, on.where(hl), 12, Ui.TEXT3, Ui.REG);
                m.setPadding(0, Ui.dp(6), 0, 0);
                col.addView(m);
                row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
                return row;
            }
        });
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> av, View v, int p, long id) {
                if (p >= items.size()) return;
                Store.Highlight hl = items.get(p);
                Sheet.dismissCurrent();
                on.go(hl);
            }
        });
        lv.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> av, View v, int p, long id) {
                if (p >= items.size()) return false;
                final Store.Highlight hl = items.get(p);
                Sheet.dismissCurrent();
                on.open(hl);
                return true;
            }
        });
    }

    /** One share can carry about this many letters before Android refuses it. */
    static final int MOST_SHARED = 150000;

    /** Every highlight with its note and place, as Markdown, which also reads well as plain text. */
    static String allText(Store.Book book, Row on) {
        StringBuilder sb = new StringBuilder("# ").append(book.title).append('\n');
        if (book.author != null && !book.author.trim().isEmpty()) sb.append(book.author.trim()).append('\n');
        for (int i = 0; i < book.highlights.size(); i++) {
            Store.Highlight hl = book.highlights.get(i);
            String one = "\n> " + hl.text.trim().replaceAll("\\s*\\n\\s*", "\n> ") + "\n\n" + (hl.note == null || hl.note.trim().isEmpty() ? "" : hl.note.trim() + "\n\n") + "— " + on.where(hl) + "\n";
            if (sb.length() + one.length() > MOST_SHARED) {
                int left = book.highlights.size() - i;
                return sb.append("\n(").append(left).append(" more in Folio)\n").toString();
            }
            sb.append(one);
        }
        return sb.toString();
    }

    /** Picked words as something to search for: one line, without the comma or quote mark that was picked along. */
    static String findable(String s) {
        String t = TextIndex.normalize(s == null ? "" : s).trim().replaceAll("^[\\s\"'\u201c\u201d\u2018\u2019(\\[]+|[\\s\"'\u201c\u201d\u2018\u2019)\\].,;:!?]+$", "");
        return t.length() > 120 ? t.substring(0, 120) : t;
    }

    /** A text short enough to hand to another app. */
    static String fits(String s) {
        if (s.length() <= MOST_SHARED) return s;
        int cut = Character.isHighSurrogate(s.charAt(MOST_SHARED - 1)) ? MOST_SHARED - 1 : MOST_SHARED;
        return s.substring(0, cut) + "…\n\n(The rest was too long to share.)";
    }

    static void lookUp(Activity a, String text) {
        text = fits(text.trim());
        if (text.isEmpty()) return;
        Intent pi = new Intent(Intent.ACTION_PROCESS_TEXT);
        pi.setType("text/plain");
        pi.putExtra(Intent.EXTRA_PROCESS_TEXT, text);
        pi.putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true);
        if (!a.getPackageManager().queryIntentActivities(pi, 0).isEmpty()) {
            a.startActivity(Intent.createChooser(pi, "Look up “" + (text.length() > 30 ? text.substring(0, 30) + "…" : text) + "”"));
            return;
        }
        try {
            Intent ws = new Intent(Intent.ACTION_WEB_SEARCH);
            ws.putExtra(android.app.SearchManager.QUERY, "define " + text);
            a.startActivity(ws);
        } catch (Exception e) {
            try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://duckduckgo.com/?q=" + Uri.encode("define " + text)))); }
            catch (Exception e2) { Ui.toast(a, "Install a dictionary app to look up words"); }
        }
    }

    static EditText searchField(Activity a, String hint, String text) {
        final EditText et = new EditText(a);
        et.setSingleLine(true);
        et.setHint(hint);
        Ui.fieldGlass(et, false);
        et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        et.setText(text);
        et.setSelection(text.length());
        Ic sic = new Ic(Ic.SEARCH, Ui.TEXT2);
        sic.setBounds(0, 0, Ui.dp(18), Ui.dp(18));
        et.setCompoundDrawables(sic, null, null, null);
        et.setCompoundDrawablePadding(Ui.dp(10));
        return et;
    }

    /** One search result: where it is, and the words around it. */
    static View hitRow(Activity a, View cv, TextIndex.Hit hit, String title, boolean chosen) {
        LinearLayout row = cv instanceof LinearLayout ? (LinearLayout) cv : null;
        if (row == null) {
            row = new LinearLayout(a);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(Ui.dp(24), Ui.dp(11), Ui.dp(22), Ui.dp(11));
            TextView in = Ui.kicker(a, "", false);
            in.setSingleLine(true);
            in.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(in);
            TextView sn = Ui.text(a, "", 14.5f, Ui.TEXT2, Ui.REG);
            sn.setMaxLines(5);
            sn.setEllipsize(TextUtils.TruncateAt.END);
            sn.setLineSpacing(Ui.dp(2), 1f);
            sn.setPadding(0, Ui.dp(4), 0, 0);
            row.addView(sn);
        }
        ((TextView) row.getChildAt(0)).setText(title);
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        sb.append(hit.before);
        int at = sb.length();
        sb.append(hit.match);
        sb.setSpan(new android.text.style.ForegroundColorSpan(Ui.TEXT), at, sb.length(), 0);
        sb.setSpan(new android.text.style.BackgroundColorSpan(Ui.alpha(Ui.ACCENT, 0x40)), at, sb.length(), 0);
        sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), at, sb.length(), 0);
        sb.append(hit.after);
        ((TextView) row.getChildAt(1)).setText(sb);
        row.setBackground(chosen ? Ui.glass(0, Ui.alpha(Ui.ACCENT, 0x14), 0) : Ui.ripple(null, 0));
        return row;
    }

    /** Back, "3 of 12" (its second child), next and close. */
    static LinearLayout pill(Activity a, final Pill on) {
        final LinearLayout pill = new LinearLayout(a);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(Ui.pagePill());
        pill.setElevation(Ui.dp(10));
        pill.setPadding(Ui.dp(4), Ui.dp(2), Ui.dp(4), Ui.dp(2));
        pill.setClickable(true);     // a tap between its buttons doesn't turn the page behind it
        View prev = Ui.barButton(a, Ic.BACK, Ui.TEXT);
        prev.setContentDescription("Previous match");
        prev.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { on.step(-1); } });
        pill.addView(prev);
        TextView hitText = Ui.text(a, "", 13.5f, Ui.TEXT, Ui.MED);
        hitText.setPadding(Ui.dp(2), 0, Ui.dp(2), 0);
        hitText.setMinHeight(Ui.dp(48));
        hitText.setGravity(Gravity.CENTER);
        hitText.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { on.list(); } });
        pill.addView(hitText);
        View next = Ui.barButton(a, Ic.CHEVRON, Ui.TEXT);
        next.setContentDescription("Next match");
        next.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { on.step(1); } });
        pill.addView(next);
        View x = Ui.barButton(a, Ic.CLOSE, Ui.TEXT2);
        x.setContentDescription("Close search results");
        x.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { on.close(); } });
        pill.addView(x);
        return pill;
    }
}
