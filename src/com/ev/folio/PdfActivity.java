package com.ev.folio;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;

public class PdfActivity extends Activity implements PdfView.Listener, Ui.Floor {
    Store st;
    Store.Book book;
    FrameLayout root;
    PdfView pdf;
    LinearLayout topBar, bottomBar;
    TextView pill, barPage, barTitle;
    SeekBar seek;
    View nightBtn, bookmarkBtn;
    boolean barsShown;
    int count;
    final Handler h = new Handler(Looper.getMainLooper());
    final Runnable hidePill = new Runnable() { public void run() { pill.animate().alpha(0).setDuration(300).start(); } };
    final Runnable saveLater = new Runnable() { public void run() { save(); } };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.init(this);
        Ui.edgeToEdge(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        st = Store.get(this);
        book = st.byId(getIntent().getStringExtra("id"));
        if (book == null) { finish(); return; }
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF070B1A);
        pdf = new PdfView(this, book, this);
        pdf.setNight(st.pdfNight());
        pdf.setWarmth(st.prefs.getInt("warm", 0) / 100f);
        pdf.setCrop(st.prefs.getBoolean("pdf_crop", false));
        ReaderActivity.applyRotation(this, st);
        loadOutline();
        root.addView(pdf, new FrameLayout.LayoutParams(-1, -1));

        pill = Ui.text(this, "", 13, Ui.TEXT, Ui.MED);
        pill.setBackground(Ui.pagePill());
        pill.setPadding(Ui.dp(14), Ui.dp(7), Ui.dp(14), Ui.dp(7));
        pill.setAlpha(0);
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        pl.bottomMargin = Ui.dp(22);
        root.addView(pill, pl);

