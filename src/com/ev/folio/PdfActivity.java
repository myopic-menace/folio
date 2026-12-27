package com.ev.folio;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Build;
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
    Awake awake;
    /** Reads the PDF's words; null on a phone that can't (before Android 15), where search and picking words aren't offered. */
    PdfText words;
    final Runnable hidePill = new Runnable() { public void run() { pill.animate().alpha(0).setDuration(300).start(); } };
    /** Not once the book is being left: that saved the place already, and it may be open again by now. */
    final Runnable saveLater = new Runnable() { public void run() { if (!isFinishing() && !isDestroyed() && keepPos()) st.savePlace(book); } };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.init(this);
        Ui.edgeToEdge(this);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        st = Store.get(this);
        awake = new Awake(this, st);
        book = st.byId(getIntent().getStringExtra("id"));
        if (book == null) { finish(); return; }
        pace = new Pace(st.prefs.getString("pace_" + book.id, ""));
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF070B1A);
        pdf = new PdfView(this, book, this);
        if (PdfText.available()) {
            pdf.text = words = new PdfText(this, book);
            pdf.selMoved = new Runnable() { public void run() { if (mode != null) mode.invalidateContentRect(); } };
        }
        pdf.setNight(st.pdfNight());
        pdf.setWarmth(st.prefs.getInt("warm", 0) / 100f);
        pdf.setCrop(st.prefs.getBoolean("pdf_crop", false));
        ReaderActivity.applyRotation(this, st);
        way = new WayBack(this, st, new WayBack.To() { public void back(String pos) {
            String[] a = pos.split(":");
            pdf.goToPage(Integer.parseInt(a[0]), Float.parseFloat(a[1]));
        } });
        loadOutline();
        readNumbers();
        root.addView(pdf, new FrameLayout.LayoutParams(-1, -1));

        pill = Ui.text(this, "", 13, Ui.TEXT, Ui.MED);
        pill.setBackground(Ui.pagePill());
        pill.setPadding(Ui.dp(14), Ui.dp(7), Ui.dp(14), Ui.dp(7));
        pill.setMaxLines(1);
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
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { if ((jumps == null || !jumps.back()) && (way == null || !way.back())) finish(); } });
        topBar.addView(back, new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(44)));
        topBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView title = barTitle = Ui.heading(this, book.title, 15);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setGravity(Gravity.CENTER);
        title.setPadding(Ui.dp(18), 0, Ui.dp(18), 0);
        title.setBackground(Ui.readerBar());
        title.setMaxWidth(Ui.titleBetween(this));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, Ui.dp(44));
        tl.leftMargin = Ui.dp(12);
        topBar.addView(title, tl);
        topBar.addView(Ui.roundTool(this, Ic.TEXT, "Read as text", new View.OnClickListener() { public void onClick(View v) { asText(); } }));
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
        GoPage.button(barPage, new Runnable() { public void run() { if (count > 0) GoPage.sheet(PdfActivity.this, root, pdf, numbers(), toPage); } });
        dock.addView(barPage);
        GoPage.tall(barPage, dock);
        seek = new SeekBar(this);
        Ui.styleSlider(seek, null);
        seek.setContentDescription("Page");
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) { pdf.goToPage(p, 0); } }
            public void onStartTrackingTouch(SeekBar s) { jumped(); }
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
        View find = null;
        if (words != null) {
            find = Ui.barButton(this, Ic.SEARCH, Ui.TEXT);
            find.setContentDescription("Search");
            find.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { searchSheet(); } });
        }
        View gear = Ui.barButton(this, Ic.GEAR, Ui.TEXT);
        gear.setContentDescription("Settings");
        gear.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { settingsSheet(); } });
        for (View t : new View[]{list, find, bookmarkBtn, nightBtn, gear}) {
            if (t == null) continue;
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
                sysTop = sys.top;
                sysBottom = sys.bottom;
                placeHitPill();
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
        try {
            String[] z = st.prefs.getString("pview_" + book.id, "").split(":");
            if (z.length == 2) pdf.startAt(Float.parseFloat(z[0]), Float.parseFloat(z[1]));
        } catch (Exception ignored) {}
        pdf.goToPage(page, off);
        hideSystemBars();
    }

    /** What the bottom of the page is taken up by, so messages stay clear of the dock. */
    @Override public int floor() {
        int dock = barsShown && bottomBar != null ? bottomBar.getHeight() : 0;
        return hitPill != null && hitLow ? dock + Ui.dp(72) : dock;
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration cf) {
        super.onConfigurationChanged(cf);
        if (barTitle != null) barTitle.setMaxWidth(Ui.titleBetween(this));
        if (root != null) root.requestApplyInsets();
    }

    @Override public void onBackPressed() {
        if (Sheet.dismissCurrent()) return;
        if (pdf != null && pdf.sel != null) { pdf.clearSelection(); return; }
        if (jumps != null && jumps.back()) return;
        if (way != null && way.back()) return;
        super.onBackPressed();
    }

    /** The same place in the same PDF, as text in the book reader. It opens that way from then on. */
    void asText() {
        if (count == 0) return;
        save();
        FlowBook.set(st, book, true);
        st.put("flow_told", 9);
        startActivity(new android.content.Intent(this, ReaderActivity.class).putExtra("id", book.id));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    /** Twice, on pages too wide for their print to be read easily: there is another way to read this. */
    void tellAsText() {
        final int told = st.prefs.getInt("flow_told", 0);
        if (told >= 2 || !st.prefs.contains("tap_told") && told == 0 && st.books.size() < 2) return;
        h.postDelayed(new Runnable() { public void run() {
            if (isFinishing() || isDestroyed() || barsShown || pdf.zoom > 1.02f || Sheet.current != null) return;
            st.put("flow_told", told + 1);
            Ui.toast(PdfActivity.this, "Small print? Tap the page, then Aa at the top, to read it as text");
        } }, 1600);
    }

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
        findMoved();
        tellAsText();
        seek.setMax(Math.max(0, n - 1));
        onPage(pdf.currentPage(), n);
    }

    @Override public void onPage(int page, int n) {
        way.at(page, 3);
        askLinks(page);
        if (Sheet.current != null) pace.stop();
        else pace.at(page, 1, android.os.SystemClock.elapsedRealtime());
        int mins = pace.minutes(n - page - pdf.pageOffset());
        pill.setText(numbers().at(page) == null ? (page + 1) + " / " + n : numbers().at(page) + "  (" + (page + 1) + " / " + n + ")");
        barPage.setText(GoPage.name(this, numbers(), page) + "   ·   " + Ui.pct(pdf.progress()) + "%" + (mins > 0 && page < n - 1 ? "   ·   " + Pace.say(mins) + " left" : ""));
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
        placeHitPill();
    }

    @Override public void onError(boolean locked) {
        if (isFinishing() || isDestroyed()) return;
        // the system's own message: one drawn in this screen would close with it
        if (locked && PdfPass.canAsk()) {
            PdfPass.ask(this, root, book, new Runnable() { public void run() { recreate(); } }, new Runnable() { public void run() { finish(); } });
            return;
        }
        Ui.toast(getApplicationContext(), locked ? "This PDF needs a password, which this version of Android can't take"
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
        if (keepPos()) st.save();
        if (book == null || pdf == null || count == 0) return;
        String now = pdf.zoom > 1.02f ? pdf.zoom + ":" + pdf.sx / Math.max(1, pdf.getWidth() * pdf.zoom) : "";
        if (!now.equals(st.prefs.getString("pview_" + book.id, ""))) st.put("pview_" + book.id, now);
    }

    /** Puts where you are into the book; saving it is up to the caller. */
    boolean keepPos() {
        if (book == null || pdf == null || count == 0) return false;
        book.pos = pdf.currentPage() + ":" + pdf.pageOffset();
        book.where = numbers().place(pdf.currentPage());
        book.progress = pdf.progress();
        book.opened = System.currentTimeMillis();
        // reading to the end of the last page finishes a PDF, as the last page of a book does; a search result there doesn't
        if (!book.finished && pdf.byHand && count > 1 && book.progress >= 0.999f) {
            book.finished = true;
            Ui.toast(this, "Finished — nice.");
        }
        return true;
    }

    @Override public void onUserInteraction() { super.onUserInteraction(); if (awake != null) awake.touched(); }

    @Override protected void onResume() { super.onResume(); if (awake != null) awake.touched(); }

    @Override protected void onPause() { super.onPause(); if (awake != null) awake.pause(); h.removeCallbacks(saveLater); save(); keepPace(); }
    void keepPace() { if (pace.seen > 0) st.prefs.edit().putString("pace_" + book.id, pace.keep()).apply(); pace.stop(); }

    @Override protected void onDestroy() {
        super.onDestroy();
        searchSeq++;
        if (words != null) words.close();
        reader.execute(new Runnable() { public void run() {
            try { if (links != null) links.close(); } catch (java.io.IOException ignored) {}
            if (linksFile != null) linksFile.close();
        } });
        reader.shutdown();
        if (pdf != null) pdf.close();
    }

    int turnTo = -1;

    void turn(int dir) {
        pdf.byHand = true;
        // pressed again while the page still moves: on from where that turn ends, not from halfway
        int from = !pdf.scroller.isFinished() && pdf.scroller.getFinalY() == turnTo ? turnTo : (int) pdf.sy;
        turnTo = (int) Math.max(0, Math.min(pdf.maxY(), from + (int) (pdf.getHeight() * 0.85f) * dir));
        pdf.scroller.forceFinished(true);
        pdf.scroller.startScroll((int) pdf.sx, (int) pdf.sy, 0, turnTo - (int) pdf.sy, 260);
        pdf.postInvalidateOnAnimation();
    }

    /** Page Up, Page Down, Space and the arrows of a keyboard or a page turner. While the bars are up, the arrows move between buttons. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int t = ReaderActivity.turnKey(e.getKeyCode(), e);
        if (t != 0 && !barsShown && Sheet.current == null && count > 0) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && !ReaderActivity.held(e)) { onUserInteraction(); turn(t); }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (st.volumeKeys() && Sheet.current == null && count > 0 && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP)) {
            if (!ReaderActivity.held(e)) turn(code == KeyEvent.KEYCODE_VOLUME_DOWN ? 1 : -1);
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
            Ui.toast(this, "Bookmarked page " + numbers().name(p).substring(5));
        }
        st.save();
        updateBookmarkIcon();
    }

    List<PdfOutline.Item> outline;

    /** Reads the outline and the links from the file itself, one thing at a time, for as long as the PDF is open. */
    final java.util.concurrent.ExecutorService reader = java.util.concurrent.Executors.newSingleThreadExecutor();
    Docs.Handle linksFile;
    PdfLinks links;
    final Set<Integer> linksAsked = new HashSet<>();

    void loadOutline() {
        reader.execute(new Runnable() { public void run() {
            List<PdfOutline.Item> items = new ArrayList<>();
            try {
                linksFile = Docs.file(PdfActivity.this, book);
                links = new PdfLinks(linksFile.file, PdfPass.of(PdfActivity.this, book));
                items = links.outline();
            } catch (Exception ignored) {}
            final List<PdfOutline.Item> fi = items;
            h.post(new Runnable() { public void run() {
                outline = fi;
                // the sheet is open and waiting for it
                if (waiting != null && Sheet.current == waiting && !waiting.closing) { Sheet.nextInPlace = true; tocSheet(0); }
            } });
        } });
    }

    /** Has the links ready of the pages on the screen and next to it, so that a tap knows at once whether it is on one. */
    void askLinks(int page) {
        for (int k = Math.max(0, page - 2); k < count && k <= page + 4; k++) {
            if (reader.isShutdown() || !linksAsked.add(k)) continue;
            final int i = k;
            reader.execute(new Runnable() { public void run() {
                if (links == null) return;
                if (links.locked) {
                    if (words != null) words.links(i, new PdfText.Got<List<PdfLinks.Link>>() { public void got(List<PdfLinks.Link> l) { pdf.links.put(i, l); } });
                    return;
                }
                final List<PdfLinks.Link> l = links.on(i);
                if (!l.isEmpty()) h.post(new Runnable() { public void run() { pdf.links.put(i, l); } });
            } });
        }
    }

    WayBack way;
    JumpBar jumps;

    /** Call before a jump to somewhere else in the PDF. */
    void jumped() {
        pace.stop();
        if (count == 0) return;
        if (jumps == null) jumps = new JumpBar(this, root);
        jumps.left(pdf.currentPage() + ":" + pdf.pageOffset(), "You were on page " + numbers().name(pdf.currentPage()).substring(5), new JumpBar.To() { public void back(String pos) {
            String[] a = pos.split(":");
            pdf.goToPage(Integer.parseInt(a[0]), Float.parseFloat(a[1]));
        } });
    }

    /** How long the rest takes, in pages. */
    Pace pace = new Pace("");

    @Override public void onLink(PdfLinks.Link l) {
        if (l.url != null) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(l.url))); }
            catch (Exception e) { Ui.toast(this, "No app here can open this link"); }
            return;
        }
        if (jumps != null) jumps.hide();        // Back first returns from the link
        way.leave(pdf.currentPage() + ":" + pdf.pageOffset(), "page " + numbers().name(pdf.currentPage()).substring(5));
        pdf.goToPlace(l.page, l.y, sysTop + Ui.dp(barsShown ? 10 + 44 + 16 : 16));
    }

    /** The contents sheet opened before the outline was read, and the tab the sheet is switching from. */
    Sheet waiting;
    int tocFrom = -1;

    /** The numbers printed on the pages: the plain count until they have been read. */
    PdfNumbers numbers;
    PdfNumbers numbers() { return numbers != null && numbers.count == count ? numbers : new PdfNumbers(null, count); }

    static int pageOf(Store.Bookmark b) { try { return Integer.parseInt(b.pos.split(":")[0]); } catch (Exception e) { return 0; } }

    final GoPage.To toPage = new GoPage.To() { public void page(int p) {
        Sheet.dismissCurrent();
        jumped();
        pdf.goToPage(p, 0);
    } };

    /** Behind the contents, which a reader may be waiting for: a couple of dozen pages are looked at. */
    void readNumbers() {
        reader.execute(new Runnable() { public void run() {
            if (links == null || links.locked) return;
            final PdfNumbers n = PdfNumbers.of(new PdfInk(links));
            if (n.printed == null) return;
            h.post(new Runnable() { public void run() {
                if (isFinishing() || isDestroyed()) return;
                numbers = n;
                if (count > 0) onPage(pdf.currentPage(), count);
            } });
        } });
    }

    /** Contents (the PDF's own outline), bookmarks and highlights. */
    void tocSheet(final int tab) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        // the same switch as in a book: it swaps the sheet in place and the underline slides to the new tab
        final Ui.Seg seg = new Ui.Seg(this);
        String[] names = {"Contents", "Bookmarks" + (book.bookmarks.isEmpty() ? "" : " " + book.bookmarks.size()),
                "Highlights" + (book.highlights.isEmpty() ? "" : " " + book.highlights.size())};
        // where words can't be picked there is nothing to highlight, but highlights from a backup still show
        for (int i = 0; i < (words != null || !book.highlights.isEmpty() ? 3 : 2); i++) {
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
                            TextView n = Ui.text(PdfActivity.this, numbers().brief(it.page), 13.5f, Ui.TEXT3, Ui.REG);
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
                        if (k < items.size()) { jumped(); pdf.goToPage(items.get(k).page, 0); }
                        else Ui.toast(PdfActivity.this, "This entry doesn't lead to a page");
                    }
                });
                if (current > 2) lv.setSelectionFromTop(current, Ui.dp(80));
                c.addView(lv, new LinearLayout.LayoutParams(-1, -2));
            }
        } else if (tab == 2) {
            if (book.highlights.isEmpty()) {
                TextView t = Ui.text(this, "Press and hold on a word, then tap Highlight or Note", 14.5f, Ui.TEXT2, Ui.REG);
                t.setGravity(Gravity.CENTER);
                t.setPadding(Ui.dp(32), Ui.dp(20), Ui.dp(32), Ui.dp(36));
                c.addView(t);
            } else {
                ListView lv = new ListView(this);
                lv.setDivider(null);
                lv.setSelector(new android.graphics.drawable.ColorDrawable(0));
                lv.setVerticalScrollBarEnabled(false);
                Marks.list(this, lv, book, new Marks.Row() {
                    public String where(Store.Highlight hl) { return numbers().name(hl.page()); }
                    public void go(Store.Highlight hl) { jumped(); pdf.show(hl.page(), hl.boxes(), sysTop + Ui.dp(76)); }
                    public void open(final Store.Highlight hl) { h.postDelayed(new Runnable() { public void run() { highlightSheet(hl, false); } }, 260); }
                });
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
                LinearLayout line = new LinearLayout(this);
                line.setGravity(Gravity.CENTER_VERTICAL);
                line.setPadding(0, 0, Ui.dp(10), 0);
                line.addView(Sheet.row(this, Ic.BOOKMARK_ON, numbers().name(pageOf(b)), Ui.TEXT, new View.OnClickListener() {
                    public void onClick(View v) {
                        Sheet.dismissCurrent();
                        try { jumped(); pdf.goToPage(Integer.parseInt(b.pos.split(":")[0]), 0); } catch (Exception ignored) {}
                    }
                }), new LinearLayout.LayoutParams(0, -2, 1f));
                View del = Ui.barButton(this, Ic.CLOSE, Ui.TEXT3);
                del.setContentDescription("Remove bookmark");
                del.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                    book.bookmarks.remove(b);
                    st.save();
                    updateBookmarkIcon();
                    Sheet.nextInPlace = true;
                    tocSheet(1);
                } });
                line.addView(del);
                inner.addView(line);
            }
            sv.addView(inner);
            c.addView(sv);
        }
        Sheet s = Sheet.show(this, root, c, pdf);
        waiting = tab == 0 && outline == null ? s : null;
    }

    // ---------------- picking words and highlights ----------------
    ActionMode mode;
    Object selBack;

    @Override public void onHighlight(Store.Highlight hl) { highlightSheet(hl, false); }

    @Override public void onNoWords(final int page) {
        words.hasText(page, new PdfText.Got<Boolean>() { public void got(Boolean any) {
            if (!any && !isFinishing()) Ui.toast(PdfActivity.this, "This page is a picture, so its words can't be picked");
        } });
    }

    @Override public void onSelect(PdfText.Sel s, boolean moving) {
        if (Build.VERSION.SDK_INT >= 33) {
            if (s != null && selBack == null) {
                android.window.OnBackInvokedCallback cb = new android.window.OnBackInvokedCallback() { public void onBackInvoked() { pdf.clearSelection(); } };
                selBack = cb;
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb);
            } else if (s == null && selBack != null) {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) selBack);
                selBack = null;
            }
        }
        // the menu is out of the way while a finger is on the text
        if (s == null || moving) closeMenu();
        else if (mode == null) mode = pdf.startActionMode(new SelMenu(), ActionMode.TYPE_FLOATING);
        else mode.invalidateContentRect();
    }

    void closeMenu() {
        if (mode == null) return;
        ActionMode m = mode;
        mode = null;        // so that its end doesn't let go of the words
        m.finish();
    }

    static final int M_HL = 1, M_NOTE = 2, M_COPY = 3, M_LOOK = 4, M_SHARE = 5, M_FIND = 6;

    /** The menu beside picked words: a book's, with the same names in the same order. */
    class SelMenu extends ActionMode.Callback2 {
        @Override public boolean onCreateActionMode(ActionMode m, Menu menu) {
            menu.add(Menu.NONE, M_HL, 0, "Highlight");
            menu.add(Menu.NONE, M_NOTE, 1, "Note");
            menu.add(Menu.NONE, M_LOOK, 2, "Look up");
            menu.add(Menu.NONE, M_FIND, 3, "Find in PDF");
            menu.add(Menu.NONE, M_COPY, 4, "Copy");
            menu.add(Menu.NONE, M_SHARE, 5, "Share");
            return true;
        }
        @Override public boolean onPrepareActionMode(ActionMode m, Menu menu) { return false; }
        @Override public boolean onActionItemClicked(ActionMode m, MenuItem item) { chosen(item.getItemId()); return true; }
        @Override public void onDestroyActionMode(ActionMode m) { if (mode == m) { mode = null; pdf.clearSelection(); } }
        @Override public void onGetContentRect(ActionMode m, View v, Rect out) { pdf.selectionBounds(out); }
    }

    void chosen(int what) {
        PdfText.Sel s = pdf.sel;
        pdf.clearSelection();
        if (s == null) return;
        switch (what) {
            case M_HL: addHighlight(s); break;
            case M_NOTE: highlightSheet(addHighlight(s), true); break;
            case M_LOOK: Marks.lookUp(this, s.text); break;
            case M_FIND: searchSheet(Marks.findable(s.text)); break;
            case M_COPY:
                ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("Text", s.text));
                if (Build.VERSION.SDK_INT < 33) Ui.toast(this, "Copied");
                break;
            case M_SHARE:
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Marks.fits(s.text)), "Share text"));
                break;
            default:
        }
    }

    Store.Highlight addHighlight(PdfText.Sel s) {
        float[] at = PdfWords.even(s.rects);
        for (Store.Highlight x : book.highlights) if (x.sec == s.page && Arrays.equals(x.rects, at)) return x;      // marked already
        Store.Highlight hl = new Store.Highlight();
        hl.id = "h" + Long.toString(System.currentTimeMillis(), 36);
        hl.sec = s.page;
        hl.text = s.text.length() > 1200 ? s.text.substring(0, 1200) + "…" : s.text;
        hl.raw = s.raw.length() > 1200 ? s.raw.substring(0, 1200) : s.raw;
        hl.rects = PdfWords.even(s.rects);
        hl.fileSize = book.size;
        hl.color = Marks.color(st);
        hl.time = System.currentTimeMillis();
        hl.progress = count == 0 ? 0 : s.page / (float) count;
        // a guess from how far down the page it is, until the exact place is known a moment later
        hl.start = Math.round(hl.rects[1] * 4);
        hl.end = hl.start + hl.raw.length();
        book.highlights.add(hl);
        sortHighlights();
        st.save();
        pdf.invalidate();
        pdf.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        words.place(s, hl, new PdfText.Got<Store.Highlight>() { public void got(Store.Highlight x) { sortHighlights(); st.save(); } });
        return hl;
    }

    void sortHighlights() {
        Collections.sort(book.highlights, new Comparator<Store.Highlight>() {
            public int compare(Store.Highlight a, Store.Highlight b) { return a.sec != b.sec ? Integer.compare(a.sec, b.sec) : Integer.compare(a.start, b.start); }
        });
    }

    void highlightSheet(Store.Highlight hl, boolean focusNote) {
        Marks.sheet(this, root, book, hl, focusNote, new Marks.Changed() {
            public void changed() { pdf.invalidate(); }
            public void removed() { pdf.invalidate(); }
        });
    }

    /** Highlights made before the file was replaced by another version of it are looked up by their words. */
    void findMoved() {
        for (Store.Highlight hl : book.highlights) hl.nowRects = null;
        if (words == null) return;
        List<Store.Highlight> old = new ArrayList<>();
        for (Store.Highlight hl : book.highlights) if (hl.rects != null && hl.fileSize > 0 && hl.fileSize != book.size) old.add(hl);
        if (!old.isEmpty()) words.whereNow(old, count, new Runnable() { public void run() { pdf.invalidate(); } });
    }

    // ---------------- search ----------------
    String lastQuery = "";
    final List<PdfText.Hit> hits = new ArrayList<>();
    int hitIdx = -1, searchSeq;
    /** The page being searched right now (-1: not searching), and whether any page so far had words on it. */
    int searchPage = -1;
    boolean anyText;
    static final int MOST = 500;
    LinearLayout hitPill;
    TextView hitText;
    int sysTop, sysBottom;
    boolean hitLow;
    /** Shows the state of the search while its sheet is open. */
    Runnable searchChanged;

    static final String SEARCH_HINT = "Finds a word or a phrase. Tap a result to go to its page.";

    String statusText() {
        if (lastQuery.isEmpty()) return SEARCH_HINT;
        if (tooShort(lastQuery)) return GoPage.find(numbers(), lastQuery) >= 0 ? SEARCH_HINT : "Type at least 2 letters";
        int n = hits.size();
        String found = n == 0 ? "" : (n >= MOST ? MOST + "+" : String.valueOf(n)) + (n == 1 ? " match" : " matches");
        if (searchPage >= 0) return (n == 0 ? "Searching…" : found) + (count > 20 ? " · page " + (searchPage + 1) + " of " + count : "");
        if (n == 0) return anyText ? "No matches" : "This PDF is made of pictures, so there are no words to search";
        Set<Integer> pages = new HashSet<>();
        for (PdfText.Hit x : hits) pages.add(x.section);
        return found + (count > 1 ? " on " + pages.size() + (pages.size() == 1 ? " page" : " pages") : "");
    }

    /** One Chinese character is a word. */
    static boolean tooShort(String q) { return q.length() < 2 && !(q.length() == 1 && Character.isIdeographic(q.charAt(0))); }

    void searchSheet() { searchSheet(null); }

    /** With words to look for, it looks at once and leaves the keyboard down. */
    void searchSheet(String ask) {
        pdf.clearSelection();
        final LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        final EditText et = Marks.searchField(this, "Search in this PDF", ask != null ? ask : lastQuery);
        LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(-1, -2);
        el.leftMargin = el.rightMargin = Ui.dp(20);
        c.addView(et, el);
        final TextView status = Ui.text(this, statusText(), 13.5f, Ui.TEXT3, Ui.REG);
        status.setPadding(Ui.dp(24), Ui.dp(10), Ui.dp(24), Ui.dp(6));
        c.addView(status);
        final TextView go = GoPage.row(this);
        c.addView(go);
        final ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setSelector(new android.graphics.drawable.ColorDrawable(0));
        lv.setVerticalScrollBarEnabled(false);
        final BaseAdapter ad = new BaseAdapter() {
            public int getCount() { return hits.size(); }
            public Object getItem(int p) { return hits.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup parent) { return Marks.hitRow(PdfActivity.this, cv, hits.get(p), numbers().name(hits.get(p).section), p == hitIdx); }
        };
        lv.setAdapter(ad);
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> a, View v, int p, long id) {
                if (p >= hits.size()) return;
                Marks.hideKeyboard(PdfActivity.this, et);
                Sheet.dismissCurrent();
                jumped();
                goToHit(p);
            }
        });
        // as tall as there is room for, and shorter while the keyboard is up, so the last results can be reached
        c.addView(lv, new LinearLayout.LayoutParams(-1, Ui.dp(Math.min(520, Math.max(260, (int) (getResources().getConfiguration().screenHeightDp * 0.55f)))), 1f));
        final Runnable changed = new Runnable() { public void run() {
            Ui.setTextSteady(status, statusText());
            // read out when it is done, not for every page on the way
            status.setAccessibilityLiveRegion(searchPage >= 0 ? View.ACCESSIBILITY_LIVE_REGION_NONE : View.ACCESSIBILITY_LIVE_REGION_POLITE);
            ad.notifyDataSetChanged();
        } };
        searchChanged = changed;
        final Runnable run = new Runnable() { public void run() { runSearch(et.getText().toString()); } };
        et.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence x, int a, int b, int d) {}
            public void onTextChanged(CharSequence x, int a, int b, int d) {}
            public void afterTextChanged(android.text.Editable e) { GoPage.fill(go, numbers(), e.toString(), toPage); h.removeCallbacks(run); h.postDelayed(run, 350); }
        });
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int a, KeyEvent e) { h.removeCallbacks(run); run.run(); Marks.hideKeyboard(PdfActivity.this, et); return true; }
        });
        Sheet.show(this, root, c, pdf).onDismiss(new Runnable() { public void run() {
            Marks.hideKeyboard(PdfActivity.this, et);
            h.removeCallbacks(run);
            if (searchChanged == changed) searchChanged = null;
        } });
        if (ask != null) { run.run(); return; }
        if (hitIdx > 2) lv.setSelectionFromTop(hitIdx, Ui.dp(60));
        et.requestFocus();
        et.postDelayed(new Runnable() { public void run() {
            ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(et, 0);
        } }, 280);
    }

    void showSearch() {
        if (searchChanged != null) searchChanged.run();
        if (hitPill != null) pillText();
        pdf.hits = hitPill != null ? hits : Collections.<PdfText.Hit>emptyList();
        pdf.invalidate();
    }

    void runSearch(String q) {
        q = q.trim();
        if (q.equals(lastQuery) && (searchPage >= 0 || !hits.isEmpty())) return;       // the same words again: the results stand
        searchSeq++;
        lastQuery = q;
        hits.clear();
        hitIdx = -1;
        searchPage = -1;
        anyText = false;
        pdf.hit = null;
        closeHitPill();
        if (!tooShort(q) && count > 0) searchFrom(0, searchSeq);
        showSearch();
    }

    /** One page after another, each asked for when the last is done, so that picking a word in between doesn't wait for the whole PDF. */
    void searchFrom(final int page, final int seq) {
        searchPage = page;
        final String q = lastQuery;
        final int room = MOST - hits.size();
        final boolean ask = !anyText;
        words.run(new Runnable() { public void run() {
            if (seq != searchSeq) return;
            // short pages go several at a time: the list doesn't need to change more often than can be seen
            final List<PdfText.Hit> found = new ArrayList<>();
            boolean text = false;
            int i = page;
            long until = android.os.SystemClock.uptimeMillis() + 60;
            do {
                PdfText.Found f = words.search(i++, q, room - found.size(), ask && !text);
                found.addAll(f.hits);
                text |= f.text;
            } while (i < count && found.size() < room && seq == searchSeq && android.os.SystemClock.uptimeMillis() < until);
            final int next = i;
            final boolean any = text;
            h.post(new Runnable() { public void run() {
                if (seq != searchSeq || isDestroyed()) return;
                hits.addAll(found);
                anyText |= any;
                if (next < count && hits.size() < MOST) searchFrom(next, seq); else searchPage = -1;
                showSearch();
            } });
        } });
    }

    void goToHit(int k) {
        if (k < 0 || k >= hits.size()) return;
        hitIdx = k;
        PdfText.Hit hit = hits.get(k);
        pdf.hits = hits;
        pdf.hit = hit;
        int room = sysTop + Ui.dp(10 + 44 + 10 + 52 + 12);      // the title and the pill, whether they are up now or not
        pdf.show(hit.section, hit.rects, room);
        // the first lines of the first page can't move down, so there the pill goes to the bottom
        hitLow = hit.rects.length >= 4 && pdf.toY(hit.section, hit.rects[1]) < room;
        if (hitPill == null) {
            hitPill = Marks.pill(this, new Marks.Pill() {
                public void step(int dir) { goToHit(hitIdx + dir); }
                public void list() { searchSheet(); }
                public void close() { closeHitPill(); }
            });
            hitText = (TextView) hitPill.getChildAt(1);
            root.addView(hitPill, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
            hitPill.setAlpha(0f);
            hitPill.setTranslationY(-Ui.dp(30));
            hitPill.animate().alpha(1f).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
        }
        pillText();
        placeHitPill();
    }

    void pillText() {
        String of = (hitIdx + 1) + " of " + hits.size() + (searchPage >= 0 ? "+" : "");
        Ui.setTextSteady(hitText, of);
        hitText.setContentDescription("Match " + of + ", open the results");
    }

    /** At the top, under the title while that is shown; at the bottom, above the dock, when the result itself is up there. */
    void placeHitPill() {
        placePill();
        if (jumps != null) jumps.place();
    }

    void placePill() {
        if (hitPill == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) hitPill.getLayoutParams();
        int gravity = (hitLow ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL;
        int tm = hitLow ? 0 : sysTop + Ui.dp(barsShown ? 10 + 44 + 10 : 8);
        int bm = !hitLow ? 0 : barsShown ? bottomBar.getHeight() + Ui.dp(10) : Math.max(sysBottom, Ui.dp(16)) + Ui.dp(52);
        if (lp.gravity == gravity && lp.topMargin == tm && lp.bottomMargin == bm) return;
        lp.gravity = gravity; lp.topMargin = tm; lp.bottomMargin = bm;
        hitPill.setLayoutParams(lp);
    }

    /** The results stay in the sheet, but their marks leave the pages. */
    void closeHitPill() {
        pdf.hits = Collections.emptyList();
        pdf.hit = null;
        pdf.invalidate();
        if (hitPill == null) return;
        final View p = hitPill;
        hitPill = null;
        p.animate().alpha(0f).translationY(-Ui.dp(30)).setDuration(200).setInterpolator(Ui.easeIn())
                .withEndAction(new Runnable() { public void run() { root.removeView(p); } }).start();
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
        c.addView(Sheet.label(this, "Screen stays on"));
        for (int i = 0; i < Awake.MINUTES.length; i++) {
            final int k = i;
            c.addView(Sheet.choice(this, Awake.MINUTES[i] == 0 ? "Always" : Awake.MINUTES[i] + " minutes after a touch", null, Awake.choice(st) == i, new View.OnClickListener() { public void onClick(View v) {
                st.put("awake", Awake.MINUTES[k]);
                awake.touched();
                Sheet.dismissCurrent();
            } }));
        }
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