        // top: a glass back button and the title in a glass pill, like the book reader
        topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout back = new FrameLayout(this);
        back.setBackground(Ui.readerBar());
        ImageView bi = new ImageView(this);
        bi.setImageDrawable(new Ic(Ic.BACK, Ui.TEXT));
        back.addView(bi, new FrameLayout.LayoutParams(Ui.dp(20), Ui.dp(20), Gravity.CENTER));
        back.setContentDescription("Back");
        back.setClickable(true);
        Ui.pressable(back);
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { finish(); } });
        topBar.addView(back, new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(44)));
        topBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView title = barTitle = Ui.heading(this, book.title, 15);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setGravity(Gravity.CENTER);
        title.setPadding(Ui.dp(18), 0, Ui.dp(18), 0);
        title.setBackground(Ui.readerBar());
        title.setMaxWidth(Math.round(getResources().getDisplayMetrics().widthPixels * 0.62f));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, Ui.dp(44));
        tl.leftMargin = Ui.dp(12);
        topBar.addView(title, tl);
        root.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // bottom: one glass dock with the page, the slider and the tools
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.VERTICAL);
        dock.setBackground(Ui.readerBar());
        dock.setElevation(Ui.dp(12));
        dock.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(6));
        barPage = Ui.text(this, "", 14.5f, Ui.TEXT, Ui.SEMI);
        barPage.setPadding(Ui.dp(6), 0, Ui.dp(6), 0);
        dock.addView(barPage);
        seek = new SeekBar(this);
        Ui.styleSlider(seek, null);
        seek.setContentDescription("Page");
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) { pdf.goToPage(p, 0); } }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        dock.addView(seek, new LinearLayout.LayoutParams(-1, Ui.dp(44)));
        View line = new View(this);
        line.setBackgroundColor(Ui.DIVIDER);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(1)));
        ll.topMargin = Ui.dp(2);
        dock.addView(line, ll);
        LinearLayout tools = new LinearLayout(this);
        tools.setPadding(0, Ui.dp(4), 0, 0);
        View list = Ui.barButton(this, Ic.TOC, Ui.TEXT);
        list.setContentDescription("Contents");
        list.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { tocSheet(outline == null || !outline.isEmpty() ? 0 : 1); } });
        bookmarkBtn = Ui.barButton(this, Ic.BOOKMARK, Ui.TEXT);
        bookmarkBtn.setContentDescription("Bookmark");
        bookmarkBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toggleBookmark(); } });
        nightBtn = Ui.barButton(this, Ic.MOON, st.pdfNight() ? Ui.ACCENT : Ui.TEXT);
        nightBtn.setContentDescription("Night pages");
        nightBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            boolean n = !st.pdfNight();
            st.put("pdf_night", n);
            pdf.setNight(n);
            ((ImageView) nightBtn.findViewWithTag("icon")).setImageDrawable(new Ic(Ic.MOON, n ? Ui.ACCENT : Ui.TEXT));
        } });
        View gear = Ui.barButton(this, Ic.GEAR, Ui.TEXT);
        gear.setContentDescription("Settings");
        gear.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { settingsSheet(); } });
        for (View t : new View[]{list, bookmarkBtn, nightBtn, gear}) {
            FrameLayout cell = new FrameLayout(this);
            cell.addView(t, new FrameLayout.LayoutParams(Ui.dp(52), Ui.dp(48), Gravity.CENTER));
            tools.addView(cell, new LinearLayout.LayoutParams(0, Ui.dp(52), 1f));
        }
        dock.addView(tools);
        bottomBar.addView(dock, new LinearLayout.LayoutParams(-1, -2));
        root.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        topBar.setVisibility(View.INVISIBLE);
        bottomBar.setVisibility(View.INVISIBLE);
        setContentView(root);

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                android.graphics.Insets sys = in.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                topBar.setPadding(Ui.dp(20) + sys.left, sys.top + Ui.dp(10), Ui.dp(20) + sys.right, Ui.dp(6));
                bottomBar.setPadding(Ui.dp(20) + sys.left, 0, Ui.dp(20) + sys.right, sys.bottom + Ui.dp(14));
                pdf.setPads(sys.top + Ui.dp(6), sys.bottom + Ui.dp(24));
                return in;
            }
        });
        int page = 0;
        float off = 0;
        try {
            if (book.pos != null && book.pos.contains(":")) {
                String[] a = book.pos.split(":");
                page = Integer.parseInt(a[0]);
                off = Float.parseFloat(a[1]);
            }
        } catch (Exception ignored) {}
        pdf.goToPage(page, off);
        hideSystemBars();
    }

    /** What the bottom of the page is taken up by, so messages stay clear of the dock. */
    @Override public int floor() { return barsShown && bottomBar != null ? bottomBar.getHeight() : 0; }

    @Override public void onConfigurationChanged(android.content.res.Configuration cf) {
        super.onConfigurationChanged(cf);
        if (barTitle != null) barTitle.setMaxWidth(Math.round(getResources().getDisplayMetrics().widthPixels * 0.62f));
        if (root != null) root.requestApplyInsets();
    }

    @Override public void onBackPressed() { if (!Sheet.dismissCurrent()) super.onBackPressed(); }

    void hideSystemBars() {
        WindowInsetsController ic = Ui.insets(this);
        if (ic == null) return;
        ic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        ic.hide(WindowInsets.Type.systemBars());
    }

    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f && !barsShown) hideSystemBars(); }

    @Override public void onReady(int n) {
        book.opened = System.currentTimeMillis();       // it did open: it is now the one to continue reading
        st.save();
        count = n;
        seek.setMax(Math.max(0, n - 1));
        onPage(pdf.currentPage(), n);
    }

    @Override public void onPage(int page, int n) {
        String s = (page + 1) + " / " + n;
        pill.setText(s);
        barPage.setText("Page " + (page + 1) + " of " + n + "   ·   " + Math.round(pdf.progress() * 100) + "%");
        seek.setProgress(page);
        updateBookmarkIcon();
        if (!barsShown) {
            pill.animate().cancel();
            pill.setAlpha(1);
            h.removeCallbacks(hidePill);
            h.postDelayed(hidePill, 1300);
        }
        h.removeCallbacks(saveLater);
        h.postDelayed(saveLater, 1500);
    }

    @Override public void onTap() {
        barsShown = !barsShown;
        WindowInsetsController ic = Ui.insets(this);
        if (barsShown) {
            if (ic != null) ic.show(WindowInsets.Type.systemBars());
            pill.setAlpha(0);
            reveal(topBar, -1); reveal(bottomBar, 1);
            onPage(pdf.currentPage(), count);
        } else {
            hideSystemBars();
            conceal(topBar, -1); conceal(bottomBar, 1);
        }
    }

    @Override public void onError(boolean locked) {
        if (isFinishing() || isDestroyed()) return;
        // the system's own message: one drawn in this screen would close with it
        Ui.toast(getApplicationContext(), locked ? "This PDF needs a password, which Folio can't ask for"
                : book.linked() ? "Couldn't open this PDF — it may have been moved or deleted" : "Couldn't open this PDF — it may be damaged");
        finish();
    }

    void reveal(View v, int dir) {
        v.setVisibility(View.VISIBLE);
        v.setAlpha(0);
        v.setTranslationY(dir * Ui.dp(24));
        v.animate().alpha(1).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).withEndAction(null).start();
    }

    void conceal(final View v, int dir) {
        v.animate().alpha(0).translationY(dir * Ui.dp(24)).setDuration(Ui.SLIDE / 2 + 100).setInterpolator(Ui.floaty())
                .withEndAction(new Runnable() { public void run() { v.setVisibility(View.INVISIBLE); } }).start();
    }

    void save() {
        if (book == null || pdf == null || count == 0) return;
        book.pos = pdf.currentPage() + ":" + pdf.pageOffset();
        book.where = "Page " + (pdf.currentPage() + 1) + " of " + count;
        book.progress = pdf.progress();
        book.opened = System.currentTimeMillis();
        // reaching the end of the last page finishes a PDF, as the last page of a book does
        if (!book.finished && count > 1 && book.progress >= 0.999f) {
            book.finished = true;
            Ui.toast(this, "Finished — nice.");
        }
        st.save();
    }

    @Override protected void onPause() { super.onPause(); h.removeCallbacks(saveLater); save(); }

    @Override protected void onDestroy() { super.onDestroy(); if (pdf != null) pdf.close(); }

    void turn(int dir) {
        pdf.scroller.forceFinished(true);
        pdf.scroller.startScroll((int) pdf.sx, (int) pdf.sy, 0, (int) (pdf.getHeight() * 0.85f) * dir, 260);
        pdf.postInvalidateOnAnimation();
    }

    /** Page Up, Page Down, Space and the arrows of a keyboard or a page turner. While the bars are up, the arrows move between buttons. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int t = ReaderActivity.turnKey(e.getKeyCode(), e);
        if (t != 0 && !barsShown && Sheet.current == null && count > 0) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) turn(t);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (st.volumeKeys() && Sheet.current == null && count > 0 && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP)) {
            turn(code == KeyEvent.KEYCODE_VOLUME_DOWN ? 1 : -1);
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        if (st.volumeKeys() && Sheet.current == null && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP)) return true;
        return super.onKeyUp(code, e);
    }

    // ---- bookmarks (by page) ----
    Store.Bookmark bookmarkAt(int page) {
        for (Store.Bookmark b : book.bookmarks) if (b.pos.startsWith(page + ":")) return b;
        return null;
    }

    void updateBookmarkIcon() {
        boolean on = bookmarkAt(pdf.currentPage()) != null;
        ((ImageView) bookmarkBtn.findViewWithTag("icon")).setImageDrawable(new Ic(on ? Ic.BOOKMARK_ON : Ic.BOOKMARK, on ? Ui.ACCENT : Ui.TEXT));
    }

    void toggleBookmark() {
        int p = pdf.currentPage();
        Store.Bookmark b = bookmarkAt(p);
        if (b != null) { book.bookmarks.remove(b); Ui.toast(this, "Bookmark removed"); }
        else {
            b = new Store.Bookmark();
            b.pos = p + ":0";
            b.label = "Page " + (p + 1);
            b.progress = count == 0 ? 0 : p / (float) count;
            b.time = System.currentTimeMillis();
            book.bookmarks.add(b);
            Collections.sort(book.bookmarks, new Comparator<Store.Bookmark>() {
                public int compare(Store.Bookmark x, Store.Bookmark y) { return Float.compare(x.progress, y.progress); }
            });
            Ui.toast(this, "Bookmarked page " + (p + 1));
        }
        st.save();
        updateBookmarkIcon();
    }

    List<PdfOutline.Item> outline;

    void loadOutline() {
        new Thread(new Runnable() { public void run() {
            List<PdfOutline.Item> items = new ArrayList<>();
            try (Docs.Handle hd = Docs.file(PdfActivity.this, book)) { items = PdfOutline.read(hd.file); }
            catch (Exception ignored) {}
            final List<PdfOutline.Item> fi = items;
            h.post(new Runnable() { public void run() {
                outline = fi;
                // the sheet is open and waiting for it
                if (waiting != null && Sheet.current == waiting && !waiting.closing) { Sheet.nextInPlace = true; tocSheet(0); }
            } });
        } }, "folio-outline").start();
    }

    /** The contents sheet opened before the outline was read, and the tab the sheet is switching from. */
    Sheet waiting;
    int tocFrom = -1;

    /** Contents (the PDF's own outline) and bookmarks. */
    void tocSheet(final int tab) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        // the same switch as in a book: it swaps the sheet in place and the underline slides to the new tab
        final Ui.Seg seg = new Ui.Seg(this);
        String[] names = {"Contents", "Bookmarks" + (book.bookmarks.isEmpty() ? "" : " " + book.bookmarks.size())};
        for (int i = 0; i < 2; i++) {
            final int k = i;
            seg.add(names[i]).setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                if (k == tab) return;
                tocFrom = tab;
                Sheet.nextInPlace = true;
                tocSheet(k);
            } });
        }
        final int from = tocFrom;
        tocFrom = -1;
        seg.choose(from >= 0 ? from : tab, false);
        if (from >= 0 && from != tab) seg.post(new Runnable() { public void run() { seg.choose(tab, true); } });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.setMargins(Ui.dp(20), Ui.dp(2), Ui.dp(20), Ui.dp(10));
        c.addView(seg, tlp);
        if (tab == 0) {
            final List<PdfOutline.Item> items = outline == null ? new ArrayList<PdfOutline.Item>() : outline;
            if (items.isEmpty()) {
                TextView t = Ui.text(this, outline == null ? "Reading the table of contents…" : "This PDF has no table of contents", 14.5f, Ui.TEXT2, Ui.REG);
                t.setGravity(Gravity.CENTER);
                t.setPadding(Ui.dp(32), Ui.dp(20), Ui.dp(32), Ui.dp(36));
                c.addView(t);
            } else {
                int cur = -1;
                int pg = pdf.currentPage();
                for (int i = 0; i < items.size(); i++) if (items.get(i).page >= 0 && items.get(i).page <= pg) cur = i;
                final int current = cur;
                ListView lv = new ListView(this);
                lv.setDivider(null);
                lv.setSelector(new android.graphics.drawable.ColorDrawable(0));
                lv.setVerticalScrollBarEnabled(false);
                lv.setAdapter(new BaseAdapter() {
                    public int getCount() { return items.size(); }
                    public Object getItem(int p) { return items.get(p); }
                    public long getItemId(int p) { return p; }
                    public View getView(int p, View cv, ViewGroup parent) {
                        PdfOutline.Item it = items.get(p);
                        LinearLayout row = new LinearLayout(PdfActivity.this);
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        int d = Math.min(it.depth, 4);
                        row.setPadding(Ui.dp(24 + 16 * d), Ui.dp(12), Ui.dp(22), Ui.dp(12));
                        boolean on = p == current;
                        TextView t = Ui.text(PdfActivity.this, it.title, 15.5f, on ? Ui.ACCENT : d == 0 ? Ui.TEXT : Ui.TEXT2, on || d == 0 ? Ui.MED : Ui.REG);
                        t.setMaxLines(2);
                        t.setEllipsize(TextUtils.TruncateAt.END);
                        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
                        if (it.page >= 0) {
                            TextView n = Ui.text(PdfActivity.this, String.valueOf(it.page + 1), 13.5f, Ui.TEXT3, Ui.REG);
                            n.setPadding(Ui.dp(12), 0, 0, 0);
                            row.addView(n);
                        }
                        row.setBackground(on ? Ui.glass(0, Ui.alpha(Ui.ACCENT, 0x14), 0) : Ui.ripple(null, 0));
                        return row;
                    }
                });
                lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                    public void onItemClick(AdapterView<?> a, View v, int p, long id) {
                        // a heading over a group often has no page of its own: go to the first entry under it that does
                        int k = p;
                        while (k < items.size() && items.get(k).page < 0) k++;
                        Sheet.dismissCurrent();
                        if (k < items.size()) pdf.goToPage(items.get(k).page, 0);
                        else Ui.toast(PdfActivity.this, "This entry doesn't lead to a page");
                    }
                });
                if (current > 2) lv.setSelectionFromTop(current, Ui.dp(80));
                c.addView(lv, new LinearLayout.LayoutParams(-1, -2));
            }
        } else if (book.bookmarks.isEmpty()) {
            TextView t = Ui.text(this, "Tap the bookmark icon to save a page", 14.5f, Ui.TEXT2, Ui.REG);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(32), Ui.dp(20), Ui.dp(32), Ui.dp(36));
            c.addView(t);
        } else {
            ScrollView sv = new ScrollView(this);
            LinearLayout inner = new LinearLayout(this);
            inner.setOrientation(LinearLayout.VERTICAL);
            for (final Store.Bookmark b : new ArrayList<>(book.bookmarks)) {
                inner.addView(Sheet.row(this, Ic.BOOKMARK_ON, b.label, Ui.TEXT, new View.OnClickListener() {
                    public void onClick(View v) {
                        Sheet.dismissCurrent();
                        try { pdf.goToPage(Integer.parseInt(b.pos.split(":")[0]), 0); } catch (Exception ignored) {}
                    }
                }));
            }
            sv.addView(inner);
            c.addView(sv);
        }
        Sheet s = Sheet.show(this, root, c, pdf);
        waiting = tab == 0 && outline == null ? s : null;
    }

    void settingsSheet() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Sheet.title(this, "PDF settings"));
        c.addView(Sheet.toggleRow(this, "Night mode", "Dark pages with light text", st.pdfNight(), new Sheet.OnToggle() { public void toggled(boolean on) {
            st.put("pdf_night", on);
            pdf.setNight(on);
            ((ImageView) nightBtn.findViewWithTag("icon")).setImageDrawable(new Ic(Ic.MOON, on ? Ui.ACCENT : Ui.TEXT));
        } }));
        c.addView(Sheet.toggleRow(this, "Auto-crop margins", "Trims white borders so the text is bigger", st.prefs.getBoolean("pdf_crop", false), new Sheet.OnToggle() { public void toggled(boolean on) {
            st.put("pdf_crop", on);
            pdf.setCrop(on);
        } }));
        c.addView(Sheet.label(this, "Warm tint"));
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-1, -2);
        wl.setMargins(Ui.dp(20), Ui.dp(4), Ui.dp(20), 0);
        c.addView(Sheet.warmth(this, st.prefs.getInt("warm", 0), new Sheet.Warm() { public void set(int v) {
            st.put("warm", v);
            pdf.setWarmth(v / 100f);
        } }), wl);
        c.addView(Sheet.label(this, "Rotation"));
        String[] rot = {"Auto", "Portrait", "Landscape"};
        int cur = st.prefs.getInt("rotation", 0);
        for (int i = 0; i < 3; i++) {
            final int k = i;
            c.addView(Sheet.choice(this, rot[i], null, cur == i, new View.OnClickListener() { public void onClick(View v) {
                st.put("rotation", k);
                ReaderActivity.applyRotation(PdfActivity.this, st);
                Sheet.dismissCurrent();
            } }));
        }
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        Sheet.show(this, root, sv, null).lightScrim();
    }
}
