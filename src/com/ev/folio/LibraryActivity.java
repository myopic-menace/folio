package com.ev.folio;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.graphics.*;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.*;
import android.view.animation.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.util.*;

public class LibraryActivity extends Activity implements Sync.Listener, Ui.Floor {
    static final int REQ_IMPORT = 7, REQ_FOLDER = 8, REQ_COVER = 9, REQ_BACKUP_SAVE = 10, REQ_RESTORE = 11, REQ_BACKUP_DIR = 12, REQ_FOLDER_WRITE = 13;
    static final String[] SORT_KEYS = {"recent", "title", "author", "series", "progress", "size", "added", "year"};
    static final String[] SORT_NAMES = {"Recently read", "Title", "Author", "Series", "Progress", "File size", "Date added", "First published"};
    static final String[] SORT_SHORT = {"Recent", "Title", "Author", "Series", "Progress", "Size", "Added", "Published"};

    Store st;
    FrameLayout root;
    ListView list;
    Adapter adapter;
    String filterKey;
    String query = "";
    boolean searching;
    EditText searchField;
    /** The floating search bar while searching (outside the list). */
    LinearLayout searchBar;
    /** Bottom inset the search bar is placed for; while the keyboard moves it is shifted from there. */
    int barInset;
    int insetTop, insetBottom, insetLeft, insetRight, navBottom;
    boolean keyboardMoving;
    final Handler h = new Handler(Looper.getMainLooper());
    TextView busy, countText;
    /** The busy pill is up for a folder check (its end can go unheard while the library is out of sight). */
    boolean busySync;
    /** The book "Continue reading" shows at the top of the list. */
    Store.Book heroBook;
    LinearLayout heroBox;
    /** Fan, behind the top of the list; this is the one screen that has it. artShown fades it out while searching. */
    Art art;
    float artShown = 1f;
    ValueAnimator artFade;
    // pending removal (undo)
    final List<Store.Book> pendingRemove = new ArrayList<>();
    View undoBar;
    static boolean pruned;
    final Runnable commitRemove = new Runnable() { public void run() { commitRemoval(); } };
    Object searchBack, selectBack;
    // multi-select
    final LinkedHashSet<String> selected = new LinkedHashSet<>();
    boolean selecting;
    LinearLayout selTop;
    Ui.Even selBottom;
    /** The header's title row, hidden while the selection bar is up. */
    View headTop;
    TextView selCount;
    // pull to refresh
    FrameLayout ptr;
    boolean refreshing;
    String coverTarget;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.init(this);
        Ui.edgeToEdge(this);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        st = Store.get(this);
        filterKey = st.prefs.getString("filter_key", null);
        if (b != null) coverTarget = b.getString("coverTarget");
        getWindow().setBackgroundDrawable(new Backdrop(true));     // the darker fade that meets the art
        art = new Art(this);
        root = new FrameLayout(this);
        list = new PtrList();
        list.setDivider(null);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setClipToPadding(false);
        list.setClipChildren(false);
        list.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        list.setVerticalScrollBarEnabled(false);
        AnimationSet in = new AnimationSet(true);
        in.addAnimation(new AlphaAnimation(0f, 1f));
        // Glide: new content rises 24dp over 900ms, one row after another 65ms apart, at most 325ms in
        in.addAnimation(new TranslateAnimation(0, 0, Ui.dp(Ui.RISE_DP), 0));
        in.setDuration(Ui.RISE);
        in.setInterpolator(Ui.floaty());
        if (Fx.motion()) list.setLayoutAnimation(new LayoutAnimationController(in, Ui.STAGGER / (float) Ui.RISE) {
            @Override protected long getDelayForView(View v) {
                return Math.min(super.getDelayForView(v), (long) Ui.STAGGER * Ui.MAX_STAGGER_STEPS);
            }
        });
        adapter = new Adapter();
        list.setAdapter(adapter);
        root.addView(list, new FrameLayout.LayoutParams(-1, -1));
        buildPtr();
        setContentView(root);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = in.getInsets(WindowInsets.Type.ime());
                insetTop = s.top; insetBottom = Math.max(s.bottom, ime.bottom); insetLeft = s.left; insetRight = s.right;
                navBottom = s.bottom;
                applyListPadding();
                if (!keyboardMoving) { barInset = insetBottom; placeSearchBar(); }
                placeSelectionBar();
                stack();
                FrameLayout.LayoutParams rl = (FrameLayout.LayoutParams) ptr.getLayoutParams();
                rl.topMargin = s.top + Ui.dp(6);
                ptr.setLayoutParams(rl);
                return in;
            }
        });
        // while the keyboard slides, keep the search bar riding on top of it
        root.setWindowInsetsAnimationCallback(new WindowInsetsAnimation.Callback(WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            int from;
            @Override public void onPrepare(WindowInsetsAnimation an) {
                if ((an.getTypeMask() & WindowInsets.Type.ime()) == 0) return;
                keyboardMoving = true;
                from = barInset;
            }
            @Override public WindowInsetsAnimation.Bounds onStart(WindowInsetsAnimation an, WindowInsetsAnimation.Bounds b) {
                if ((an.getTypeMask() & WindowInsets.Type.ime()) != 0 && searchBar != null) {
                    // the bar was placed for where the keyboard starts; move it there and slide from it
                    barInset = from;
                    placeSearchBar();
                }
                return b;
            }
            @Override public WindowInsets onProgress(WindowInsets in, List<WindowInsetsAnimation> running) {
                if (searchBar != null) {
                    int now = Math.max(navBottom, in.getInsets(WindowInsets.Type.ime()).bottom);
                    searchBar.setTranslationY(barInset - now);
                }
                return in;
            }
            @Override public void onEnd(WindowInsetsAnimation an) {
                if ((an.getTypeMask() & WindowInsets.Type.ime()) == 0) return;
                keyboardMoving = false;
                barInset = insetBottom;
                if (searchBar != null) { searchBar.setTranslationY(0); placeSearchBar(); }
                stack();
            }
        });
        // the file another app sent is added once: not again when Android rebuilds the screen or Folio is reopened from recents
        if (b == null && (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) handleIntent(getIntent());
        if (notice == null) { notice = st.trouble; st.trouble = null; }
        if (notice != null) {
            final String n = notice;
            notice = null;
            root.post(new Runnable() { public void run() { Ui.toast(LibraryActivity.this, n); } });
        }
        if (reopenSettings) {
            reopenSettings = false;
            root.post(new Runnable() { public void run() { if (root.getHeight() > 0) settingsSheet(); else root.post(this); } });
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (coverTarget != null) out.putString("coverTarget", coverTarget);
    }

    void applyListPadding() {
        int bottomSpace = selecting ? Ui.dp(84) : searching ? Ui.dp(72) : 0;
        if (optRun != null && optRun.card != null) bottomSpace += tall(optRun.card) + Ui.dp(10);     // room to scroll the last row above the Optimize card
        int top = insetTop + Ui.dp(14);
        boolean moved = top != list.getPaddingTop();
        list.setPadding(Ui.dp(20) + insetLeft, top, Ui.dp(20) + insetRight, insetBottom + Ui.dp(28) + bottomSpace);
        if (moved) Frost.refresh(list);
    }

    /** Search results are a list, and lists stand on the plain backdrop: the art fades away while searching and comes back after. */
    void showArt(boolean on) {
        final float to = on ? 1f : 0f;
        if (artFade != null) artFade.cancel();
        if (artShown == to) return;
        if (!Fx.motion()) { artShown = to; list.invalidate(); return; }
        artFade = ValueAnimator.ofFloat(artShown, to);
        artFade.setDuration(Ui.SLIDE);
        artFade.setInterpolator(Ui.floaty());
        artFade.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator a) { artShown = (Float) a.getAnimatedValue(); list.invalidate(); }
        });
        artFade.start();
    }

    // ---------------- what floats at the bottom ----------------
    /** Height of something in the bottom stack, also just before its first layout. */
    int tall(View v) {
        if (v.getHeight() > 0) return v.getHeight();
        int w = Math.max(0, root.getWidth() - Ui.dp(40) - insetLeft - insetRight);
        v.measure(View.MeasureSpec.makeMeasureSpec(w, v == busy ? View.MeasureSpec.AT_MOST : View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return v.getMeasuredHeight();
    }

    /** Pixels from the lower edge of the screen to the top of the search or selection bar, or to the navigation bar when neither is up. */
    int barTop() {
        if (selecting && selBottom != null) return insetBottom + Ui.dp(14) + tall(selBottom);
        if (searchBar != null && searchBar.getVisibility() == View.VISIBLE) return Math.max(barInset, insetBottom) + Ui.dp(12) + tall(searchBar);
        return 0;
    }

    /**
     * Stands the floating things at the bottom on top of each other so none covers another: the search or selection
     * bar, the Optimize card, an Undo bar, then the busy pill. Returns how much of the screen they take up, from its lower edge.
     */
    int stack() {
        int top = barTop();
        for (View v : new View[]{optRun == null ? null : optRun.card, undoBar, fileUndoBar, busy}) {
            if (v == null) continue;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            int at = top > 0 ? top + Ui.dp(10) : insetBottom + Ui.dp(16), l = Ui.dp(20) + insetLeft, r = Ui.dp(20) + insetRight;
            if (lp.bottomMargin != at || lp.leftMargin != l || lp.rightMargin != r) {
                int by = at - lp.bottomMargin;
                lp.bottomMargin = at; lp.leftMargin = l; lp.rightMargin = r;
                v.setLayoutParams(lp);
                if (v.getHeight() > 0 && Fx.motion()) {     // already on screen: it glides to its new place
                    v.setTranslationY(v.getTranslationY() + by);
                    v.animate().alpha(1f).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
                }
            }
            top = at + tall(v);
        }
        return top;
    }

    @Override public int floor() { return stack(); }

    /** Keeps the selection bars clear of the system bars and the keyboard when those change under them. */
    void placeSelectionBar() {
        if (selTop == null || selBottom == null) return;
        FrameLayout.LayoutParams t = (FrameLayout.LayoutParams) selTop.getLayoutParams(), b = (FrameLayout.LayoutParams) selBottom.getLayoutParams();
        t.topMargin = insetTop + Ui.dp(8);
        b.bottomMargin = insetBottom + Ui.dp(14);
        t.leftMargin = b.leftMargin = Ui.dp(20) + insetLeft;
        t.rightMargin = b.rightMargin = Ui.dp(20) + insetRight;
        selTop.setLayoutParams(t);
        selBottom.setLayoutParams(b);
    }

    /** The phone was turned or the window resized: the grid, its covers and the bars are laid out for the new width. */
    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        refresh(true);
        if (selecting) refreshSelection();
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handleIntent(i); }

    /** A message for the library to show once it has been rebuilt (restoring a backup rebuilds it). */
    static String notice;

    @Override protected void onResume() {
        super.onResume();
        openedAt = 0;
        Sync.setListener(this);
        refresh(true);
        // a folder check that ended while the library was out of sight had nobody to tell: take down what still says it is running
        if (!Sync.isRunning()) { endRefresh(); if (busySync) hideBusy(); }
        if (Sync.start(this, false)) updateCount();
        if (!pruned) {
            pruned = true;
            final int keep = st.keepOriginals();
            new Thread(new Runnable() { public void run() { BookEdit.recover(getApplicationContext()); BookEdit.prune(getApplicationContext(), keep); } }).start();
        }
        else if (Sync.isRunning() && busy == null) { showBusy("Checking folders…"); busySync = true; }
        Backup.maybeAuto(this);
    }

    @Override protected void onPause() { super.onPause(); if (Sync.listener == this) Sync.setListener(null); }

    @Override protected void onStop() { super.onStop(); if (!pendingRemove.isEmpty()) { h.removeCallbacks(commitRemove); commitRemoval(); } }

    void handleIntent(Intent i) {
        if (i == null) return;
        boolean several = Intent.ACTION_SEND_MULTIPLE.equals(i.getAction()), sent = several || Intent.ACTION_SEND.equals(i.getAction());
        // the same file twice in one go is one book
        Set<Uri> uris = new LinkedHashSet<>();
        try {
            if (Intent.ACTION_VIEW.equals(i.getAction())) uris.add(i.getData());
            else if (several) {
                List<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (l != null) uris.addAll(l);
            } else if (sent) uris.add((Uri) i.getParcelableExtra(Intent.EXTRA_STREAM));
        } catch (RuntimeException ignored) {}       // not addresses at all
        uris.remove(null);
        // some apps only fill in the newer list
        if (sent && uris.isEmpty() && i.getClipData() != null) for (int k = 0; k < i.getClipData().getItemCount(); k++) if (i.getClipData().getItemAt(k).getUri() != null) uris.add(i.getClipData().getItemAt(k).getUri());
        if (uris.isEmpty()) {
            if (sent) Ui.toast(this, "Share a file (EPUB, PDF, Markdown, text or Office) to add it");
            return;
        }
        setIntent(new Intent(this, LibraryActivity.class));
        importUris(new ArrayList<>(uris), uris.size() == 1);
    }

    // ---------------- sync callbacks ----------------
    @Override public void onProgress(String message) { showBusy(message); busySync = true; }
    @Override public void onChanged() { refresh(false); }
    @Override public void onDone(Sync.Result r) {
        hideBusy();
        endRefresh();
        refresh(false);
        if (r.freed > 0) Ui.toast(this, "Replaced " + r.merged + (r.merged == 1 ? " copy" : " copies") + " with your folder's originals · freed " + sizeText(r.freed));
        else if (r.optimized > 0) Ui.toast(this, "Added " + r.added + " · optimized " + r.optimized + (r.attention > 0 ? " · " + r.attention + " can't be optimized" : "") + ". For a report, long-press a book, then More");
        else if (r.added > 2) Ui.toast(this, "Added " + r.added + " from your folders");
        if (!r.lost.isEmpty()) Ui.toast(this, "Lost access to “" + r.lost.get(0) + "” — link it again in Settings");
        else if (!r.unread.isEmpty()) Ui.toast(this, "Couldn't read “" + r.unread.get(0) + "” just now. Folio will try again next time.");
    }

    // ---------------- shelves / filter chips ----------------
    static final class Chip { String key, label; Chip(String k, String l) { key = k; label = l; } }

    List<Chip> allChips() {
        List<Chip> base = new ArrayList<>();
        base.add(new Chip("all", "All"));
        base.add(new Chip("books", "Books"));
        base.add(new Chip("pdfs", "PDFs"));
        base.add(new Chip("notes", "Notes"));
        if (hasOffice()) base.add(new Chip("office", "Office"));
        if (hasGenre(Genre.FICTION)) base.add(new Chip("fiction", "Fiction"));
        if (hasGenre(Genre.NONFICTION)) base.add(new Chip("nonfiction", "Nonfiction"));
        if (hasAttention()) base.add(new Chip("attention", "Can't optimize"));
        if (st.folderShelves()) for (String s : st.subfolders()) base.add(new Chip("dir:" + s, s));
        for (Store.Collection c : st.collections()) base.add(new Chip("col:" + c.id, c.name));
        List<String> order = st.strList("chips_order");
        List<Chip> out = new ArrayList<>();
        for (String k : order) for (Chip c : base) if (c.key.equalsIgnoreCase(k) && !out.contains(c)) out.add(c);
        for (Chip c : base) if (!out.contains(c)) out.add(c);
        return out;
    }

    List<Chip> visibleChips() {
        List<String> hidden = st.strList("chips_hidden");
        List<Chip> out = new ArrayList<>();
        for (Chip c : allChips()) if (!containsIgnoreCase(hidden, c.key) && !(c.key.equals("pdfs") && !hasFmt("pdf")) && !(c.key.equals("notes") && !hasFmt("md"))) out.add(c);
        return out;
    }

    /** Is there a book of one of these kinds? */
    boolean hasFmt(String... fmts) {
        List<String> l = Arrays.asList(fmts);
        synchronized (st) { for (Store.Book b : st.books) if (b.shown() && l.contains(b.fmt)) return true; }
        return false;
    }

    static boolean containsIgnoreCase(List<String> l, String k) { for (String s : l) if (s.equalsIgnoreCase(k)) return true; return false; }

    /** The chip actually in effect (falls back to your default, then the first visible chip). */
    String activeKey() {
        List<Chip> vis = visibleChips();
        if (vis.isEmpty()) return null;
        for (Chip c : vis) if (c.key.equalsIgnoreCase(filterKey == null ? "" : filterKey)) return c.key;
        String def = st.prefs.getString("chip_default", "all");
        for (Chip c : vis) if (c.key.equalsIgnoreCase(def)) return c.key;
        return vis.get(0).key;
    }

    boolean hasAttention() {
        synchronized (st) { for (Store.Book b : st.books) if (b.shown() && cantOptimize(b)) return true; }
        return false;
    }

    /**
     * True when this version of Optimize turned the book away. A flag from an older version doesn't count: 2.9 handles
     * most books 2.8 refused, and Optimize whole library offers them again.
     */
    static boolean cantOptimize(Store.Book b) { return b.attention != null && b.opt >= EpubOptimizer.VERSION; }

    boolean hasGenre(String g) {
        synchronized (st) { for (Store.Book b : st.books) if (b.shown() && g.equals(b.genre)) return true; }
        return false;
    }

    boolean hasOffice() {
        synchronized (st) { for (Store.Book b : st.books) if (b.shown() && Office.is(b.fmt)) return true; }
        return false;
    }

    static boolean matches(Store.Book b, String key) {
        if (key == null || key.equals("all")) return true;
        if (key.equals("books")) return b.fmt.equals("epub") || b.fmt.equals("txt");
        if (key.equals("pdfs")) return b.fmt.equals("pdf");
        if (key.equals("notes")) return b.fmt.equals("md");
        if (key.equals("office")) return Office.is(b.fmt);
        if (key.equals("attention")) return cantOptimize(b);
        if (key.equals("fiction")) return Genre.FICTION.equals(b.genre);
        if (key.equals("nonfiction")) return Genre.NONFICTION.equals(b.genre);
        if (key.startsWith("dir:")) return b.sub != null && b.sub.equalsIgnoreCase(key.substring(4));
        if (key.startsWith("col:")) return b.cols.contains(key.substring(4));
        return true;
    }

    // ---------------- data ----------------
    int sortIdx() {
        String k = st.prefs.getString("sort2", null);
        if (k == null) { int old = st.sort(); k = old == 1 ? "title" : old == 2 ? "author" : old == 3 ? "added" : "recent"; }
        for (int i = 0; i < SORT_KEYS.length; i++) if (SORT_KEYS[i].equals(k)) return i;
        return 0;
    }

    List<Store.Book> visible() {
        List<Store.Book> out = new ArrayList<>();
        String q = fold(query.trim());
        String[] words = q.split("\\s+");
        String key = searching ? null : activeKey();
        boolean hideFin = st.hideFinished();
        synchronized (st) {
            for (Store.Book b : st.books) {
                if (pendingRemove.contains(b) || !b.shown()) continue;
                if (!matches(b, key)) continue;
                if (hideFin && b.finished && q.isEmpty()) continue;
                if (!q.isEmpty() && !found(b, q) && !foundAll(b, words)) continue;
                out.add(b);
            }
        }
        final String sort = SORT_KEYS[sortIdx()];
        // what books are sorted by is noted once: it is quicker, and a sync or Optimize that changes a book meanwhile can't upset the sorting
        final java.util.IdentityHashMap<Store.Book, SortKey> keys = new java.util.IdentityHashMap<>();
        for (Store.Book b : out) keys.put(b, new SortKey(b, sort));
        Collections.sort(out, new Comparator<Store.Book>() {
            public int compare(Store.Book x, Store.Book y) {
                SortKey a = keys.get(x), b = keys.get(y);
                int c = 0;
                switch (sort) {
                    case "title": break;
                    case "author": c = a.author.compareToIgnoreCase(b.author); break;
                    case "series":
                        if ((a.series == null) != (b.series == null)) return a.series != null ? -1 : 1;
                        if (a.series != null) c = a.series.compareToIgnoreCase(b.series);
                        if (c == 0 && a.series != null) c = Float.compare(a.seriesIndex, b.seriesIndex);
                        break;
                    case "progress": c = Float.compare(b.progress, a.progress); break;
                    case "size": return Long.compare(b.size, a.size);
                    case "year": c = Integer.compare(a.year, b.year); break;      // oldest first; books without a year go last
                    case "added": return Long.compare(b.added, a.added);
                    default: return Long.compare(Math.max(b.opened, b.added), Math.max(a.opened, a.added));
                }
                return c != 0 ? c : natural(a.title, b.title);
            }
        });
        return out;
    }

    static final class SortKey {
        final String title, author, series;
        final float seriesIndex, progress;
        final long size, added, opened;
        final int year;
        SortKey(Store.Book b, String sort) {
            title = titleKey(b.title);
            author = sort.equals("author") ? sortAuthor(b) : "";
            series = b.series; seriesIndex = b.seriesIndex;
            progress = b.finished ? 2 : b.progress;
            size = b.size; added = b.added; opened = b.opened;
            year = b.year > 0 ? b.year : Integer.MAX_VALUE;
        }
    }

    static boolean found(Store.Book b, String q) {
        return has(b.title, q) || has(b.author, q) || has(b.series, q) || has(b.publisher, q) || has(b.isbn, q)
                || (b.year > 0 && String.valueOf(b.year).equals(q)) || hasAny(b.subjects, q);
    }
    /** Every word somewhere, in any order: "tolkien hobbit", "harry stone". */
    static boolean foundAll(Store.Book b, String[] words) {
        for (String w : words) if (!found(b, w)) return false;
        return true;
    }

    static boolean has(String s, String q) { return s != null && fold(s).contains(q); }
    static boolean hasAny(List<String> l, String q) { for (String s : l) if (has(s, q)) return true; return false; }

    static final java.util.regex.Pattern MARKS = java.util.regex.Pattern.compile("\\p{M}+");
    /** Folded text by original, so typing in search doesn't fold every title, author and subject again per letter. */
    static final java.util.LinkedHashMap<String, String> FOLDED = new java.util.LinkedHashMap<String, String>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) { return size() > 6000; }
    };

    /** Lower case without accents, so "pokemon" finds "Pokémon" and "bronte" finds "Brontë". */
    static String fold(String s) {
        synchronized (FOLDED) {
            String f = FOLDED.get(s);
            if (f != null) return f;
        }
        String l = s.toLowerCase(Locale.ROOT);
        for (int i = 0; i < l.length(); i++) if (l.charAt(i) > 0x7f) { l = MARKS.matcher(java.text.Normalizer.normalize(l, java.text.Normalizer.Form.NFD)).replaceAll(""); break; }
        l = l.replace('\u2019', '\'').replace('\u2018', '\'').replace('\u201c', '"').replace('\u201d', '"').replace('\u2013', '-').replace('\u2014', '-');   // "ender's" finds "Ender\u2019s"
        synchronized (FOLDED) { FOLDED.put(s, l); }
        return l;
    }

    static String titleKey(String t) {
        String k = fold(t == null ? "" : t.trim());
        for (String art : new String[]{"the ", "a ", "an "}) if (k.startsWith(art) && k.length() > art.length()) return k.substring(art.length()).trim();
        return k;
    }

    static int natural(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i), y = b.charAt(j);
            if (Character.isDigit(x) && Character.isDigit(y)) {
                int si = i, sj = j;
                while (si < a.length() && a.charAt(si) == '0') si++;
                while (sj < b.length() && b.charAt(sj) == '0') sj++;
                int ei = si, ej = sj;
                while (ei < a.length() && Character.isDigit(a.charAt(ei))) ei++;
                while (ej < b.length() && Character.isDigit(b.charAt(ej))) ej++;
                if (ei - si != ej - sj) return (ei - si) - (ej - sj);
                int c = a.substring(si, ei).compareTo(b.substring(sj, ej));
                if (c != 0) return c;
                i = ei; j = ej;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                continue;
            }
            if (x != y) return x - y;
            i++; j++;
        }
        return (a.length() - i) - (b.length() - j);
    }

    static String sortAuthor(Store.Book b) {
        if (b.authorSort != null && !b.authorSort.trim().isEmpty()) return b.authorSort.trim();
        String a = b.author == null ? "" : b.author.trim();
        if (a.isEmpty()) return "￿";
        if (a.contains(",")) return a;
        int sp = a.lastIndexOf(' ');
        return sp > 0 ? a.substring(sp + 1) + " " + a.substring(0, sp) : a;
    }

    /** header=true rebuilds the header (chips, search box); false only refreshes the grid and counts. */
    void refresh(boolean header) {
        adapter.rebuild(header);
        updateHero();
    }

    int shownCount() { return st.shownCount() - pendingRemove.size(); }

    void updateCount() {
        if (countText == null) return;
        int n = shownCount();
        String s = n + (n == 1 ? " book" : " books");
        if (Sync.isRunning()) s += " · syncing";
        countText.setText(s.toUpperCase(Locale.getDefault()));
    }

    // ---------------- adapter ----------------
    static final int T_HEADER = 0, T_BOOKS = 1, T_EMPTY = 2, T_SECTION = 3, T_SHELF = 4;

    static final class Row {
        int type; String label, sub; final List<Store.Book> books = new ArrayList<>();
    }

    class Adapter extends BaseAdapter {
        List<Store.Book> items = new ArrayList<>();
        final List<Row> rows = new ArrayList<>();
        int cols = 3;
        View header;
        boolean headerHadBooks;

        void rebuild(boolean rebuildHeader) {
            items = visible();
            CoverView.prefetch(items, 24);
            int wdp = getResources().getConfiguration().screenWidthDp;
            cols = Math.max(3, Math.min(8, (wdp - 40) / 124));
            boolean has = shownCount() > 0;
            if (header == null || rebuildHeader || has != headerHadBooks) { header = buildHeader(); headerHadBooks = has; }
            buildRows();
            updateCount();
            notifyDataSetChanged();
        }

        void buildRows() {
            rows.clear();
            List<String> labels = new ArrayList<>();
            List<List<Store.Book>> groups = new ArrayList<>();
            String sort = SORT_KEYS[sortIdx()];
            if (!searching && sort.equals("series")) {
                LinkedHashMap<String, List<Store.Book>> m = new LinkedHashMap<>();
                List<Store.Book> none = new ArrayList<>();
                for (Store.Book b : items) {
                    if (b.series == null) { none.add(b); continue; }
                    String k = b.series.toLowerCase(Locale.ROOT);
                    if (!m.containsKey(k)) { m.put(k, new ArrayList<Store.Book>()); }
                    m.get(k).add(b);
                }
                // each series is a shelf you scroll sideways; books without one fall back to the grid
                for (List<Store.Book> g : m.values()) {
                    Row r = new Row(); r.type = T_SHELF; r.label = g.get(0).series; r.sub = shelfSub(g);
                    r.books.addAll(g);
                    rows.add(r);
                }
                if (!none.isEmpty()) { labels.add(m.isEmpty() ? null : "Not in a series"); groups.add(none); }
            } else if (!searching && st.groupByStatus()) {
                List<Store.Book> reading = new ArrayList<>(), unread = new ArrayList<>(), done = new ArrayList<>();
                for (Store.Book b : items) (b.finished ? done : b.reading() ? reading : unread).add(b);
                if (!reading.isEmpty()) { labels.add("Reading"); groups.add(reading); }
                if (!unread.isEmpty()) { labels.add("Unread"); groups.add(unread); }
                if (!done.isEmpty()) { labels.add("Finished"); groups.add(done); }
            } else {
                labels.add(null); groups.add(items);
            }
            for (int g = 0; g < groups.size(); g++) {
                List<Store.Book> gb = groups.get(g);
                if (labels.get(g) != null) {
                    Row r = new Row(); r.type = T_SECTION; r.label = labels.get(g);
                    r.sub = gb.size() + (gb.size() == 1 ? " book" : " books");
                    rows.add(r);
                }
                for (int i = 0; i < gb.size(); i += cols) {
                    Row r = new Row(); r.type = T_BOOKS;
                    r.books.addAll(gb.subList(i, Math.min(gb.size(), i + cols)));
                    rows.add(r);
                }
            }
        }

        @Override public int getCount() { return 1 + (items.isEmpty() ? 1 : rows.size()); }
        @Override public Object getItem(int p) { return null; }
        @Override public long getItemId(int p) { return p; }
        @Override public int getViewTypeCount() { return 5; }
        @Override public int getItemViewType(int p) { return p == 0 ? T_HEADER : items.isEmpty() ? T_EMPTY : rows.get(p - 1).type; }
        @Override public boolean isEnabled(int p) { return false; }
        @Override public boolean areAllItemsEnabled() { return false; }

        @Override public View getView(int pos, View cv, ViewGroup parent) {
            if (pos == 0) return header;
            if (items.isEmpty()) return buildEmpty();
            Row r = rows.get(pos - 1);
            if (r.type == T_SHELF) return shelfView(cv, r);
            if (r.type == T_SECTION) {
                LinearLayout s = cv instanceof LinearLayout && "section".equals(cv.getTag()) ? (LinearLayout) cv : null;
                if (s == null) {
                    s = new LinearLayout(LibraryActivity.this);
                    s.setTag("section");
                    s.setGravity(Gravity.CENTER_VERTICAL);
                    s.setPadding(0, Ui.dp(14), 0, Ui.dp(16));
                    // Open style: a wide-capitals label with a quiet count
                    TextView l = Ui.kicker(LibraryActivity.this, "", true);
                    l.setSingleLine(true);
                    l.setEllipsize(TextUtils.TruncateAt.END);
                    s.addView(l, new LinearLayout.LayoutParams(0, -2, 1f));
                    TextView c = Ui.text(LibraryActivity.this, "", 12.5f, Ui.TEXT2, Ui.REG);
                    c.setPadding(Ui.dp(10), 0, 0, 0);
                    s.addView(c);
                }
                ((TextView) s.getChildAt(0)).setText(r.label.toUpperCase(Locale.ROOT));
                ((TextView) s.getChildAt(1)).setText(r.sub);
                return s;
            }
            LinearLayout row = cv instanceof LinearLayout && ((LinearLayout) cv).getChildCount() == cols && ((LinearLayout) cv).getChildAt(0) instanceof Cell ? (LinearLayout) cv : null;
            if (row == null) {
                row = new LinearLayout(LibraryActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                for (int i = 0; i < cols; i++) {
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                    lp.leftMargin = i == 0 ? 0 : Ui.dp(7);
                    lp.rightMargin = i == cols - 1 ? 0 : Ui.dp(7);
                    row.addView(new Cell(), lp);
                }
            }
            row.setPadding(0, 0, 0, Ui.dp(st.showTitles() ? 20 : 14));
            for (int i = 0; i < cols; i++) {
                Cell c = (Cell) row.getChildAt(i);
                if (i < r.books.size()) { c.setVisibility(View.VISIBLE); c.bind(r.books.get(i)); }
                else c.setVisibility(View.INVISIBLE);
            }
            return row;
        }
    }

    class Cell extends LinearLayout {
        final CoverView cover;
        final TextView title, sub, done;
        final Ui.AuroraBar bar;
        final FrameLayout mark;
        Store.Book book;

        Cell() {
            super(LibraryActivity.this);
            setOrientation(VERTICAL);
            cover = new CoverView(getContext());
            cover.setShowProgress(false);
            addView(cover, new LayoutParams(-1, -2));
            // under the cover: the aurora bar while reading, "Finished" once done, empty otherwise (same height)
            mark = new FrameLayout(getContext());
            bar = new Ui.AuroraBar(getContext()).tight(0);
            mark.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
            done = Ui.text(getContext(), "Finished", 12.5f, Ui.OK, Ui.SEMI);
            done.setCompoundDrawablePadding(Ui.dp(6));
            android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
            dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dot.setColor(Ui.OK);
            dot.setBounds(0, 0, Ui.dp(8), Ui.dp(8));
            done.setCompoundDrawables(dot, null, null, null);
            mark.addView(Ui.oneLine(done, 0.6f), new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
            addView(mark, new LayoutParams(-1, Ui.dp(20)));
            title = Ui.text(getContext(), "", 14, Ui.TEXT, Ui.SEMI);
            // three across leaves room for five letters when the phone's text is largest: smaller letters, two lines
            boolean huge = getResources().getConfiguration().fontScale > 1.6f;
            if (huge) { title.setTextSize(9.5f); title.setLines(2); } else title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            addView(title, new LayoutParams(-1, -2));
            sub = Ui.text(getContext(), "", 12.5f, Ui.TEXT2, Ui.REG);
            sub.setSingleLine(true);
            if (huge) sub.setTextSize(8.5f);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LayoutParams sl = new LayoutParams(-1, -2);
            sl.topMargin = Ui.dp(3);
            addView(sub, sl);
            setOnClickListener(new OnClickListener() { public void onClick(View v) {
                if (selecting) toggleSelect(book);
                else open(book, cover);
            } });
            setOnLongClickListener(new OnLongClickListener() { public boolean onLongClick(View v) {
                if (!selecting) startSelection(book); else toggleSelect(book);
                return true;
            } });
            Ui.pressable(this);
        }

        void bind(Store.Book b) {
            book = b;
            cover.setBook(b);
            cover.setSelection(selecting, selected.contains(b.id));
            boolean titles = st.showTitles();
            title.setVisibility(titles ? View.VISIBLE : View.GONE);
            sub.setVisibility(titles ? View.VISIBLE : View.GONE);
            title.setText(b.title);
            sub.setText(cellSub(b, SORT_KEYS[sortIdx()].equals("series")));
            boolean reading = !b.finished && b.progress > 0.001f;
            setContentDescription(b.title + ", " + sub.getText() + (b.finished ? ", finished" : reading ? ", " + Ui.pct(b.progress) + "% read" : ""));
            setStateDescription(selecting ? (selected.contains(b.id) ? "Selected" : "Not selected") : null);
            bar.setVisibility(reading ? View.VISIBLE : View.GONE);
            bar.setValue(b.progress);
            done.setVisibility(b.finished ? View.VISIBLE : View.GONE);
            ((LayoutParams) mark.getLayoutParams()).height = titles || reading || b.finished ? Math.max(Ui.dp(titles ? 20 : 14), markLine()) : 0;
        }
    }

    private int markLine;
    /** The height "Finished" needs under a cover with the phone's text size. */
    int markLine() {
        if (markLine == 0) {
            Paint.FontMetrics f = Ui.text(this, "", 12.5f, Ui.OK, Ui.SEMI).getPaint().getFontMetrics();
            markLine = (int) Math.ceil(f.descent - f.ascent) + Ui.dp(1);
        }
        return markLine;
    }

    /** Under a cover: the author (or "Book 2" in a series list); how far you are shows as the bar above it. */
    static String cellSub(Store.Book b, boolean seriesSort) {
        String who = b.author != null && !b.author.isEmpty() ? b.author : b.kindLabel();
        if (seriesSort && b.series != null && b.seriesIndex > 0) {
            String n = b.seriesIndex == (int) b.seriesIndex ? String.valueOf((int) b.seriesIndex) : String.valueOf(b.seriesIndex);
            who = "Book " + n + " · " + who;
        }
        return who;
    }

    // ---------------- series shelves ----------------
    /** A series' subtitle: your own text if you set one, else the shared author, else "Various authors". */
    String shelfSub(List<Store.Book> g) {
        if (st.hideFinished()) {
            // the finished ones aren't on the shelf, but they are part of the series
            String name = g.get(0).series.toLowerCase(Locale.ROOT), key = activeKey();
            List<Store.Book> all = new ArrayList<>();
            synchronized (st) {
                for (Store.Book b : st.books) if (b.series != null && !pendingRemove.contains(b) && b.shown() && matches(b, key) && b.series.toLowerCase(Locale.ROOT).equals(name)) all.add(b);
            }
            if (!all.isEmpty()) g = all;
        }
        int done = 0;
        for (Store.Book b : g) if (b.finished) done++;
        String who = st.seriesSub(g.get(0).series);
        if (who == null) who = seriesAuthor(g);
        return (who != null ? who + " · " : "") + done + "/" + g.size() + " read";
    }

    static String seriesAuthor(List<Store.Book> g) {
        String author = null;
        for (Store.Book b : g) {
            String a = b.author == null ? "" : b.author.trim();
            if (a.isEmpty()) continue;
            if (author == null) author = a;
            else if (!author.equalsIgnoreCase(a)) return "Various authors";
        }
        return author;
    }

    /** Lets you type your own subtitle for a series (empty = automatic). */
    void seriesSubSheet(final String series, final List<Store.Book> books) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(6));
        TextView title = Ui.h2(this, "Subtitle for “" + ellip(series, 30) + "”", 16);
        title.setPadding(Ui.dp(2), Ui.dp(4), 0, Ui.dp(4));
        c.addView(title);
        String auto = seriesAuthor(books);
        TextView hint = Ui.text(this, "Shown under the series name instead of the author. Leave empty for the automatic one" + (auto != null ? " (“" + auto + "”)." : "."), 13.5f, Ui.TEXT3, Ui.REG);
        hint.setPadding(Ui.dp(2), 0, 0, Ui.dp(12));
        c.addView(hint);
        final EditText et = field("e.g. Sacred texts", st.seriesSub(series));
        c.addView(et);
        TextView save = Ui.text(this, "Save", 15, Ui.TEXT, Ui.MED);
        save.setGravity(Gravity.CENTER);
        Ui.openPrimary(save);
        Ui.pressable(save);
        save.setPadding(Ui.dp(24), Ui.dp(13), Ui.dp(24), Ui.dp(13));
        save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            st.setSeriesSub(series, et.getText().toString());
            hideKeyboard();
            Sheet.dismissCurrent();
            refresh(false);
        } });
        Ui.pressable(save);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = Ui.dp(16);
        c.addView(save, sl);
        Sheet.show(this, root, c, list).onDismiss(new Runnable() { public void run() { hideKeyboard(); } }).guard(null);
    }

    /** Cover width on a shelf: a little narrower than a grid cell so the next book peeks in. */
    int shelfCellWidth() {
        int wdp = getResources().getConfiguration().screenWidthDp;
        int content = Ui.dp(wdp) - Ui.dp(40) - insetLeft - insetRight;
        int cols = adapter != null ? adapter.cols : 3;
        int grid = (content - (cols - 1) * Ui.dp(14)) / cols;
        return Math.round(grid * 0.86f);
    }

    /** Lets the shelf scroll out to the screen edge instead of stopping at the list padding. */
    class ShelfStrip extends HorizontalScrollView {
        ShelfStrip() { super(LibraryActivity.this); setHorizontalScrollBarEnabled(false); setOverScrollMode(OVER_SCROLL_NEVER); setClipToPadding(false); }
        @Override protected void onMeasure(int w, int h) {
            int extra = Ui.dp(20) + insetRight;
            super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w) + extra, MeasureSpec.EXACTLY), h);
            setPadding(0, 0, extra, 0);
        }
    }

    View shelfView(View cv, final Row r) {
        LinearLayout s = cv instanceof LinearLayout && "shelf".equals(cv.getTag()) ? (LinearLayout) cv : null;
        if (s == null) {
            s = new LinearLayout(this);
            s.setTag("shelf");
            s.setOrientation(LinearLayout.VERTICAL);
            s.setClipChildren(false);
            s.setPadding(0, Ui.dp(4), 0, Ui.dp(st.showTitles() ? 16 : 20));
            LinearLayout head = new LinearLayout(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(Ui.dp(2), Ui.dp(6), 0, Ui.dp(10));
            head.setBackground(Ui.ripple(null, 12));
            LinearLayout txt = new LinearLayout(this);
            txt.setOrientation(LinearLayout.VERTICAL);
            TextView l = Ui.heading(this, "", 17);
            l.setSingleLine(true);
            l.setEllipsize(TextUtils.TruncateAt.END);
            txt.addView(l);
            TextView sub = Ui.text(this, "", 12.5f, Ui.TEXT2, Ui.REG);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setPadding(0, Ui.dp(3), 0, 0);
            txt.addView(sub);
            head.addView(txt, new LinearLayout.LayoutParams(0, -2, 1f));
            ImageView chev = new ImageView(this);
            chev.setImageDrawable(new Ic(Ic.CHEVRON, Ui.ACCENT));
            head.addView(chev, new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22)));
            s.addView(head, new LinearLayout.LayoutParams(-1, -2));
            ShelfStrip strip = new ShelfStrip();
            LinearLayout inner = new LinearLayout(this);
            inner.setClipChildren(false);
            strip.addView(inner, new FrameLayout.LayoutParams(-2, -2));
            s.addView(strip, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout head = (LinearLayout) s.getChildAt(0);
        LinearLayout txt = (LinearLayout) head.getChildAt(0);
        ((TextView) txt.getChildAt(0)).setText(r.label);
        ((TextView) txt.getChildAt(1)).setText(r.sub);
        head.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { if (!selecting) seriesSheet(r.label, r.sub, r.books); } });
        ShelfStrip strip = (ShelfStrip) s.getChildAt(1);
        LinearLayout inner = (LinearLayout) strip.getChildAt(0);
        if (!r.label.equals(strip.getTag())) { strip.setTag(r.label); strip.scrollTo(0, 0); }
        int w = shelfCellWidth();
        while (inner.getChildCount() > r.books.size()) inner.removeViewAt(inner.getChildCount() - 1);
        while (inner.getChildCount() < r.books.size()) inner.addView(new Cell());
        for (int i = 0; i < r.books.size(); i++) {
            Cell c = (Cell) inner.getChildAt(i);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) c.getLayoutParams();
            if (lp.width != w || lp.rightMargin != Ui.dp(12)) { lp.width = w; lp.rightMargin = Ui.dp(12); c.setLayoutParams(lp); }
            c.bind(r.books.get(i));
        }
        return s;
    }

    /** All books of one series, in order, as a grid in a sheet. */
    void seriesSheet(final String name, String sub, final List<Store.Book> books) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        TextView t = Sheet.title(this, name);
        t.setPadding(Ui.dp(22), Ui.dp(4), Ui.dp(22), Ui.dp(2));
        c.addView(t);
        LinearLayout subRow = new LinearLayout(this);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        subRow.setPadding(Ui.dp(22), 0, Ui.dp(14), Ui.dp(10));
        TextView s = Ui.text(this, sub, 13.5f, Ui.TEXT2, Ui.REG);
        subRow.addView(s, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView es = Ui.text(this, "Edit subtitle", 13, Ui.ACCENT, Ui.MED);
        es.setPadding(Ui.dp(10), Ui.dp(8), Ui.dp(10), Ui.dp(8));
        es.setMinHeight(Ui.dp(40));
        es.setGravity(Gravity.CENTER_VERTICAL);
        es.setBackground(Ui.ripple(null, 14));
        es.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { Sheet.dismissCurrent(); seriesSubSheet(name, books); } });
        subRow.addView(es);
        c.addView(subRow);
        int cols = adapter != null ? adapter.cols : 3;
        LinearLayout row = null;
        for (int i = 0; i < books.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(16));
                c.addView(row);
            }
            final Store.Book b = books.get(i);
            final Cell cell = new Cell();
            cell.bind(b);
            cell.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { Sheet.dismissCurrent(); open(b, cell.cover); } });
            cell.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { Sheet.dismissCurrent(); bookActions(b); return true; } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.leftMargin = i % cols == 0 ? 0 : Ui.dp(7);
            lp.rightMargin = i % cols == cols - 1 ? 0 : Ui.dp(7);
            row.addView(cell, lp);
        }
        // empty places in the last row, spaced like the filled ones so its covers are as wide as the rest
        if (row != null) for (int k = books.size() % cols; k != 0 && k < cols; k++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
            lp.leftMargin = Ui.dp(7);
            lp.rightMargin = k == cols - 1 ? 0 : Ui.dp(7);
            row.addView(new View(this), lp);
        }
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        Sheet.show(this, root, sv, list);
    }


    // ---------------- header ----------------
    LinearLayout.LayoutParams headBtn(boolean last) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(Ui.dp(46), Ui.dp(46));
        if (!last) l.rightMargin = Ui.dp(10);
        return l;
    }

    /** The filter chips' strip in the current header, and the chosen chip it was last brought to. */
    HorizontalScrollView chipStrip;
    String shownChip;

    View buildHeader() {
        LinearLayout hd = new LinearLayout(this);
        hd.setOrientation(LinearLayout.VERTICAL);
        hd.setPadding(0, 0, 0, Ui.dp(6));

        // Duskfall header, standing on the art: the count as a label over the uppercase title, then round frosted buttons
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.BOTTOM);
        LinearLayout tcol = new LinearLayout(this);
        tcol.setOrientation(LinearLayout.VERTICAL);
        countText = null;
        int n = shownCount();
        if (n > 0) {
            TextView kick = Ui.overline(this, n + (n == 1 ? " book" : " books"));
            if (searching) kick.setTextColor(Ui.TEXT2);
            kick.setSingleLine(true);
            if (!searching) { kick.setTextColor(Ui.TEXT_ART); Ui.onArt(kick); }
            tcol.addView(kick);
            countText = kick;
        }
        TextView t = Ui.oneLine(Ui.title(this, "Library", 22), 0.6f);
        if (!searching) Ui.onArt(t);
        LinearLayout.LayoutParams ttl = new LinearLayout.LayoutParams(-2, -2);
        ttl.topMargin = Ui.dp(6);
        ttl.rightMargin = Ui.dp(10);
        tcol.addView(t, ttl);
        top.addView(tcol, new LinearLayout.LayoutParams(0, -2, 1f));
        headTop = top;
        if (selecting) top.setAlpha(0f);   // the selection bar takes the header's place
        if (n > 0) {
            View search = Ui.iconButton(this, Ic.SEARCH, Ui.TEXT, Ui.GLASS);
            search.setContentDescription(searching ? "Close search" : "Search");
            search.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toggleSearch(); } });
            Ui.pressable(search);
            if (!searching) search.setBackground(Frost.glass(search, list, art, true));
            top.addView(search, headBtn(false));
        }
        View add = Ui.iconButton(this, Ic.PLUS, Ui.TEXT, Ui.GLASS);
        add.setContentDescription("Add to library");
        add.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { addSheet(); } });
        Ui.pressable(add);
        if (!searching) add.setBackground(Frost.glass(add, list, art, true));
        top.addView(add, headBtn(false));
        View gear = Ui.iconButton(this, Ic.GEAR, Ui.TEXT, Ui.GLASS);
        gear.setContentDescription("Settings");
        gear.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { settingsSheet(); } });
        Ui.pressable(gear);
        if (!searching) gear.setBackground(Frost.glass(gear, list, art, true));
        top.addView(gear, headBtn(true));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.topMargin = Ui.dp(14);
        hd.addView(top, tl);

        if (n > 0) {
            LinearLayout chips = new LinearLayout(this);
            chips.setGravity(Gravity.CENTER_VERTICAL);
            final HorizontalScrollView hs = new HorizontalScrollView(this);
            // the header is rebuilt on return from a book: the chips stay where you had scrolled them, but a newly chosen
            // chip (or the one Folio opens on) is brought into view
            final int keepX = chipStrip != null ? chipStrip.getScrollX() : 0;
            chipStrip = hs;
            final View[] chosen = {null};
            hs.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                    if (r - l <= 0) return;
                    hs.removeOnLayoutChangeListener(this);
                    int x = keepX, w = r - l;
                    if (chosen[0] != null) {
                        if (chosen[0].getRight() + Ui.dp(24) > x + w) x = chosen[0].getRight() + Ui.dp(24) - w;
                        if (chosen[0].getLeft() - Ui.dp(24) < x) x = Math.max(0, chosen[0].getLeft() - Ui.dp(24));
                    }
                    hs.scrollTo(x, 0);
                }
            });
            hs.setHorizontalScrollBarEnabled(false);
            hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
            hs.setFadingEdgeLength(Ui.dp(18));
            hs.setHorizontalFadingEdgeEnabled(true);
            LinearLayout inner = new LinearLayout(this);
            final String active = activeKey();
            if (!searching) for (final Chip c : visibleChips()) {
                TextView p = Ui.pill(this, c.label, c.key.equals(active));
                if (!c.key.equals(active)) p.setBackground(Ui.chipOnArt());
                if (c.key.startsWith("dir:") || c.key.startsWith("col:")) {
                    Ic ic = new Ic(c.key.startsWith("dir:") ? Ic.FOLDER : Ic.LAYERS, c.key.equals(active) ? Ui.INK : Ui.TEXT_FROST);
                    ic.setBounds(0, 0, Ui.dp(14), Ui.dp(14));
                    p.setCompoundDrawables(ic, null, null, null);
                    p.setCompoundDrawablePadding(Ui.dp(6));
                }
                if (c.key.equals(active) && !c.key.equals(shownChip)) chosen[0] = p;
                p.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                    if (c.key.equals(active)) return;
                    filterKey = c.key;
                    st.put("filter_key", c.key);
                    refresh(true);
                    list.scheduleLayoutAnimation();
                } });
                p.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { shelvesSheet(); return true; } });
                Ui.pressable(p);
                LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2);
                pl.rightMargin = Ui.dp(8);
                inner.addView(p, pl);
            }
            shownChip = searching ? null : active;
            // room above and below, so a chip is easy to hit
            inner.setPadding(0, Ui.dp(12), 0, Ui.dp(12));
            hs.addView(inner);
            chips.addView(hs, new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
            cl.topMargin = Ui.dp(8);      // with the strip's own 12, 20 under the card
            cl.bottomMargin = -Ui.dp(12);
            hd.addView(chips, cl);
            // section heading: Shelf, with the sort as a quiet mint link on the right
            LinearLayout sec = Ui.section(this, searching ? "Results" : "Shelf", "");
            LinearLayout srow = (LinearLayout) sec.getChildAt(0);
            srow.removeViewAt(1);
            TextView view = Ui.text(this, SORT_SHORT[Math.min(sortIdx(), SORT_SHORT.length - 1)], 14, Ui.MINT_SOFT, Ui.SEMI);
            view.setCompoundDrawablePadding(Ui.dp(4));
            Ic si = new Ic(Ic.DOWN, Ui.MINT_SOFT);
            si.setBounds(0, 0, Ui.dp(16), Ui.dp(16));
            view.setCompoundDrawables(null, null, si, null);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setMinHeight(Ui.dp(44));
            view.setPadding(Ui.dp(12), 0, Ui.dp(2), 0);
            view.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { viewSheet(); } });
            Ui.pressable(view);
            srow.addView(view);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
            sl.topMargin = Ui.dp(14);
            sl.bottomMargin = Ui.dp(10);
            hd.addView(sec, sl);
        }
        heroBox = new LinearLayout(this);
        heroBox.setOrientation(LinearLayout.VERTICAL);
        hd.addView(heroBox, Math.min(hd.getChildCount(), searching ? 2 : 1), new LinearLayout.LayoutParams(-1, -2));
        fillHero();
        return hd;
    }

    /** Open space under the title, where the art shows, before the card (or, with nothing to continue, before the filters or the books). */
    int artRoom() {
        if (searching) return 0;
        boolean low = getResources().getConfiguration().screenHeightDp < 500;     // a phone on its side
        return Ui.dp(low ? 68 : heroBook == null && shownCount() > 0 ? 130 : 110);
    }

    /**
     * Continue reading: the book you are in stands up out of a frosted card, with its title, where you are and the
     * progress ring beside it. While books are being selected the card is hidden but keeps its place, so the grid stays put.
     */
    void fillHero() {
        if (heroBox == null) return;
        final Store.Book b = searching ? null : heroBook;
        heroBox.setVisibility(b == null && artRoom() == 0 ? View.GONE : selecting ? View.INVISIBLE : View.VISIBLE);
        // a refresh that changes nothing on the card leaves it alone (syncs refresh the list every few books)
        String sig = artRoom() + (b == null ? "" : b.id + "\u0001" + b.title + "\u0001" + b.where + "\u0001" + b.author + "\u0001" + b.progress + "\u0001" + b.finished + "\u0001" + (b.cover == null ? "" : CoverView.keyOf(b.cover)));
        if (sig.equals(heroBox.getTag())) return;
        heroBox.setTag(sig);
        heroBox.removeAllViews();
        if (b == null) { heroBox.addView(new View(this), new LinearLayout.LayoutParams(-1, artRoom())); return; }
        // little room for words (a narrow screen, large text): a smaller cover and title, so names don't break in the middle
        android.content.res.Configuration cf = getResources().getConfiguration();
        boolean tight = cf.screenWidthDp / Math.max(1f, cf.fontScale) < 345;
        final int coverW = Ui.dp(tight ? 84 : 100);
        final LinearLayout card = new LinearLayout(this);
        final CoverView cv = new CoverView(this);
        final FrameLayout stand = new FrameLayout(this) {
            /** The cover stands 18dp above the foot of the card. When the words make the card taller it moves up by half of that, and never stands out by less than 36dp. */
            @Override protected void onLayout(boolean ch, int l, int tp, int r, int b) {
                super.onLayout(ch, l, tp, r, b);
                int foot = card.getBottom() - Ui.dp(18) - Math.max(0, card.getHeight() - Ui.dp(118)) / 2;
                cv.offsetTopAndBottom(Math.min(foot, card.getTop() - Ui.dp(36) + cv.getHeight()) - cv.getBottom());
            }
        };
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setMinimumHeight(Ui.dp(118));
        card.setPadding(coverW + Ui.dp(32), Ui.dp(20), Ui.dp(20), Ui.dp(20));
        card.setBackground(Frost.glass(card, list, art, false));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        // the title is a little wider at 12.5: it may shrink a touch to stay whole before it falls back to the short word
        TextView lab = Ui.orShort(Ui.oneLine(Ui.kicker(this, "Continue reading", false), cf.fontScale > 1.6f ? 0.6f : 0.88f), "Continue");
        col.addView(lab, new LinearLayout.LayoutParams(-1, -2));
        TextView tt = Ui.text(this, b.title, tight ? (cf.fontScale > 1.6f ? 13 : 17) : 21, Ui.TEXT, Ui.REG);
        tt.setMaxLines(cf.fontScale > 1.6f && tight ? 5 : tight ? 3 : 2);
        tt.setEllipsize(TextUtils.TruncateAt.END);
        tt.setPadding(0, Ui.dp(6), 0, 0);
        col.addView(tight ? Ui.wholeWords(tt) : tt);
        String where = b.where != null && !b.where.isEmpty() && !b.where.equals(b.title) ? b.where
                : b.author != null && !b.author.isEmpty() ? b.author : b.kindLabel();
        TextView au = Ui.text(this, where, 13.5f, Ui.TEXT_FROST, Ui.REG);
        au.setSingleLine(true);
        au.setEllipsize(TextUtils.TruncateAt.END);
        au.setPadding(0, Ui.dp(4), 0, 0);
        col.addView(au);
        card.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        int pct = Ui.pct(b.finished ? 1f : b.progress);
        Ui.Ring ring = new Ui.Ring(this).thin().set(pct / 100f, String.valueOf(pct), "");
        ring.setContentDescription(pct + "% read");
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(Ui.dp(62), Ui.dp(62));
        gl.leftMargin = Ui.dp(4);
        card.addView(ring, gl);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-1, -2);
        cl.topMargin = Ui.dp(52);
        stand.addView(card, cl);
        cv.setRadius(7);
        cv.setShowProgress(false);
        cv.setBook(b);
        cv.setBackground(new CoverView.Shadow(7));
        FrameLayout.LayoutParams vl = new FrameLayout.LayoutParams(coverW, coverW * 3 / 2, Gravity.BOTTOM | Gravity.LEFT);
        vl.leftMargin = Ui.dp(20);
        vl.bottomMargin = Ui.dp(18);
        stand.addView(cv, vl);
        stand.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { open(b, cv); } });
        stand.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { bookActions(b); return true; } });
        Ui.pressable(stand);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = artRoom() - Ui.dp(52);
        heroBox.addView(stand, rl);
    }

    EditText field(String hint, String value) {
        EditText et = new EditText(this);
        et.setSingleLine(true);
        et.setHint(hint);
        et.setHintTextColor(Ui.TEXT3);
        et.setTextColor(Ui.TEXT);
        et.setTextSize(15);
        et.setText(value == null ? "" : value);
        et.setSelection(et.getText().length());
        Ui.fieldGlass(et, false);
        et.setTextSize(15);
        return et;
    }

    View buildEmpty() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        boolean filtered = shownCount() > 0;
        boolean syncing = !filtered && Sync.isRunning();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        // body text never stands on the art itself: the message has a card, frosted where the art is, raised where it isn't
        card.setBackground(searching ? Ui.glassCard(Ui.R_CARD) : Frost.glass(card, list, art, false));
        card.setPadding(Ui.dp(26), Ui.dp(34), Ui.dp(26), Ui.dp(30));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(new Ic(filtered ? Ic.SEARCH : syncing ? Ic.REFRESH : Ic.BOOK, Ui.ACCENT));
        card.addView(iv, new LinearLayout.LayoutParams(Ui.dp(40), Ui.dp(40)));
        String key = activeKey();
        boolean emptyCollection = filtered && !searching && key != null && key.startsWith("col:");
        TextView t = Ui.h2(this, filtered ? (emptyCollection ? "This collection is empty" : "Nothing here") : syncing ? "Reading your folder…" : "Your shelf is empty", 16);
        t.setPadding(0, Ui.dp(18), 0, Ui.dp(10));
        t.setGravity(Gravity.CENTER);
        card.addView(t, new LinearLayout.LayoutParams(-2, -2));
        TextView d = Ui.text(this, filtered ? (emptyCollection ? "Long-press books, then tap Collection to add them." : searching ? "Try a different search." : st.hideFinished() ? "Try another shelf, or turn off “Hide finished books” in the menu beside “Shelf”." : "Try another shelf.")
                : syncing ? "Books will appear here as they're found."
                : "Link the folder where you keep your books. Folio reads them where they are — subfolders included — and picks up new ones automatically.", 14, searching ? Ui.TEXT2 : Ui.TEXT_FROST, Ui.REG);
        d.setGravity(Gravity.CENTER);
        d.setLineSpacing(Ui.dp(4), 1f);
        card.addView(d, new LinearLayout.LayoutParams(-1, -2));
        if (!filtered && !syncing) {
            TextView btn = Ui.text(this, "Link a folder", 15, Ui.TEXT, Ui.MED);
            Ui.openPrimary(btn);
            Ui.pressable(btn);
            btn.setPadding(Ui.dp(26), Ui.dp(13), Ui.dp(26), Ui.dp(13));
            btn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { pickFolder(); } });
            Ui.pressable(btn);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
            bl.topMargin = Ui.dp(24);
            card.addView(btn, bl);
            TextView alt = Ui.text(this, "or add individual files", 13.5f, Ui.TEXT_FROST, Ui.MED);
            alt.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(6));
            alt.setBackground(Ui.ripple(null, 14));
            alt.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { pickFiles(); } });
            alt.setGravity(Gravity.CENTER);
            card.addView(alt, new LinearLayout.LayoutParams(-2, -2));
        }
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.topMargin = Ui.dp(filtered ? 8 : 0);
        box.addView(card, cl);
        return box;
    }

    // ---------------- pull to refresh ----------------
    void buildPtr() {
        ptr = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(Ui.CARD);
        g.setStroke(Math.max(1, Ui.dp(0.8f)), Ui.alpha(Ui.ACCENT, 0x55));
        ptr.setBackground(g);
        ptr.setElevation(Ui.dp(6));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(new Ic(Ic.REFRESH, Ui.ACCENT));
        ptr.addView(iv, new FrameLayout.LayoutParams(Ui.dp(22), Ui.dp(22), Gravity.CENTER));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(42), Ui.dp(42), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        root.addView(ptr, lp);
        ptr.setTranslationY(-Ui.dp(70));
        ptr.setAlpha(0f);
    }

    /** ListView with pull-down-to-check-folders. Sees every touch (even ones that start on a book). */
    class PtrList extends ListView {
        float downX, downY;
        boolean pulling, armed;
        final int slop = ViewConfiguration.get(LibraryActivity.this).getScaledTouchSlop();
        final float trigger = Ui.dp(84);
        PtrList() { super(LibraryActivity.this); }

        /** Heights of the rows seen so far, by position: they tell how far the page has moved once the header is gone. */
        final android.util.SparseIntArray tall = new android.util.SparseIntArray();

        /** How far down the page's top edge is, in pixels: 0 at rest, less as the page scrolls up. */
        int pageTop() {
            int first = getFirstVisiblePosition(), n = getChildCount();
            if (n == 0) return 0;
            for (int i = 0; i < n && first + i < 12; i++) tall.put(first + i, getChildAt(i).getHeight());
            int y = getChildAt(0).getTop() - getPaddingTop();
            for (int p = first - 1; p >= 0 && y > -Ui.dp(Art.END_DP); p--) y -= tall.get(p, Ui.dp(Art.END_DP));
            return y;
        }

        /** The art is drawn here, under the rows, so it scrolls, stretches and blurs (behind a sheet) with them. */
        @Override protected void dispatchDraw(Canvas c) {
            float title = headTop != null && headTop.getHeight() > 0 ? getPaddingTop() + headTop.getBottom() : 0;
            if (art.fit(getWidth(), root.getHeight(), title)) Frost.refresh(this);
            int y = pageTop();
            if (artShown > 0 && y > -art.bottom) {
                int save = c.save();
                c.translate(0, y);
                art.draw(c, artShown);
                c.restoreToCount(save);
            }
            super.dispatchDraw(c);
        }

        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            if (refreshing || selecting || searching) return super.dispatchTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX(); downY = e.getY(); pulling = false; armed = !canScrollVertically(-1);
                    break;
                case MotionEvent.ACTION_MOVE: {
                    float dy = e.getY() - downY, dx = e.getX() - downX;
                    if (!pulling && armed && dy > slop * 1.5f && dy > Math.abs(dx) * 1.5f && !canScrollVertically(-1)) {
                        pulling = true;
                        downY = e.getY();
                        MotionEvent cancel = MotionEvent.obtain(e);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                    }
                    if (pulling) {
                        float d = Math.max(0, e.getY() - downY) * 0.5f;
                        ptr.setTranslationY(-Ui.dp(70) + Math.min(d, trigger * 1.3f) + Ui.dp(10));
                        ptr.setAlpha(Math.min(1f, d / (trigger * 0.6f)));
                        ptr.setRotation(d * 2.2f);
                        float sc = d >= trigger ? 1.1f : 1f;
                        ptr.setScaleX(sc); ptr.setScaleY(sc);
                        return true;
                    }
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (pulling) {
                        pulling = false;
                        float d = Math.max(0, e.getY() - downY) * 0.5f;
                        if (d >= trigger && e.getActionMasked() == MotionEvent.ACTION_UP) startRefresh();
                        else resetPtr();
                        return true;
                    }
                    break;
            }
            return super.dispatchTouchEvent(e);
        }
    }

    void startRefresh() {
        refreshing = true;
        list.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        ptr.animate().translationY(Ui.dp(4)).scaleX(1f).scaleY(1f).alpha(1f).setDuration(200).start();
        final Runnable spin = new Runnable() { public void run() {
            if (!refreshing) return;
            ptr.animate().rotationBy(360).setDuration(700).setInterpolator(new LinearInterpolator()).withEndAction(this).start();
        } };
        spin.run();
        if (!Sync.start(this, true)) {
            h.postDelayed(new Runnable() { public void run() { endRefresh(); refresh(true); } }, 650);
        }
    }

    void endRefresh() {
        if (!refreshing) return;
        refreshing = false;
        resetPtr();
    }

    void resetPtr() {
        ptr.animate().cancel();
        ptr.animate().translationY(-Ui.dp(70)).alpha(0f).scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(Ui.easeIn()).start();
    }

    // ---------------- continue reading ----------------
    void updateHero() {
        Store.Book b = searching || !st.showPill() ? null : st.lastOpened();
        if (b != null && pendingRemove.contains(b)) b = null;
        if (b != null && (b.id + ":" + b.opened).equals(st.prefs.getString("pill_dismissed", ""))) b = null;
        heroBook = b;
        fillHero();
        applyListPadding();
    }

    // ---------------- multi-select ----------------
    void startSelection(Store.Book first) {
        if (first == null) return;
        selecting = true;
        selected.clear();
        selected.add(first.id);
        list.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        if (android.os.Build.VERSION.SDK_INT >= 33 && selectBack == null) {
            android.window.OnBackInvokedCallback cb = new android.window.OnBackInvokedCallback() { public void onBackInvoked() { endSelection(); } };
            selectBack = cb;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        }
        if (searchBar != null) {        // the selection bar takes the search box's place; the results stay
            hideKeyboard();
            searchBar.setVisibility(View.INVISIBLE);
        }
        buildSelectionBars();
        refreshSelection();
        updateHero();
        if (headTop != null) headTop.animate().alpha(0f).setDuration(160).start();
    }

    void toggleSelect(Store.Book b) {
        if (b == null) return;
        if (!selected.remove(b.id)) selected.add(b.id);
        if (selected.isEmpty()) { endSelection(); return; }
        refreshSelection();
    }

    void endSelection() {
        if (!selecting) return;
        selecting = false;
        selected.clear();
        if (android.os.Build.VERSION.SDK_INT >= 33 && selectBack != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) selectBack);
            selectBack = null;
        }
        final View t = selTop, bt = selBottom;
        selTop = null; selBottom = null;
        if (searchBar != null) searchBar.setVisibility(View.VISIBLE);
        stack();
        if (headTop != null) headTop.animate().alpha(1f).setDuration(200).start();
        if (t != null) t.animate().translationY(-t.getHeight() - Ui.dp(20)).alpha(0).setDuration(200).setInterpolator(Ui.easeIn())
                .withEndAction(new Runnable() { public void run() { root.removeView(t); } }).start();
        if (bt != null) bt.animate().translationY(bt.getHeight() + Ui.dp(30)).alpha(0).setDuration(200).setInterpolator(Ui.easeIn())
                .withEndAction(new Runnable() { public void run() { root.removeView(bt); } }).start();
        refresh(false);
    }

    List<Store.Book> selectedBooks() {
        List<Store.Book> out = new ArrayList<>();
        for (String id : selected) { Store.Book b = st.byId(id); if (b != null) out.add(b); }
        return out;
    }

    void refreshSelection() {
        if (selCount != null) selCount.setText(selected.size() + " selected");
        for (int i = 0; i < list.getChildCount(); i++) markCells(list.getChildAt(i));
        if (selBottom != null) buildSelectionActions();
        applyListPadding();
        stack();
    }

    /** Updates selection ticks on every cell under v (grid rows and series shelves). */
    void markCells(View v) {
        if (v instanceof Cell) { Cell c = (Cell) v; if (c.book != null) c.bind(c.book); return; }
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) markCells(g.getChildAt(i)); }
    }

    void buildSelectionBars() {
        selTop = new LinearLayout(this);
        selTop.setGravity(Gravity.CENTER_VERTICAL);
        selTop.setBackground(Ui.floating(Ui.R_CARD));
        selTop.setElevation(Ui.dp(14));
        Ui.solid(selTop);
        selTop.setPadding(Ui.dp(6), Ui.dp(4), Ui.dp(6), Ui.dp(4));
        View x = Ui.barButton(this, Ic.CLOSE, Ui.TEXT);
        x.setContentDescription("Stop selecting");
        x.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { endSelection(); } });
        selTop.addView(x);
        selCount = Ui.oneLine(Ui.heading(this, "", 16), 0.5f);
        selCount.setPadding(Ui.dp(4), 0, 0, 0);
        selTop.addView(selCount, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView all = Ui.text(this, "Select all", 14, Ui.MINT_SOFT, Ui.SEMI);
        all.setSingleLine(true);
        all.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
        all.setBackground(Ui.ripple(null, 16));
        all.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            for (Store.Book b : adapter.items) selected.add(b.id);
            refreshSelection();
        } });
        selTop.addView(all);
        root.addView(selTop, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        selTop.setTranslationY(-Ui.dp(80));
        selTop.animate().translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();

        selBottom = new Ui.Even(this, 11.5f, 0.45f);
        selBottom.setGravity(Gravity.CENTER_VERTICAL);
        selBottom.setBackground(Ui.floating(Ui.R_CARD));
        selBottom.setElevation(Ui.dp(14));
        Ui.solid(selBottom);
        selBottom.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(6), Ui.dp(6));
        root.addView(selBottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        placeSelectionBar();
        buildSelectionActions();
        selBottom.setTranslationY(Ui.dp(120));
        selBottom.animate().translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
    }

    void buildSelectionActions() {
        selBottom.removeAllViews();
        final List<Store.Book> books = selectedBooks();
        boolean allFinished = !books.isEmpty();
        boolean anyLinked = false, anyImported = false;
        for (Store.Book b : books) { if (!b.finished) allFinished = false; if (b.linked()) anyLinked = true; else anyImported = true; }
        final boolean markUnread = allFinished;
        selBottom.addView(action(markUnread ? Ic.UNDO : Ic.CHECK, markUnread ? "Unread" : "Finished", Ui.TEXT, new View.OnClickListener() { public void onClick(View v) {
            endSelection();
            markFinished(books, !markUnread);
        } }), new LinearLayout.LayoutParams(0, -2, 1f));
        selBottom.addView(action(Ic.LAYERS, "Collection", Ui.TEXT, new View.OnClickListener() { public void onClick(View v) { collectionSheet(books); } }),
                new LinearLayout.LayoutParams(0, -2, 1f));
        String rm = anyLinked && anyImported ? "Hide/remove" : anyLinked ? "Hide" : "Remove";
        selBottom.addView(action(anyLinked ? Ic.EYE_OFF : Ic.TRASH, rm, anyLinked ? Ui.TEXT : Ui.DANGER, new View.OnClickListener() { public void onClick(View v) {
            endSelection();
            removeWithUndo(books);
        } }), new LinearLayout.LayoutParams(0, -2, 1f));
        boolean anyEpub = false;
        for (Store.Book b : books) if ("epub".equals(b.fmt)) anyEpub = true;
        if (books.size() == 1 || anyEpub || anyLinked) selBottom.addView(action(Ic.MORE, "More", Ui.TEXT, new View.OnClickListener() { public void onClick(View v) {
            if (books.size() == 1) { endSelection(); bookActions(books.get(0), true); }
            else moreActions(books);
        } }), new LinearLayout.LayoutParams(0, -2, 1f));
    }

    /** What else can be done with several chosen books. */
    void moreActions(final List<Store.Book> books) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Sheet.title(this, books.size() + " books"));
        int epubs = 0, linked = 0;
        for (Store.Book b : books) { if ("epub".equals(b.fmt)) epubs++; if (b.linked()) linked++; }
        if (epubs > 0) c.addView(Sheet.row(this, Ic.SPARK, "Optimize", Ui.TEXT, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); optimizeBooks(new ArrayList<>(books), true); }
        }));
        if (linked > 0) c.addView(Sheet.row(this, Ic.TRASH, linked == 1 ? "Delete file from folder" : "Delete files from folder", Ui.DANGER, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); confirmDeleteFiles(books); }
        }));
        Sheet.show(this, root, c, list);
    }

    View action(int icon, String label, int color, View.OnClickListener l) {
        LinearLayout a = new LinearLayout(this);
        a.setOrientation(LinearLayout.VERTICAL);
        a.setGravity(Gravity.CENTER_HORIZONTAL);
        a.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
        a.setBackground(Ui.ripple(null, 18));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(new Ic(icon, color));
        a.addView(iv, new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22)));
        TextView t = Ui.text(this, label, 11.5f, color == Ui.TEXT ? Ui.TEXT_FROST : color, Ui.MED);
        t.setPadding(Ui.dp(1), Ui.dp(6), Ui.dp(1), 0);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        selBottom.label(t);         // one line, and every label in the bar the same size
        a.addView(t, new LinearLayout.LayoutParams(-1, -2));
        a.setOnClickListener(l);
        Ui.pressable(a);
        return a;
    }

    // ---------------- search ----------------
    void toggleSearch() {
        searching = !searching;
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            if (searching && searchBack == null) {
                android.window.OnBackInvokedCallback cb = new android.window.OnBackInvokedCallback() {
                    public void onBackInvoked() { if (searching) toggleSearch(); }
                };
                searchBack = cb;
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
            } else if (!searching && searchBack != null) {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) searchBack);
                searchBack = null;
            }
        }
        if (!searching) {
            query = "";
            hideKeyboard();
            hideSearchBar();
        } else showSearchBar();
        showArt(!searching);
        refresh(true);
    }

    /**
     * The search box floats at the bottom, just above the keyboard, and rides up with it; results scroll above it.
     * It lives outside the list, so the list can't scroll it out of place when the keyboard opens.
     */
    void showSearchBar() {
        if (searchBar != null) return;
        final EditText et = field("Search titles, authors, series", query);
        et.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                String q = s.toString();
                if (q.equals(query)) return;   // only the keyboard's underline changed
                query = q;
                adapter.items = visible();
                adapter.buildRows();
                adapter.notifyDataSetChanged();
            }
        });
        et.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int a, KeyEvent e) { hideKeyboard(); return true; }
        });
        searchField = et;
        et.setBackground(null);
        et.setPadding(Ui.dp(10), Ui.dp(14), Ui.dp(8), Ui.dp(14));
        et.setTextSize(16);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(Ui.dp(56));
        bar.setPadding(Ui.dp(18), 0, Ui.dp(6), 0);
        Glass sg = new Glass(Glass.FLOAT, Ui.R_BTN);
        bar.setBackground(sg);
        Ui.focusEdge(et, sg);
        bar.setElevation(Ui.dp(16));
        Ui.solid(bar);
        ImageView mag = new ImageView(this);
        mag.setImageDrawable(new Ic(Ic.SEARCH, Ui.TEXT2));
        bar.addView(mag, new LinearLayout.LayoutParams(Ui.dp(20), Ui.dp(20)));
        bar.addView(et, new LinearLayout.LayoutParams(0, -2, 1f));
        View close = Ui.barButton(this, Ic.CLOSE, Ui.TEXT2);
        close.setContentDescription("Close search");
        close.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { if (searching) toggleSearch(); } });
        bar.addView(close);
        searchBar = bar;
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        placeSearchBar();
        stack();
        bar.setAlpha(0f);
        bar.setTranslationY(Ui.dp(16));
        bar.animate().alpha(1f).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
        et.requestFocus();
        et.post(new Runnable() { public void run() {
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(et, 0);
        } });
    }

    void hideSearchBar() {
        final View bar = searchBar;
        searchBar = null;
        searchField = null;
        if (bar == null) return;
        stack();
        bar.animate().alpha(0f).translationY(Ui.dp(16)).setDuration(160).withEndAction(new Runnable() {
            public void run() { root.removeView(bar); } }).start();
    }

    /** Puts the search bar 12dp above the keyboard (or the navigation bar when the keyboard is down). */
    void placeSearchBar() {
        if (searchBar == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) searchBar.getLayoutParams();
        lp.leftMargin = Ui.dp(20) + insetLeft;
        lp.rightMargin = Ui.dp(20) + insetRight;
        lp.bottomMargin = barInset + Ui.dp(12);
        searchBar.setLayoutParams(lp);
    }

    void hideKeyboard() {
        View f = getCurrentFocus();
        if (f != null) ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(f.getWindowToken(), 0);
    }

    @Override public void onBackPressed() {
        if (Sheet.dismissCurrent()) return;
        if (selecting) { endSelection(); return; }
        if (searching) { toggleSearch(); return; }
        super.onBackPressed();
    }

    // ---------------- actions ----------------
    /** When a book was last asked for; 0 once the library is on the screen again. */
    long openedAt;
    void open(Store.Book b, View from) {
        if (b == null) return;
        // a second tap before the book is up would open it twice, one over the other
        long now = System.nanoTime();
        if (openedAt != 0 && now - openedAt < 1500000000L) return;
        openedAt = now;
        if (b.fresh) { b.fresh = false; st.save(); }
        Intent i = new Intent(this, b.fmt.equals("pdf") && !FlowBook.on(st, b) ? PdfActivity.class : ReaderActivity.class);
        i.putExtra("id", b.id);
        if (from != null && from.getWidth() > 0) {
            startActivity(i, ActivityOptions.makeScaleUpAnimation(from, 0, 0, from.getWidth(), from.getHeight()).toBundle());
        } else {
            startActivity(i);
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        }
    }

    void addSheet() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Sheet.title(this, "Add to library"));
        c.addView(Sheet.row(this, Ic.FOLDER, "Link a folder", Ui.ACCENT, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); pickFolder(); }
        }));
        c.addView(Sheet.row(this, Ic.PLUS, "Add files", Ui.TEXT, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); pickFiles(); }
        }));
        c.addView(Sheet.row(this, Ic.LAYERS, "New collection", Ui.TEXT, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); newCollectionSheet(null); }
        }));
        Sheet.show(this, root, c, list);
    }

    /** Sort + display options. */
    void viewSheet() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Sheet.title(this, "Sort by"));
        int cur = sortIdx();
        Sheet.Chips by = new Sheet.Chips(this);
        by.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(6));
        for (int i = 0; i < SORT_NAMES.length; i++) {
            final int k = i;
            TextView t = Ui.pill(this, SORT_NAMES[i], i == cur);
            t.setSelected(i == cur);
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { st.put("sort2", SORT_KEYS[k]); Sheet.dismissCurrent(); refresh(true); list.scheduleLayoutAnimation(); }
            });
            Ui.pressable(t);
            by.addView(t);
        }
        c.addView(by);
        c.addView(Sheet.toggleRow(this, "Group by reading status", null, st.groupByStatus(), new Sheet.OnToggle() {
            public void toggled(boolean on) { st.put("group", on); refresh(false); } }));
        c.addView(Sheet.toggleRow(this, "Hide finished books", null, st.hideFinished(), new Sheet.OnToggle() {
            public void toggled(boolean on) { st.put("hide_finished", on); refresh(false); } }));
        c.addView(Sheet.toggleRow(this, "Titles under covers", null, st.showTitles(), new Sheet.OnToggle() {
            public void toggled(boolean on) { st.put("titles", on); refresh(false); } }));
        c.addView(coverFitControls());
        c.addView(new Sheet.Fold(this, 0, "More", null,
            Sheet.row(this, Ic.LIST, "Filters & shelves", Ui.TEXT, new View.OnClickListener() {
                public void onClick(View v) { Sheet.dismissCurrent(); shelvesSheet(); }
            }),
            Sheet.row(this, Ic.REFRESH, "Re-read all books", Ui.TEXT, new View.OnClickListener() {
                public void onClick(View v) { Sheet.dismissCurrent(); rereadAll(); }
            }),
            Sheet.row(this, Ic.SPARK, "Optimize whole library", Ui.TEXT, new View.OnClickListener() {
                public void onClick(View v) { Sheet.dismissCurrent(); confirmOptimizeAll(); }
            })));
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        Sheet.show(this, root, sv, list);
    }

    /** How long the pre-change originals are kept, how much room they take, and a way to clear them. */
    View keepOriginalsControls() {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Ui.dp(4), 0, Ui.dp(8));
        final Sheet.Fold fold = new Sheet.Fold(this, 0, "Keep originals for Undo", null);
        final Ui.Seg seg = new Ui.Seg(this);   // the highlight slides to the choice
        final int[] days = {7, 30, 0};
        final String[] names = {"7 days", "30 days", "Until I clear"};
        final Runnable paint = new Runnable() { public void run() {
            for (int i = 0; i < seg.getChildCount(); i++) {
                if (days[i] == st.keepOriginals()) { seg.choose(i, true); fold.set(names[i]); }
            }
        } };
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView t = Ui.text(this, names[i], 13.5f, Ui.TEXT2, Ui.MED);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setPadding(Ui.dp(4), Ui.dp(10), Ui.dp(4), Ui.dp(10));
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { st.put("keep_originals", days[idx]); paint.run(); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) lp.leftMargin = Ui.dp(6);
            seg.addView(t, lp);
        }
        paint.run();
        box.addView(seg);
        final long bytes = BookEdit.backupBytes(this);
        final TextView used = Ui.text(this, bytes == 0 ? "No originals kept right now" : "Originals kept: " + sizeText(bytes) + " · tap to clear", 13, bytes == 0 ? Ui.TEXT3 : Ui.ACCENT, Ui.REG);
        used.setPadding(0, Ui.dp(12), 0, Ui.dp(8));
        // clearing the kept originals can't be undone, so it asks first (a centred confirmation)
        if (bytes > 0) used.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            Sheet.confirm(LibraryActivity.this, root, list, "Clear kept originals?",
                    "Frees " + sizeText(bytes) + ". Changes made so far can no longer be undone.",
                    "Clear originals", true, new Runnable() { public void run() {
                        BookEdit.prune(LibraryActivity.this, -1);
                        used.setText("No originals kept right now");
                        used.setTextColor(Ui.TEXT3);
                        used.setOnClickListener(null);
                        used.setClickable(false);
                        Ui.toast(LibraryActivity.this, "Originals cleared — Undo is no longer possible for earlier changes");
                    } }, "Cancel", null);
        } });
        box.addView(used);
        fold.put(box);
        return fold;
    }

    static final String[] FIT_NAMES = {"Fill", "Fit + blur", "Stretch", "Smart"};
    static final String[] FIT_HINTS = {
        "Zooms to fill the frame; trims the edges",
        "Shows the whole cover over a blurred copy of it",
        "Stretches slightly to fill, then trims the rest",
        "Stretches close shapes slightly; blurs the backdrop for odd ones"};

    View coverFitControls() {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Ui.dp(4), 0, Ui.dp(8));
        final Sheet.Fold fold = new Sheet.Fold(this, 0, "Cover fit", null);
        final Ui.Seg seg = new Ui.Seg(this);   // the highlight slides to the choice
        final TextView hint = Ui.text(this, "", 12.5f, Ui.TEXT3, Ui.REG);
        hint.setPadding(Ui.dp(2), Ui.dp(9), 0, Ui.dp(4));
        final LinearLayout sliderRow = new LinearLayout(this);
        sliderRow.setGravity(Gravity.CENTER_VERTICAL);
        final TextView val = Ui.text(this, st.maxStretch() + "%", 13.5f, Ui.TEXT2, Ui.MED);
        final Runnable paint = new Runnable() { public void run() {
            int cur = st.coverFit();
            for (int i = 0; i < seg.getChildCount(); i++) {
                if (i == cur) seg.choose(i, true);
            }
            hint.setText(FIT_HINTS[cur]);
            fold.set(FIT_NAMES[cur]);
            sliderRow.setVisibility(cur == 2 || cur == 3 ? View.VISIBLE : View.GONE);
        } };
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView t = Ui.text(this, FIT_NAMES[i], 13.5f, Ui.TEXT2, Ui.MED);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setPadding(Ui.dp(4), Ui.dp(10), Ui.dp(4), Ui.dp(10));
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                st.put("cover_fit", idx); st.applyCoverFit(); paint.run(); invalidateCovers();
            } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, i == 1 ? 1.25f : 1f);
            if (i > 0) lp.leftMargin = Ui.dp(6);
            seg.addView(t, lp);
        }
        box.addView(seg);
        box.addView(hint);
        TextView sl = Ui.text(this, "Max stretch", 13.5f, Ui.TEXT2, Ui.REG);
        sliderRow.addView(sl);
        SeekBar sb = new SeekBar(this);
        sb.setMax(15);
        sb.setContentDescription("Max stretch");
        sb.setProgress(st.maxStretch());
        Ui.styleSlider(sb, null);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (!user) return;
                st.put("max_stretch", v); st.applyCoverFit(); val.setText(v + "%"); invalidateCovers();
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        sliderRow.addView(sb, new LinearLayout.LayoutParams(0, -2, 1f));
        sliderRow.addView(val, new LinearLayout.LayoutParams(Ui.dp(40), -2));
        val.setGravity(Gravity.END);
        box.addView(sliderRow);
        paint.run();
        fold.put(box);
        return fold;
    }

    /** Redraws every cover on screen (after a cover-fit change). */
    void invalidateCovers() { invalidateAll(root); }
    static void invalidateAll(View v) {
        if (v instanceof CoverView) v.invalidate();
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) invalidateAll(g.getChildAt(i)); }
    }

    /** Manage chips: visibility, order, default; rename/delete collections. */
    void shelvesSheet() {
        final LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Sheet.title(this, "Filters & shelves"));
        final LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        c.addView(rows);
        final Sheet.Fold opens = new Sheet.Fold(this, 0, "Folio opens on", null);
        fillShelfRows(rows, opens);
        c.addView(opens);
        c.addView(Sheet.toggleRow(this, "Subfolder shelves", null, st.folderShelves(), new Sheet.OnToggle() {
            public void toggled(boolean on) { st.put("dir_shelves", on); fillShelfRows(rows, opens); refresh(true); } }));
        c.addView(Sheet.row(this, Ic.PLUS, "New collection", Ui.ACCENT, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); newCollectionSheet(null); }
        }));
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        Sheet.show(this, root, sv, list);
    }

    /** The chip Folio opens on: the line's value, and the choice of any chip that isn't hidden. */
    void fillOpens(final LinearLayout rows, final Sheet.Fold opens) {
        String def = st.prefs.getString("chip_default", "all");
        List<Chip> vis = visibleChips();
        // hidden, deleted or empty: Folio opens on the first chip then
        Chip now = vis.isEmpty() ? null : vis.get(0);
        for (Chip c : vis) if (c.key.equalsIgnoreCase(def)) now = c;
        Sheet.Chips box = new Sheet.Chips(this);
        box.setPadding(0, Ui.dp(12), 0, Ui.dp(12));
        for (final Chip ch : vis) {
            TextView t = Ui.pill(this, ch.label, ch == now);
            t.setSelected(ch == now);
            t.setContentDescription("Open Folio on " + ch.label);
            t.setMaxLines(2);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                st.put("chip_default", ch.key);
                filterKey = ch.key; st.put("filter_key", ch.key);
                fillOpens(rows, opens); refresh(true);
            } });
            Ui.pressable(t);
            box.addView(t);
        }
        opens.inside.removeAllViews();
        opens.put(box);
        opens.set(now == null ? "None" : ellip(now.label, 20));
    }

    void fillShelfRows(final LinearLayout rows, final Sheet.Fold opens) {
        fillOpens(rows, opens);
        rows.removeAllViews();
        final List<Chip> chips = allChips();
        final List<String> hidden = st.strList("chips_hidden");
        for (int i = 0; i < chips.size(); i++) {
            final Chip ch = chips.get(i);
            final boolean vis = !containsIgnoreCase(hidden, ch.key);
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(Ui.dp(10), 0, Ui.dp(8), 0);
            View eye = Ui.barButton(this, vis ? Ic.EYE : Ic.EYE_OFF, vis ? Ui.TEXT : Ui.TEXT3);
            eye.setContentDescription((vis ? "Hide " : "Show ") + ch.label);
            eye.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                List<String> hd = st.strList("chips_hidden");
                if (vis) hd.add(ch.key); else { Iterator<String> it = hd.iterator(); while (it.hasNext()) if (it.next().equalsIgnoreCase(ch.key)) it.remove(); }
                st.putList("chips_hidden", hd);
                fillShelfRows(rows, opens); refresh(true);
            } });
            r.addView(eye);
            int ic = ch.key.startsWith("dir:") ? Ic.FOLDER : ch.key.startsWith("col:") ? Ic.LAYERS : 0;
            TextView name = Ui.text(this, ch.label, 15.5f, vis ? Ui.TEXT : Ui.TEXT3, Ui.REG);
            if (ic != 0) {
                Ic d = new Ic(ic, vis ? Ui.TEXT2 : Ui.TEXT3);
                d.setBounds(0, 0, Ui.dp(16), Ui.dp(16));
                name.setCompoundDrawables(d, null, null, null);
                name.setCompoundDrawablePadding(Ui.dp(8));
            }
            name.setMaxLines(getResources().getConfiguration().fontScale > 1.6f ? 2 : 1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(Ui.dp(4), Ui.dp(14), Ui.dp(4), Ui.dp(14));
            if (ch.key.startsWith("col:")) {
                name.setBackground(Ui.ripple(null, 12));
                name.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { Sheet.dismissCurrent(); newCollectionSheet(ch.key.substring(4)); } });
            }
            r.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            View grip = Ui.barButton(this, Ic.LIST, Ui.TEXT3);
            grip.setContentDescription("Move " + ch.label);
            new ShelfDrag(rows, r, grip, chips, ch, new Runnable() { public void run() { fillOpens(rows, opens); refresh(true); } });
            r.addView(grip);
            rows.addView(r);
        }
    }

    /** Moves a chip in the order of the sheet: dragged by its handle, or step by step with a screen reader. */
    final class ShelfDrag implements View.OnTouchListener {
        final LinearLayout rows;
        final View row;
        final List<Chip> chips;
        final Chip chip;
        final Runnable moved;
        ScrollView scroll;
        /** The finger on the screen, where it held the row, and whether the order changed since it went down. */
        float y, hold;
        /** Where the row is drawn in the list. */
        float at;
        boolean on, changed;
        final Runnable roll = new Runnable() { public void run() {
            if (!on || scroll == null) return;
            int[] at = new int[2];
            scroll.getLocationOnScreen(at);
            int edge = Ui.dp(56), by = y < at[1] + edge ? -Ui.dp(7) : y > at[1] + scroll.getHeight() - edge ? Ui.dp(7) : 0;
            // only as far as the chips go: the settings under them are no place to drop one
            int[] r = new int[2];
            rows.getLocationOnScreen(r);
            if (by > 0 && r[1] + rows.getHeight() <= at[1] + scroll.getHeight() || by < 0 && r[1] >= at[1]) by = 0;
            if (by == 0 || !scroll.canScrollVertically(by)) return;
            scroll.scrollBy(0, by);
            follow();
            row.postDelayed(this, 16);
        } };

        ShelfDrag(LinearLayout rows, View row, View grip, List<Chip> chips, Chip chip, Runnable moved) {
            this.rows = rows; this.row = row; this.chips = chips; this.chip = chip; this.moved = moved;
            grip.setOnTouchListener(this);
            // its place in the list changed under it: it stays drawn where the finger holds it
            row.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) { if (on) v.setTranslationY(at - t); }
            });
            grip.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View v, android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(v, info);
                    int i = ShelfDrag.this.rows.indexOfChild(ShelfDrag.this.row);
                    if (i > 0) info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(android.R.id.button1, "Move earlier"));
                    if (i < ShelfDrag.this.rows.getChildCount() - 1) info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(android.R.id.button2, "Move later"));
                }
                @Override public boolean performAccessibilityAction(View v, int action, Bundle args) {
                    if (action != android.R.id.button1 && action != android.R.id.button2) return super.performAccessibilityAction(v, action, args);
                    if (!step(action == android.R.id.button1 ? -1 : 1)) return false;
                    save();
                    return true;
                }
            });
        }

        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    v.getParent().requestDisallowInterceptTouchEvent(true);     // the sheet neither scrolls nor closes under the finger
                    scroll = null;
                    for (ViewParent p = rows.getParent(); p != null; p = p.getParent()) if (p instanceof ScrollView) { scroll = (ScrollView) p; break; }
                    int[] at = new int[2];
                    row.getLocationOnScreen(at);
                    y = e.getRawY(); hold = y - at[1]; this.at = row.getTop();
                    on = true; changed = false;
                    row.setBackground(Ui.glassCard(12));
                    row.setTranslationZ(Ui.dp(8));
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    return true;
                }
                case MotionEvent.ACTION_MOVE:
                    if (on) {
                        y = e.getRawY(); follow();
                        row.removeCallbacks(roll);
                        row.postDelayed(roll, 16);          // near an edge the sheet goes along
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!on) return true;
                    on = false;
                    row.removeCallbacks(roll);
                    row.setBackground(null);
                    row.setTranslationZ(0);
                    if (Fx.motion()) row.animate().translationY(0).setDuration(180).start(); else row.setTranslationY(0);
                    if (changed) save();
                    return true;
            }
            return true;
        }

        /** The row goes where the finger is; past the middle of a neighbour the two change places. */
        void follow() {
            int[] r = new int[2];
            rows.getLocationOnScreen(r);
            float top = Math.max(0, Math.min(rows.getHeight() - row.getHeight(), y - hold - r[1]));
            for (int dir = -1; dir <= 1; dir += 2) for (;;) {
                int i = rows.indexOfChild(row) + dir;
                if (i < 0 || i >= rows.getChildCount()) break;
                // rows are equally tall but for very large text, so places are counted from the heights
                int mine = place(rows.indexOfChild(row)), next = rows.getChildAt(i).getHeight();
                if (dir < 0 ? top > mine - next / 2f : top < mine + next / 2f) break;
                step(dir);
                changed = true;
                row.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            at = top;
            row.setTranslationY(top - row.getTop());
        }

        int place(int i) { int t = 0; for (int k = 0; k < i; k++) t += rows.getChildAt(k).getHeight(); return t; }

        /** One place earlier or later. The other row moves, so the one under the finger keeps its touch. */
        boolean step(int dir) {
            int i = rows.indexOfChild(row), j = i + dir;
            if (j < 0 || j >= rows.getChildCount()) return false;
            View other = rows.getChildAt(j);
            rows.removeViewAt(j);
            rows.addView(other, i);
            Collections.swap(chips, i, j);
            return true;
        }

        void save() {
            List<String> order = new ArrayList<>();
            for (Chip c : chips) order.add(c.key);
            st.putList("chips_order", order);
            moved.run();
        }
    }

    /** Create (id == null) or rename/delete a collection. */
    void newCollectionSheet(final String id) {
        String name = null;
        if (id != null) for (Store.Collection col : st.collections()) if (col.id.equals(id)) name = col.name;
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(0, 0, 0, Ui.dp(6));
        c.addView(Sheet.title(this, id == null ? "New collection" : "Collection"));
        final EditText et = field("Name, e.g. To Read", name);
        et.setImeOptions(EditorInfo.IME_ACTION_DONE);
        LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(-1, -2);
        el.leftMargin = el.rightMargin = Ui.dp(20);
        c.addView(et, el);
        final Runnable save = new Runnable() { public void run() {
            String n = et.getText().toString().trim();
            if (n.isEmpty()) return;
            if (id == null) {
                Store.Collection col = st.addCollection(n);
                Ui.toast(LibraryActivity.this, "Created “" + n + "”. Long-press books to add them.");
                filterKey = "col:" + col.id; st.put("filter_key", filterKey);
            } else st.renameCollection(id, n);
            hideKeyboard();
            Sheet.dismissCurrent();
            refresh(true);
        } };
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int a, KeyEvent e) { save.run(); return true; }
        });
        LinearLayout btns = new LinearLayout(this);
        btns.setGravity(Gravity.CENTER_VERTICAL);
        btns.setPadding(Ui.dp(20), Ui.dp(16), Ui.dp(20), 0);
        final Sheet[] me = {null};
        if (id != null) {
            TextView del = Ui.text(this, "Delete", 15, Ui.DANGER, Ui.MED);
            del.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(12));
            del.setBackground(Ui.ripple(null, 18));
            final String was = name == null ? "" : name;
            del.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                hideKeyboard();
                Sheet.confirm(LibraryActivity.this, root, list, "Delete “" + ellip(was, 28) + "”?", "The books in it stay in your library.",
                        "Delete collection", true, new Runnable() { public void run() {
                            st.deleteCollection(id);
                            if (me[0] != null) me[0].dismiss();
                            refresh(true);
                            Ui.toast(LibraryActivity.this, "Collection deleted");
                        } }, "Cancel", null);
            } });
            btns.addView(del);
        }
        btns.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView ok = Ui.text(this, id == null ? "Create" : "Save", 15, Ui.TEXT, Ui.MED);
        Ui.openPrimary(ok);
        Ui.pressable(ok);
        ok.setPadding(Ui.dp(24), Ui.dp(12), Ui.dp(24), Ui.dp(12));
        ok.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { save.run(); } });
        Ui.pressable(ok);
        btns.addView(ok);
        c.addView(btns);
        me[0] = Sheet.show(this, root, c, list).onDismiss(new Runnable() { public void run() { hideKeyboard(); } }).guard(null);
        et.requestFocus();
        et.postDelayed(new Runnable() { public void run() {
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(et, 0);
        } }, 250);
    }

    /** Add/remove the given books to/from collections. */
    void collectionSheet(final List<Store.Book> books) {
        final LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Sheet.title(this, books.size() == 1 ? "Collections" : "Collections · " + books.size() + " books"));
        final List<Store.Collection> cols = st.collections();
        if (cols.isEmpty()) {
            TextView none = Ui.text(this, "No collections yet.", 14, Ui.TEXT2, Ui.REG);
            none.setPadding(Ui.dp(24), 0, Ui.dp(24), Ui.dp(8));
            c.addView(none);
        }
        for (final Store.Collection col : cols) {
            final LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(Ui.dp(22), 0, Ui.dp(22), 0);
            r.setMinimumHeight(Ui.dp(54));
            r.setBackground(Ui.ripple(null, 0));
            final ImageView box = new ImageView(this);
            r.addView(box, new LinearLayout.LayoutParams(Ui.dp(26), Ui.dp(26)));
            TextView t = Ui.text(this, col.name, 16, Ui.TEXT, Ui.REG);
            t.setPadding(Ui.dp(16), 0, 0, 0);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            final Runnable paint = new Runnable() { public void run() {
                int in = 0;
                for (Store.Book b : books) if (b.cols.contains(col.id)) in++;
                // Moonglass checkbox; some of the books in it shows a dash
                box.setBackground(Ui.checkbox(in == books.size()));
                box.setImageDrawable(in > 0 && in < books.size() ? new Ic(Ic.MINUS, Ui.TEXT) : null);
                box.setPadding(Ui.dp(4), Ui.dp(4), Ui.dp(4), Ui.dp(4));
            } };
            paint.run();
            r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                boolean all = true;
                for (Store.Book b : books) if (!b.cols.contains(col.id)) all = false;
                for (Store.Book b : books) { if (all) b.cols.remove(col.id); else if (!b.cols.contains(col.id)) b.cols.add(col.id); }
                st.save();
                paint.run();
            } });
            c.addView(r);
        }
        c.addView(Sheet.row(this, Ic.PLUS, "New collection", Ui.ACCENT, new View.OnClickListener() {
            public void onClick(View v) {
                Sheet.dismissCurrent();
                newCollectionWith(books);
            }
        }));
        Sheet.show(this, root, c, list).onDismiss(new Runnable() { public void run() { endSelection(); refresh(true); } });
    }

    /** New collection that immediately contains the given books. */
    void newCollectionWith(final List<Store.Book> books) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Sheet.title(this, "New collection"));
        final EditText et = field("Name, e.g. To Read", null);
        et.setImeOptions(EditorInfo.IME_ACTION_DONE);
        LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(-1, -2);
        el.leftMargin = el.rightMargin = Ui.dp(20);
        c.addView(et, el);
        final Runnable save = new Runnable() { public void run() {
            String n = et.getText().toString().trim();
            if (n.isEmpty()) return;
            Store.Collection col = st.addCollection(n);
            for (Store.Book b : books) if (!b.cols.contains(col.id)) b.cols.add(col.id);
            st.save();
            hideKeyboard();
            Sheet.dismissCurrent();
            Ui.toast(LibraryActivity.this, "Added to “" + n + "”");
            refresh(true);
        } };
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int a, KeyEvent e) { save.run(); return true; }
        });
        TextView ok = Ui.text(this, "Create", 15, Ui.TEXT, Ui.MED);
        Ui.openPrimary(ok);
        Ui.pressable(ok);
        ok.setPadding(Ui.dp(24), Ui.dp(12), Ui.dp(24), Ui.dp(12));
        ok.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { save.run(); } });
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-2, -2);
        ol.gravity = Gravity.END;
        ol.rightMargin = Ui.dp(20); ol.topMargin = Ui.dp(16);
        c.addView(ok, ol);
        Sheet.show(this, root, c, list).onDismiss(new Runnable() { public void run() { hideKeyboard(); endSelection(); } });
        et.requestFocus();
        et.postDelayed(new Runnable() { public void run() {
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(et, 0);
        } }, 250);
    }

    /** The sheet with everything a book can do. */
    void bookActions(final Store.Book b) { bookActions(b, false); }

    /** all: with everything under More shown from the start. */
    void bookActions(final Store.Book b, boolean all) {
        if (b == null) return;
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(bookHead(b));
        // the one main action: aurora pill, named for where the reader is
        String go = b.finished ? "Read again" : b.progress > 0.001f || (b.pos != null && !b.pos.isEmpty()) ? "Continue reading" : "Start reading";
        TextView open = Ui.primary(this, go);
        int room = Math.min(root.getWidth(), Ui.dp(Sheet.SHEET_MAX_DP)) - Ui.dp(40);
        // "Continue reading" is cut short on a small screen with large text; "Continue" says the same
        if (root.getWidth() > 0 && Ui.wants(open) + Ui.dp(30) > room) open.setText(go.substring(0, go.indexOf(' ')));
        Ui.leading(open, Ic.BOOK, Ui.INK, 20, 10).setContentDescription(go);
        open.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Sheet.dismissCurrent();
                // reading it again starts at the beginning; bookmarks and highlights stay
                if (b.finished) { b.finished = false; b.progress = 0; b.pos = ""; b.where = ""; st.save(); }
                open(b, null);
            }
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, Ui.dp(54));
        olp.setMargins(Ui.dp(20), 0, Ui.dp(20), Ui.dp(4));
        c.addView(open, olp);
        c.addView(Sheet.row(this, b.finished ? Ic.UNDO : Ic.CHECK, b.finished ? "Mark as unread" : "Mark as finished", Ui.TEXT, new View.OnClickListener() {
            public void onClick(View v) {
                Sheet.dismissCurrent();
                markFinished(Collections.singletonList(b), !b.finished);
            }
        }));
        c.addView(Sheet.row(this, Ic.LAYERS, "Collections", Ui.TEXT, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); collectionSheet(Collections.singletonList(b)); }
        }));
        c.addView(Sheet.row(this, Ic.EDIT, "Edit details", Ui.TEXT, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); editSheet(b); }
        }));
        c.addView(Sheet.row(this, b.linked() ? Ic.EYE_OFF : Ic.TRASH, b.linked() ? "Hide from library" : "Remove from library", b.linked() ? Ui.TEXT : Ui.DANGER, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); removeWithUndo(Collections.singletonList(b)); }
        }));
        // the rest opens right there
        Sheet.Fold more = new Sheet.Fold(this, Ic.MORE, "More", null);
        if ("epub".equals(b.fmt)) {
            String osub = cantOptimize(b) ? "Can't optimize: " + b.attention : null;
            more.put(Sheet.row(this, Ic.SPARK, "Optimize", osub, cantOptimize(b) ? Ui.LOW : Ui.TEXT, new View.OnClickListener() {
                public void onClick(View v) { Sheet.dismissCurrent(); optimizeBooks(Collections.singletonList(b), true); }
            }));
            if (b.optReport != null) more.put(Sheet.row(this, Ic.LIST, "Optimize report", Ui.TEXT, new View.OnClickListener() {
                public void onClick(View v) { Sheet.dismissCurrent(); reportSheet(Collections.singletonList(b), null); }
            }));
            if (b.problem != null) more.put(Sheet.row(this, Ic.NOTE, "Last file problem", Ui.LOW, new View.OnClickListener() {
                public void onClick(View v) {
                    Sheet.dismissCurrent();
                    String[] parts = b.problem.split("\n", 2);
                    showProblem(b, "Last file problem", parts[0], "Try the change again; if it keeps happening, copy the details and send them with the file to Claude.", parts.length > 1 ? parts[1] : null);
                }
            }));
            if (BookEdit.canUndo(this, b)) more.put(Sheet.row(this, Ic.UNDO, "Undo last file change", Ui.TEXT, new View.OnClickListener() {
                public void onClick(View v) { Sheet.dismissCurrent(); undoFileChange(b); }
            }));
            if (BookEdit.hasOriginal(this, b) && BookEdit.previous(this, b).exists()) more.put(Sheet.row(this, Ic.BACKUP, "Restore original file", Ui.TEXT, new View.OnClickListener() {
                public void onClick(View v) { Sheet.dismissCurrent(); restoreOriginal(b); }
            }));
        }
        more.put(Sheet.row(this, Ic.REFRESH, "Reload from file", Ui.TEXT, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); reloadFromFile(b); }
        }));
        if (b.linked()) more.put(Sheet.row(this, Ic.TRASH, "Delete file from folder", Ui.DANGER, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); confirmDeleteFiles(Collections.singletonList(b)); }
        }));
        more.open(all);
        c.addView(more);
        c.addView(bookFoot(b));
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        Sheet.show(this, root, sv, list);
    }

    /** The book sheet's hero: cover, title, author and place, and the glowing progress ring. */
    View bookHead(Store.Book b) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(this);
        head.setPadding(Ui.dp(20), Ui.dp(4), Ui.dp(20), Ui.dp(16));
        head.setGravity(Gravity.CENTER_VERTICAL);
        CoverView cv = new CoverView(this);
        cv.setRadius(8);
        cv.setShowProgress(false);
        cv.setBook(b);
        head.addView(cv, new LinearLayout.LayoutParams(Ui.dp(72), Ui.dp(108)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(16), 0, Ui.dp(10), 0);
        TextView t = Ui.heading(this, b.title, 19);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(Ui.wholeWords(t));
        String series = b.seriesLabel();
        String by = b.author != null && !b.author.isEmpty() ? b.author : b.kindLabel();
        TextView m = Ui.text(this, by, 14, Ui.TEXT2, Ui.REG);
        m.setSingleLine(true);
        m.setEllipsize(TextUtils.TruncateAt.END);
        m.setPadding(0, Ui.dp(6), 0, 0);
        col.addView(m);
        String place = b.finished ? "Finished" : b.where != null && !b.where.isEmpty() ? b.where : series != null ? series : b.progress > 0.001f || b.opened > 0 ? "" : "Not started";
        if (!place.isEmpty()) {
            TextView w = Ui.text(this, place, 14, b.finished ? Ui.OK : Ui.TEXT2, Ui.REG);
            w.setSingleLine(true);
            w.setEllipsize(TextUtils.TruncateAt.END);
            w.setPadding(0, Ui.dp(2), 0, 0);
            col.addView(w);
        }
        head.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!"pdf".equals(b.fmt) || b.progress > 0) {
            Ui.Ring ring = new Ui.Ring(this).percent(b.finished ? 1f : b.progress);
            ring.setContentDescription(Ui.pct(b.finished ? 1f : b.progress) + "% read");
            head.addView(ring, new LinearLayout.LayoutParams(Ui.dp(72), Ui.dp(72)));
        }
        box.addView(head);
        return box;
    }

    /** Small print at the foot of the book sheet: kind, size, and where the file lives. */
    View bookFoot(Store.Book b) {
        String series = b.seriesLabel();
        String origin = b.linked() ? "In " + folderName(b.folder) + (b.srcName != null ? " · " + b.srcName : "") : "Imported copy";
        String s = (series != null && b.where != null && !b.where.isEmpty() ? series + " · " : "") + b.kindLabel() + " · " + sizeText(b.size) + " · " + origin;
        TextView o = Ui.text(this, s, 12, Ui.TEXT3, Ui.REG);
        o.setGravity(Gravity.CENTER);
        o.setMaxLines(2);
        o.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        o.setPadding(Ui.dp(24), Ui.dp(2), Ui.dp(24), Ui.dp(8));
        return o;
    }

    /** Edit title / author / series / cover. */
    /** Opens the details editor. EPUB details are read straight from the file so the edit starts from what is really in it. */
    void editSheet(final Store.Book b) { editSheet(b, false); }

    void editSheet(final Store.Book b, boolean asked) {
        if (!"epub".equals(b.fmt)) { showEditor(b, b.details(), b.details()); return; }
        final Store.Folder ro = asked ? null : folderOf(b);
        if (ro != null && !canWrite(ro.uri)) {
            // without it the edit would only live in Folio
            askWrite(ro, new Runnable() { public void run() { editSheet(b, true); } }, new Runnable() { public void run() { editSheet(b, true); } });
            return;
        }
        new Thread(new Runnable() { public void run() {
            OpfMeta m = null;
            try (Docs.Handle hd = Docs.file(LibraryActivity.this, b); java.util.zip.ZipFile z = new java.util.zip.ZipFile(hd.file)) {
                m = OpfMeta.read(Xh.decode(EpubWriter.bytes(z, z.getEntry(EpubWriter.opfPath(z))))[0]);
            } catch (Throwable ignored) {}
            // what is in the file is the baseline; edits that only made it into Folio are shown and saved again
            final OpfMeta inFile = m != null ? m : b.details();
            final OpfMeta shown = b.edited ? b.details() : inFile;
            h.post(new Runnable() { public void run() { showEditor(b, shown, inFile); } });
        } }).start();
    }

    static String numText(float f) { return f > 0 ? (f == (int) f ? String.valueOf((int) f) : String.valueOf(f)) : ""; }

    /** One author line in the editor: name and remove. Its sort name goes into sorts, which is under More details. */
    View authorRow(final LinearLayout box, final LinearLayout sorts, String name, String sort) {
        final LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final EditText n = field("Name", name);
        final EditText s = field("Sort name", sort);
        s.setTextSize(14);
        n.setSelection(0);
        s.setSelection(0);
        n.setOnFocusChangeListener(new View.OnFocusChangeListener() { public void onFocusChange(View v, boolean has) {
            if (!has && s.getText().toString().trim().isEmpty() && !n.getText().toString().trim().isEmpty()) s.setText(OpfMeta.sortName(n.getText().toString()));
        } });
        row.setTag(new EditText[]{n, s});
        // a sort name nobody typed follows the name: it is out of sight, and an old one would stay behind
        n.addTextChangedListener(new TextWatcher() {
            String was;
            public void beforeTextChanged(CharSequence t, int a, int b, int c) { was = t.toString(); }
            public void onTextChanged(CharSequence t, int a, int b, int c) {}
            public void afterTextChanged(Editable t) {
                if (s.getText().toString().trim().equals(OpfMeta.sortName(was))) s.setText(OpfMeta.sortName(t.toString()));
            }
        });
        row.addView(n, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.bottomMargin = Ui.dp(8);
        sorts.addView(s, sl);
        ImageView x = new ImageView(this);
        x.setImageDrawable(new Ic(Ic.CLOSE, Ui.TEXT3));
        x.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(12));
        x.setBackground(Ui.ripple(null, 18));
        x.setContentDescription("Remove author");
        x.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { box.removeView(row); sorts.removeView(s); } });
        row.addView(x, new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(44)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Ui.dp(8);
        row.setLayoutParams(lp);
        return row;
    }

    TextView sectionLabel(String s) {
        TextView t = Ui.text(this, s.toUpperCase(Locale.ROOT), 10.5f, Ui.TEXT3, Ui.MED);
        t.setLetterSpacing(0.12f);
        t.setPadding(Ui.dp(2), Ui.dp(14), 0, Ui.dp(6));     // in line with the sheet's title
        return t;
    }

    /** old = the values to start from; inFile = what the book's file holds now (what a save is compared against). */
    void showEditor(final Store.Book b, final OpfMeta old, final OpfMeta inFile) {
        final boolean epub = "epub".equals(b.fmt);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(6));
        TextView title = Ui.h2(this, "Edit details", 16);
        title.setPadding(Ui.dp(2), Ui.dp(4), 0, Ui.dp(4));
        c.addView(title);
        TextView where = Ui.text(this, "Saved in Folio, not in the file", 12.5f, Ui.TEXT3, Ui.REG);
        where.setPadding(Ui.dp(2), 0, 0, Ui.dp(12));
        if (epub) title.setPadding(Ui.dp(2), Ui.dp(4), 0, Ui.dp(14)); else c.addView(where);
        LinearLayout coverRow = new LinearLayout(this);
        coverRow.setGravity(Gravity.CENTER_VERTICAL);
        CoverView cv = new CoverView(this);
        cv.setRadius(8);
        cv.setShowProgress(false);
        cv.setBook(b);
        coverRow.addView(cv, new LinearLayout.LayoutParams(Ui.dp(58), Ui.dp(87)));
        LinearLayout cbtn = new LinearLayout(this);
        cbtn.setOrientation(LinearLayout.VERTICAL);
        cbtn.setPadding(Ui.dp(16), 0, 0, 0);
        TextView change = Ui.text(this, "Change cover", 15, Ui.ACCENT, Ui.MED);
        change.setPadding(0, Ui.dp(12), 0, Ui.dp(12));
        change.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            coverTarget = b.id;
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            Sheet.dismissCurrent();
            try { startActivityForResult(i, REQ_COVER); } catch (Exception e) { Ui.toast(LibraryActivity.this, "No image picker available"); }
        } });
        cbtn.addView(change);
        if (b.customCover) {
            TextView reset = Ui.text(this, "Use the book's own cover", 14, Ui.TEXT2, Ui.MED);
            reset.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
            reset.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                Sheet.dismissCurrent();
                resetCover(b);
            } });
            cbtn.addView(reset);
        }
        coverRow.addView(cbtn, new LinearLayout.LayoutParams(0, -2, 1f));
        c.addView(coverRow);

        final EditText ti = field("Title", old.title);
        c.addView(labelled("Title", ti));
        c.addView(sectionLabel("Author"));
        final LinearLayout authors = new LinearLayout(this);
        authors.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout sorts = new LinearLayout(this);     // the sort names, in the order of the authors
        sorts.setOrientation(LinearLayout.VERTICAL);
        for (String[] a : old.authors) authors.addView(authorRow(authors, sorts, a[0], a[1] == null || a[1].isEmpty() ? OpfMeta.sortName(a[0]) : a[1]));
        if (old.authors.isEmpty()) authors.addView(authorRow(authors, sorts, "", ""));
        c.addView(authors);
        TextView add = Ui.text(this, "+ Add author", 14, Ui.ACCENT, Ui.MED);
        add.setPadding(Ui.dp(2), Ui.dp(14), Ui.dp(12), Ui.dp(14));
        add.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { authors.addView(authorRow(authors, sorts, "", "")); } });
        c.addView(add, new LinearLayout.LayoutParams(-2, -2));

        final EditText se = field("Series", old.series);
        final EditText nu = field("#", numText(old.seriesIndex));
        nu.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        LinearLayout sr = new LinearLayout(this);
        sr.addView(labelled("Series", se), new LinearLayout.LayoutParams(0, -2, 1f));
        sr.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(10), 1));
        LinearLayout nl = (LinearLayout) labelled("Number", nu);
        sr.addView(nl, new LinearLayout.LayoutParams(Math.max(Ui.dp(84), Ui.wants((TextView) nl.getChildAt(0))), -2));
        c.addView(sr);

        final LinearLayout rest = new LinearLayout(this);
        rest.setOrientation(LinearLayout.VERTICAL);
        rest.addView(sectionLabel("Sort name"));
        rest.addView(sorts);
        final EditText yr = field("e.g. 1818", old.year);
        yr.setInputType(InputType.TYPE_CLASS_NUMBER);
        final EditText la = field("e.g. en", old.language);
        LinearLayout yl = new LinearLayout(this);
        yl.addView(labelled("First published", yr), new LinearLayout.LayoutParams(0, -2, 1f));
        yl.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(10), 1));
        yl.addView(labelled("Language", la), new LinearLayout.LayoutParams(0, -2, 1f));
        rest.addView(yl);

        final EditText pu = field("Publisher", old.publisher);
        rest.addView(labelled("Publisher", pu));
        final EditText is = field("ISBN", old.isbn);
        is.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        rest.addView(labelled("ISBN", is));
        StringBuilder sj = new StringBuilder();
        for (String s : old.subjects) { if (sj.length() > 0) sj.append(", "); sj.append(s); }
        final EditText su = field("Fantasy, Adventure…", sj.toString());
        su.setSingleLine(false);
        su.setMaxLines(4);
        rest.addView(labelled("Subjects / tags · separate with commas", su));
        final EditText de = field("Description", old.description);
        de.setSingleLine(false);
        de.setMinLines(3);
        de.setMaxLines(8);
        de.setGravity(Gravity.TOP | Gravity.START);
        de.setTextSize(14);
        rest.addView(labelled("Description", de));

        // genre: Auto (from the subjects) / Fiction / Nonfiction
        final String[] genre = { b.genreUser ? (b.genre == null ? "auto" : b.genre) : "auto" };
        rest.addView(sectionLabel("Fiction or nonfiction"));
        final Ui.Seg seg = new Ui.Seg(this);   // the highlight slides to the choice
        final String[] gk = {"auto", Genre.FICTION, Genre.NONFICTION};
        String autoLabel = !b.genreUser && b.genre != null ? "Auto · " + Genre.label(b.genre) : "Auto";
        final String[] gn = {autoLabel, "Fiction", "Nonfiction"};
        final Runnable paint = new Runnable() { public void run() {
            for (int i = 0; i < seg.getChildCount(); i++) {
                if (gk[i].equals(genre[0])) seg.choose(i, true);
            }
        } };
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView t = Ui.text(this, gn[i], 13.5f, Ui.TEXT2, Ui.MED);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { genre[0] = gk[idx]; paint.run(); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, i == 0 ? 1.3f : 1f);
            if (i > 0) lp.leftMargin = Ui.dp(8);
            seg.addView(t, lp);
        }
        paint.run();
        rest.addView(seg);

        Sheet.Fold more = new Sheet.Fold(this, 0, "More details", null, rest);
        more.inside.setShowDividers(LinearLayout.SHOW_DIVIDER_NONE);
        more.setTag(null);          // fields, not a list: it stands on the sheet itself
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, -2);
        ml.topMargin = Ui.dp(8);
        c.addView(more, ml);

        TextView save = Ui.text(this, "Save", 15, Ui.TEXT, Ui.MED);
        save.setGravity(Gravity.CENTER);
        Ui.openPrimary(save);
        Ui.pressable(save);
        save.setPadding(Ui.dp(24), Ui.dp(13), Ui.dp(24), Ui.dp(13));
        save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            final OpfMeta now = old.copy();
            String t = ti.getText().toString().trim();
            if (!t.isEmpty()) now.title = t;
            now.authors.clear();
            for (int i = 0; i < authors.getChildCount(); i++) {
                EditText[] pair = (EditText[]) authors.getChildAt(i).getTag();
                String n = pair[0].getText().toString().trim();
                String s = pair[1].getText().toString().trim();
                if (!n.isEmpty()) now.authors.add(new String[]{n, OpfMeta.keepSort(inFile.authors, n, s)});
            }
            now.series = se.getText().toString().trim();
            now.seriesIndex = now.series.isEmpty() ? 0 : OpfMeta.num(nu.getText().toString().replace(',', '.'));
            String y = yr.getText().toString().trim();
            now.year = y.matches("\\d{1,4}") ? ("0000" + y).substring(y.length()) : y.isEmpty() ? "" : old.year;      // "975" is written 0975
            now.language = la.getText().toString().trim();
            now.publisher = pu.getText().toString().trim();
            now.isbn = is.getText().toString().replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
            now.description = de.getText().toString().trim();
            now.subjects.clear();
            now.subjects.addAll(OpfMeta.splitSubjects(su.getText().toString(), old.subjects));
            if ("auto".equals(genre[0])) {
                b.genreUser = false;
            } else {
                // the choice is also written as a subject, so it travels with the file
                b.genre = genre[0]; b.genreUser = true;
                String want = Genre.FICTION.equals(genre[0]) ? "Fiction" : "Nonfiction";
                for (int i = now.subjects.size() - 1; i >= 0; i--) if (now.subjects.get(i).matches("(?i)fiction|nonfiction|non-fiction")) now.subjects.remove(i);
                now.subjects.add(0, want);
            }
            if (!b.genreUser) b.genre = Genre.classify(now.subjects);
            hideKeyboard();
            Sheet.dismissCurrent();
            boolean changed = !sameDetails(inFile, now);
            b.setDetails(now);
            if (epub && changed) {
                saveDetailsToFile(b, inFile, now);
            } else {
                if (changed) b.edited = true;
                st.save();
                refresh(true);
            }
        } });
        Ui.pressable(save);
        // Save is the gradient; Cancel stays visible beside it as quiet text (it closes without saving, as asked)
        LinearLayout acts = new LinearLayout(this);
        acts.setGravity(Gravity.CENTER_VERTICAL);
        TextView cancel = Ui.quiet(this, "Cancel");
        cancel.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { hideKeyboard(); Sheet.dismissCurrent(); } });
        // on a small screen or with large text Cancel takes the width its word needs, and Save the rest
        cancel.setPadding(Ui.dp(8), 0, Ui.dp(8), 0);
        int need = Ui.wants(cancel), share = Math.round((Math.min(root.getWidth(), Ui.dp(Sheet.SHEET_MAX_DP)) - Ui.dp(52)) / 2.4f);
        acts.addView(cancel, need > share ? new LinearLayout.LayoutParams(need, -2) : new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams svl = new LinearLayout.LayoutParams(0, -2, 1.4f);
        svl.leftMargin = Ui.dp(12);
        acts.addView(save, svl);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = Ui.dp(18);
        c.addView(acts, sl);
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        final String[] genreAtOpen = {genre[0]};
        Sheet.show(this, root, sv, list).onDismiss(new Runnable() { public void run() { hideKeyboard(); } })
                .guard(new java.util.function.BooleanSupplier() { public boolean getAsBoolean() { return !genreAtOpen[0].equals(genre[0]); } });
    }

    static boolean sameDetails(OpfMeta a, OpfMeta b) {
        return a.title.equals(b.title) && OpfMeta.sameAuthors(a.authors, b.authors) && a.series.equals(b.series) && a.seriesIndex == b.seriesIndex
                && a.year.equals(b.year) && a.isbn.equals(b.isbn) && a.publisher.equals(b.publisher) && a.language.equals(b.language)
                && a.description.equals(b.description) && a.subjects.equals(b.subjects);
    }

    View labelled(String label, EditText et) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(this, label.toUpperCase(Locale.ROOT), 10.5f, Ui.TEXT3, Ui.MED);
        t.setLetterSpacing(0.12f);
        t.setPadding(Ui.dp(2), Ui.dp(14), 0, Ui.dp(6));
        l.addView(t);
        l.addView(et, new LinearLayout.LayoutParams(-1, -2));
        et.setSelection(0);     // a long title shows its start, not its end
        return l;
    }

    /** Writes edited details into the EPUB in the background; on success the file is the source of truth again. */
    void saveDetailsToFile(final Store.Book b, final OpfMeta old, final OpfMeta now) {
        showBusy("Saving to the book file…");
        refresh(true);
        Steady.run(this, "Saving to the book file", new Runnable() { public void run() {
            final String err = BookEdit.saveDetails(LibraryActivity.this, b, old, now);
            if (err == null) {
                b.edited = false; b.problem = null;
                try { Importer.describe(LibraryActivity.this, b); } catch (Throwable ignored) {}
            } else b.edited = true;
            st.save();
            h.post(new Runnable() { public void run() {
                hideBusy();
                refresh(true);
                if (err == null) undoToast(b, "Saved to the book file");
                else fileProblem(b, "your changes", err);
            } });
        } });
    }

    /** Explains, in a sheet that stays up, why something was kept in Folio instead of written into the book file. */
    void fileProblem(final Store.Book b, String what, String err) {
        String tip;
        if (err.equals(BookEdit.BUSY)) tip = "Another change to this book (probably Optimize, which runs when books are added) was still running. Wait a moment, then try again.";
        else if (err.contains("isn't allowed") || err.contains("didn't allow")) tip = "Folio only has permission to read this folder. Open Settings → Linked folders and tap “Allow changes” under the folder, then try once more.";
        else if (err.contains("image couldn't be read")) tip = "Folio couldn't open that picture. Try a JPEG or PNG version of it.";
        else if (err.contains("open")) tip = "Close the book, then try again from the library.";
        else if (err.contains("only EPUB")) tip = "Only EPUB files can be changed. For this file type Folio keeps the change itself.";
        else if (err.contains("writing failed")) tip = "The folder refused the new file partway. Check free space, then try again. If the book looks wrong, use “Undo last file change” in its menu.";
        else tip = "Something in how this EPUB is built stopped Folio from rebuilding it. Try Optimize on it (it may be flagged “Can't optimize”), or send the file to Claude along with the details below.";
        final String detail = BookEdit.lastDetail;
        b.problem = "Couldn't write " + what + " into the file: " + err + "." + (detail != null ? "\n" + detail : "");
        st.save();
        showProblem(b, "Saved in Folio only", "Folio couldn't write " + what + " into “" + ellip(b.title, 40) + "”: " + err + ". It is kept in Folio, so you see it here, but other apps won't.", tip, detail);
    }

    void showProblem(final Store.Book b, String title, String msg, String tip, final String detail) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Sheet.title(this, title));
        TextView m = Ui.text(this, msg, 14, Ui.TEXT, Ui.REG);
        m.setPadding(Ui.dp(22), 0, Ui.dp(22), Ui.dp(10));
        c.addView(m);
        if (tip != null) {
            TextView t = Ui.text(this, tip, 13.5f, Ui.TEXT2, Ui.REG);
            t.setPadding(Ui.dp(22), 0, Ui.dp(22), Ui.dp(10));
            c.addView(t);
        }
        if (detail != null) {
            TextView d = Ui.text(this, detail, 12, Ui.TEXT3, Ui.REG);
            d.setTextIsSelectable(true);
            d.setPadding(Ui.dp(22), 0, Ui.dp(22), Ui.dp(8));
            c.addView(d);
            c.addView(Sheet.row(this, Ic.NOTE, "Copy details", "To paste to Claude", Ui.TEXT, new View.OnClickListener() {
                public void onClick(View v) {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Folio", "Folio " + b.title + " — " + detail));
                    Ui.toast(LibraryActivity.this, "Copied");
                }
            }));
        }
        c.addView(Sheet.row(this, Ic.CHECK, "OK", Ui.ACCENT, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); }
        }));
        Sheet.show(this, root, c, list);
    }

    /** A toast-like bar with an Undo button for the change just made to a book's file. */
    void undoToast(final Store.Book b, String msg) {
        showUndoBar(msg, new Runnable() { public void run() { undoFileChange(b); } });
    }

    /** After an earlier file came back: a book Optimize had changed isn't optimized again by itself. One it never saw still can be. */
    static void putBack(Store.Book b, String report) {
        if (b.opt <= 0 && b.optReport == null) return;
        b.optReport = report;
        b.opt = EpubOptimizer.VERSION;
    }

    void undoFileChange(final Store.Book b) {
        showBusy("Putting the earlier file back…");
        Steady.run(this, "Putting the earlier file back", new Runnable() { public void run() {
            final String err = BookEdit.undo(LibraryActivity.this, b);
            if (err == null) {
                b.edited = false; b.customCover = false;
                putBack(b, "Undone: the earlier file is back");
                try { Importer.describe(LibraryActivity.this, b); } catch (Throwable ignored) {}
            }
            st.save();
            h.post(new Runnable() { public void run() {
                hideBusy();
                refresh(true);
                Ui.toast(LibraryActivity.this, err == null ? "Undone" : "Couldn't undo — " + err);
            } });
        } });
    }

    void restoreOriginal(final Store.Book b) {
        showBusy("Restoring the original…");
        Steady.run(this, "Restoring the original", new Runnable() { public void run() {
            final String err = BookEdit.restoreOriginal(LibraryActivity.this, b);
            if (err == null) {
                b.edited = false; b.customCover = false;
                putBack(b, "Restored to the original file");
                try { Importer.describe(LibraryActivity.this, b); } catch (Throwable ignored) {}
            }
            st.save();
            h.post(new Runnable() { public void run() {
                hideBusy();
                refresh(true);
                Ui.toast(LibraryActivity.this, err == null ? "Original restored" : "Couldn't restore — " + err);
            } });
        } });
    }

    // ---------------- optimize ----------------
    /** The Optimize run in progress (main thread only), or null. */
    OptRun optRun;

    /** Optimizes the given books in the background, with a progress card and Stop, then shows what changed. */
    void optimizeBooks(List<Store.Book> books, final boolean force) {
        if (optRun != null) { Ui.toast(this, "Optimize is already running"); return; }
        final List<Store.Book> todo = new ArrayList<>();
        for (Store.Book b : books) if ("epub".equals(b.fmt) && !b.missing) todo.add(b);
        if (todo.isEmpty()) { Ui.toast(this, "Optimize works on EPUB books"); return; }
        final Store.Folder ro = readOnlyFolder(todo);
        if (ro != null) {
            final List<Store.Book> again = new ArrayList<>(todo);
            askWrite(ro, new Runnable() { public void run() { optimizeBooks(again, force); } }, null);
            return;
        }
        endSelection();
        final OptRun run = new OptRun(todo.size());
        optRun = run;
        run.showCard();
        Steady.run(this, "Optimizing books", new Runnable() { public void run() {
            final Set<String> changed = new HashSet<>();
            final List<Store.Book> done = new ArrayList<>();
            for (int i = 0; i < todo.size() && !run.stop; i++) {
                Store.Book b = todo.get(i);
                run.book(i, b.title);
                EpubOptimizer.Report r = BookEdit.optimize(LibraryActivity.this, b, force, run);
                if (r.stopped) break;
                done.add(b);
                if (r.changed) {
                    changed.add(b.id);
                    b.edited = false;
                    try { Importer.describe(LibraryActivity.this, b); } catch (Throwable ignored) {}
                }
                if (i % 5 == 4) st.save();
            }
            st.save();
            final int left = todo.size() - done.size();
            h.post(new Runnable() { public void run() {
                run.hideCard();
                optRun = null;
                refresh(true);
                if (done.isEmpty()) Ui.toast(LibraryActivity.this, "Stopped — nothing was changed");
                else reportSheet(done, changed, left);
            } });
        } });
    }

    /**
     * One Optimize run: the glass card at the bottom (which book, which step, a bar for the whole run, and Stop), and
     * the optimizer's progress. The optimizer calls at() on its own thread; the card catches up at most ten times a
     * second, so a run with thousands of pictures costs the screen nothing.
     */
    final class OptRun implements EpubOptimizer.Progress {
        final int n;
        volatile boolean stop;
        volatile int k;
        volatile String title = "", what = "";
        volatile float done;
        private boolean posted;                 // an update is waiting on the main thread
        LinearLayout card;
        TextView head, name, step, stopBtn;
        Ui.AuroraBar bar;

        OptRun(int n) { this.n = n; }

        /** Book k (from 0) starts. Optimizing thread. */
        void book(int k, String title) {
            this.k = k; this.title = title == null ? "" : title; this.what = "Starting"; this.done = 0;
            post();
        }

        public void at(String what, float done) { this.what = what; this.done = done; post(); }

        public boolean stopped() { return stop; }

        private void post() {
            synchronized (this) { if (posted) return; posted = true; }
            h.postDelayed(update, 100);
        }

        final Runnable update = new Runnable() { public void run() {
            synchronized (OptRun.this) { posted = false; }
            if (card == null) return;
            head.setText(n == 1 ? "Optimizing" : "Optimizing " + (k + 1) + " of " + n);
            name.setText(title);
            step.setText(stop ? "Stopping after this step…" : what);
            bar.setValue((k + done) / n);
        } };

        void showCard() {
            card = new LinearLayout(LibraryActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Ui.floating(Ui.R_CARD));
            card.setElevation(Ui.dp(12));
            card.setPadding(Ui.dp(20), Ui.dp(14), Ui.dp(14), Ui.dp(12));
            // just the count and the bar; a tap shows which book it is on and what it is doing
            card.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                boolean show = name.getVisibility() != View.VISIBLE;
                name.setVisibility(show ? View.VISIBLE : View.GONE);
                step.setVisibility(show ? View.VISIBLE : View.GONE);
                card.setStateDescription(show ? "Details shown" : "Details hidden");
            } });
            card.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                    // what stands on the card, and the end of the list, move with its height
                    if (b - t != ob - ot && ob != ot) h.post(new Runnable() { public void run() { if (card != null) { applyListPadding(); stack(); } } });
                }
            });
            LinearLayout top = new LinearLayout(LibraryActivity.this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout col = new LinearLayout(LibraryActivity.this);
            col.setOrientation(LinearLayout.VERTICAL);
            head = Ui.text(LibraryActivity.this, n == 1 ? "Optimizing" : "Optimizing 1 of " + n, 15, Ui.TEXT, Ui.SEMI);
            Ui.oneLine(head, 0.6f);
            col.addView(head, new LinearLayout.LayoutParams(-1, -2));
            name = Ui.text(LibraryActivity.this, "", 13.5f, Ui.TEXT2, Ui.REG);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(0, Ui.dp(2), 0, 0);
            col.addView(name);
            step = Ui.text(LibraryActivity.this, "Starting", 13.5f, Ui.TEXT3, Ui.REG);
            step.setMaxLines(getResources().getConfiguration().fontScale > 1.6f ? 2 : 1);
            step.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(step);
            name.setVisibility(View.GONE);
            step.setVisibility(View.GONE);
            top.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
            stopBtn = Ui.small(LibraryActivity.this, "Stop");
            stopBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                if (stop) return;
                stop = true;                    // the optimizer stops at its next step and leaves that book as it was
                stopBtn.setText("Stopping…");
                stopBtn.setEnabled(false);
                stopBtn.setAlpha(0.6f);
                step.setText("Stopping after this step…");
            } });
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
            slp.setMargins(Ui.dp(12), 0, 0, 0);
            top.addView(stopBtn, slp);
            card.addView(top);
            bar = new Ui.AuroraBar(LibraryActivity.this).tight(0);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
            blp.setMargins(0, Ui.dp(10), Ui.dp(6), Ui.dp(4));
            card.addView(bar, blp);
            root.addView(card, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            stack();
            applyListPadding();
            card.setAlpha(0f);
            card.setTranslationY(Ui.dp(24));
            card.animate().alpha(1f).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
        }

        void hideCard() {
            h.removeCallbacks(update);
            final View c = card;
            card = null;
            if (c == null) return;
            applyListPadding();
            stack();
            c.animate().alpha(0f).translationY(Ui.dp(16)).setDuration(200).withEndAction(new Runnable() {
                public void run() { root.removeView(c); } }).start();
        }
    }

    /** What Optimize did to each book, with Undo. changed = ids changed in the run just finished (null when viewing later). */
    /** A status: a dot and the word in the status colour, 12 semibold (Moonglass sk-status). */
    TextView statusPill(String s, int color) {
        TextView t = Ui.text(this, s, 12, color, Ui.SEMI);
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(color);
        dot.setBounds(0, 0, Ui.dp(8), Ui.dp(8));
        t.setCompoundDrawables(dot, null, null, null);
        t.setCompoundDrawablePadding(Ui.dp(6));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(0, Ui.dp(4), 0, Ui.dp(4));
        return t;
    }

    /** The size line of a report ("4.6 MB → 1.5 MB"), or null. */
    static String sizeLine(String rep) {
        if (rep == null) return null;
        for (String line : rep.split("\n")) if (line.startsWith("Size: ")) return line.substring(6);
        return null;
    }

    /**
     * The Optimize report as a scoreboard: how many books changed, were already fine, or couldn't be optimized,
     * then one row per book (title, size before → after, status). Tap a row for what changed and its Undo.
     */
    void reportSheet(final List<Store.Book> books, final Set<String> changed) { reportSheet(books, changed, 0); }

    /** left: books a stopped run didn't get to (they are offered again next time). */
    void reportSheet(final List<Store.Book> books, final Set<String> changed, int left) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Sheet.title(this, "Optimize report"));
        if (left > 0) {
            TextView sn = Ui.text(this, "Stopped early. " + left + (left == 1 ? " book wasn't" : " books weren't") + " optimized and stay as they were.", 13.5f, Ui.TEXT2, Ui.REG);
            sn.setPadding(Ui.dp(22), 0, Ui.dp(22), Ui.dp(10));
            c.addView(sn);
        }
        int nChanged = 0, nFine = 0, nAttn = 0, nKept = 0;
        final int[] kind = new int[books.size()];   // 0 fine, 1 changed, 2 can't optimize, 3 kept the original
        for (int i = 0; i < books.size(); i++) {
            Store.Book b = books.get(i);
            String rep = b.optReport;
            if (b.attention != null) kind[i] = 2;
            else if (rep != null && rep.startsWith("Kept the original")) kind[i] = 3;
            else if (changed != null ? changed.contains(b.id) : rep != null && !rep.startsWith("Already") && !rep.startsWith("Undone") && !rep.startsWith("Restored")) kind[i] = 1;
            else kind[i] = 0;
            if (kind[i] == 1) nChanged++; else if (kind[i] == 2) nAttn++; else if (kind[i] == 3) nKept++; else nFine++;
        }
        if (books.size() > 1) {
            // scoreboard: three (or four) counts side by side in one glass card
            LinearLayout board = new LinearLayout(this);
            board.setBackground(Ui.glassCard(14));
            board.setPadding(Ui.dp(8), Ui.dp(14), Ui.dp(8), Ui.dp(14));
            String[] labels = {"Changed", "Already fine", "Can't optimize", "Kept as is"};
            int[] counts = {nChanged, nFine, nAttn, nKept};
            for (int k = 0; k < 4; k++) {
                if (k == 3 && nKept == 0) continue;
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                TextView n = Ui.tabular(Ui.text(this, String.valueOf(counts[k]), 37, k >= 2 && counts[k] > 0 ? Ui.LOW : Ui.TEXT, Ui.LIGHT));
                n.setGravity(Gravity.CENTER);
                n.setIncludeFontPadding(false);
                cell.addView(n);
                TextView l = Ui.text(this, Ui.titleCase(labels[k]), 13.5f, Ui.TEXT2, Ui.REG);
                l.setGravity(Gravity.CENTER);
                l.setPadding(0, Ui.dp(6), 0, 0);
                cell.addView(l);
                board.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
            }
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
            blp.setMargins(Ui.dp(20), Ui.dp(4), Ui.dp(20), Ui.dp(12));
            c.addView(board, blp);
        }
        final List<Store.Book> undoable = new ArrayList<>();
        LinearLayout list = Ui.glassList(this);
        // several books: one line each, and those that needed nothing together under one line
        boolean lines = books.size() > 1, big = getResources().getConfiguration().fontScale > 1.4f;
        Sheet.Fold fine = new Sheet.Fold(this, 0, "Already fine", String.valueOf(nFine));
        for (int i = 0; i < books.size(); i++) {
            final Store.Book b = books.get(i);
            final LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            LinearLayout head = new LinearLayout(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setMinimumHeight(Ui.dp(lines ? 50 : 60));
            head.setPadding(0, Ui.dp(lines ? 6 : 10), 0, Ui.dp(lines ? 6 : 10));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView tt = Ui.text(this, b.title, 15, Ui.TEXT, Ui.MED);
            tt.setSingleLine(true);
            tt.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(tt);
            String rep = b.optReport == null ? "Not optimized yet" : b.optReport;
            String first = rep.split("\n")[0];
            if (first.startsWith("Needs attention: ")) first = first.substring(17);
            else if (first.startsWith("Kept the original: ")) first = first.substring(19);
            String sz = sizeLine(rep);
            TextView sub = Ui.text(this, kind[i] == 1 && sz != null ? sz : kind[i] == 0 ? (b.optReport == null ? "Not optimized yet" : "Nothing to change") : first, 13.5f, Ui.TEXT2, Ui.REG);
            sub.setMaxLines(getResources().getConfiguration().fontScale > 1.6f ? 3 : 1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setPadding(0, Ui.dp(3), 0, 0);
            if (!lines) col.addView(sub);
            head.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
            if (lines && (kind[i] != 0 || b.optReport == null)) {
                TextView end = Ui.text(this, kind[i] == 1 ? (sz != null ? sz : "Changed") : kind[i] == 2 ? "Can't optimize" : kind[i] == 3 ? "Kept as is" : "Not optimized yet", 13.5f, kind[i] >= 2 ? Ui.LOW : Ui.TEXT2, Ui.REG);
                if (big) { end.setPadding(0, Ui.dp(3), 0, 0); col.addView(end); }
                else {
                    end.setSingleLine(true);
                    LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-2, -2);
                    elp.leftMargin = Ui.dp(10);
                    head.addView(end, elp);
                }
            }
            View pill = lines ? null : kind[i] == 1 ? statusPill(sz != null && smaller(sz) ? "Smaller" : "Changed", Ui.OK)
                    : kind[i] == 2 ? statusPill("Can't Optimize", Ui.LOW)
                    : kind[i] == 3 ? statusPill("Kept as is", Ui.LOW) : null;
            if (pill != null) {
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
                plp.setMargins(Ui.dp(10), 0, 0, 0);
                head.addView(pill, plp);
            }
            item.addView(head);
            // what changed, shown when the row is tapped (open from the start for a single book)
            final LinearLayout more = new LinearLayout(this);
            more.setOrientation(LinearLayout.VERTICAL);
            more.setPadding(0, 0, 0, Ui.dp(12));
            for (String line : rep.split("\n")) {
                if (line.startsWith("Size: ")) continue;
                boolean warn = line.startsWith("Needs attention") || line.startsWith("Kept the original");
                boolean kept = line.startsWith("Left as is: ");     // safe-steps books: what stayed as it was
                if (line.startsWith("Needs attention: ")) line = "Can't optimize: " + line.substring(17);
                TextView l = Ui.text(this, (warn ? "" : "•  ") + line, 13, warn ? Ui.LOW : kept ? Ui.TEXT3 : Ui.TEXT2, Ui.REG);
                l.setPadding(0, Ui.dp(4), 0, 0);
                more.addView(l);
            }
            boolean justChanged = changed != null && changed.contains(b.id);
            boolean canUndo = (changed == null || justChanged) && BookEdit.canUndo(this, b);
            if (canUndo) {
                undoable.add(b);
                TextView u = Ui.small(this, "Undo");
                Ic ui = new Ic(Ic.UNDO, Ui.TEXT);
                ui.setBounds(0, 0, Ui.dp(16), Ui.dp(16));
                u.setCompoundDrawables(ui, null, null, null);
                u.setCompoundDrawablePadding(Ui.dp(6));
                u.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { Sheet.dismissCurrent(); undoFileChange(b); } });
                LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(-2, Ui.dp(40));
                ulp.setMargins(0, Ui.dp(10), 0, 0);
                more.addView(u, ulp);
            }
            more.setVisibility(books.size() == 1 ? View.VISIBLE : View.GONE);
            item.addView(more);
            Ui.pressable(head);
            head.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                more.setVisibility(more.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            } });
            if (lines && kind[i] == 0) fine.put(item); else list.addView(item);
        }
        if (lines && nFine > 0) list.addView(fine);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
        llp.setMargins(Ui.dp(20), 0, Ui.dp(20), Ui.dp(8));
        c.addView(list, llp);
        if (undoable.size() > 1 && changed != null) {
            TextView ua = Ui.leading(Ui.small(this, "Undo all " + undoable.size()), Ic.UNDO, Ui.TEXT, 18, 8);
            ua.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { Sheet.dismissCurrent(); undoAll(undoable); }
            });
            LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(-1, Ui.dp(48));
            ulp.setMargins(Ui.dp(20), Ui.dp(4), Ui.dp(20), 0);
            c.addView(ua, ulp);
        }
        TextView note = Ui.text(this, "Originals are kept " + (st.keepOriginals() == 0 ? "until you clear them" : "for " + st.keepOriginals() + " days") + " (Settings).", 12, Ui.TEXT3, Ui.REG);
        note.setGravity(Gravity.CENTER);
        note.setPadding(Ui.dp(22), Ui.dp(10), Ui.dp(22), Ui.dp(10));
        c.addView(note);
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        Sheet.show(this, root, sv, this.list);
    }

    /** True when a size line ("4.6 MB → 1.5 MB") went down. */
    static boolean smaller(String sz) {
        String[] p = sz.split(" → ");
        return p.length == 2 && bytesOf(p[1]) < bytesOf(p[0]);
    }

    static double bytesOf(String s) {
        try {
            String[] p = s.trim().split(" ");
            double v = Double.parseDouble(p[0].replace(",", "."));
            String u = p.length > 1 ? p[1] : "B";
            return u.startsWith("G") ? v * 1e9 : u.startsWith("M") ? v * 1e6 : u.startsWith("K") || u.startsWith("k") ? v * 1e3 : v;
        } catch (Exception e) { return 0; }
    }

    void undoAll(final List<Store.Book> books) {
        showBusy("Undoing…");
        Steady.run(this, "Putting earlier files back", new Runnable() { public void run() {
            int ok = 0;
            for (Store.Book b : books) {
                if (BookEdit.undo(LibraryActivity.this, b) != null) continue;
                ok++;
                b.edited = false; b.customCover = false;
                putBack(b, "Undone: the earlier file is back");
                try { Importer.describe(LibraryActivity.this, b); } catch (Throwable ignored) {}
            }
            st.save();
            final int n = ok;
            h.post(new Runnable() { public void run() { hideBusy(); refresh(true); Ui.toast(LibraryActivity.this, n + (n == 1 ? " book" : " books") + " put back"); } });
        } });
    }

    /** Asks before optimizing every EPUB that hasn't been through it yet. */
    void confirmOptimizeAll() {
        final List<Store.Book> all = new ArrayList<>();
        synchronized (st) { for (Store.Book b : st.books) if (b.shown() && "epub".equals(b.fmt) && b.opt < EpubOptimizer.VERSION) all.add(b); }
        if (all.isEmpty()) { Ui.toast(this, "Every EPUB is already optimized"); return; }
        Sheet.confirm(this, root, list, "Optimize " + all.size() + (all.size() == 1 ? " book?" : " books?"),
                "Cleans up each book and shrinks its pictures. Your place and highlights stay, and you can undo it.",
                "Optimize", false, new Runnable() { public void run() { optimizeBooks(all, false); } }, "Cancel", null);
    }

    /** Re-reads a book's details and cover from its file, dropping Folio-only edits. */
    void reloadFromFile(final Store.Book b) {
        showBusy("Reading the file…");
        new Thread(new Runnable() { public void run() {
            final boolean ok = ownCover(b, true);
            h.post(new Runnable() { public void run() { hideBusy(); refresh(false); Ui.toast(LibraryActivity.this, ok ? "Reloaded from the file" : "Couldn't read the file, so nothing was changed"); } });
        } }).start();
    }

    /**
     * Goes back to the cover in the book's file (and, with details, to its title, author and so on). When the file
     * can't be read, everything stays as it was. Off the main thread.
     */
    boolean ownCover(Store.Book b, boolean details) {
        String cover = b.cover;
        boolean custom = b.customCover, edited = b.edited;
        if (details) b.edited = false;
        b.customCover = false; b.cover = null;
        boolean ok = true;
        try { Importer.describe(LibraryActivity.this, b); } catch (Throwable t) { ok = false; }
        if (!ok) { b.edited = edited; b.customCover = custom; b.cover = cover; }
        else if (custom && cover != null && !cover.equals(b.cover)) new File(cover).delete();
        st.save();
        return ok;
    }

    /** Re-reads every book's details and cover (keeps your Folio-only edits). */
    void rereadAll() {
        final List<Store.Book> all = new ArrayList<>();
        synchronized (st) { for (Store.Book b : st.books) if (b.shown() && !b.missing) all.add(b); }
        showBusy("Re-reading books…");
        Steady.run(this, "Re-reading books", new Runnable() { public void run() {
            int bad = 0;
            for (int i = 0; i < all.size(); i++) {
                Store.Book b = all.get(i);
                try { Importer.describe(LibraryActivity.this, b); } catch (Throwable t) { bad++; }
                if (i % 8 == 7) {
                    final String m = "Re-reading " + (i + 1) + " of " + all.size() + "…";
                    h.post(new Runnable() { public void run() { showBusy(m); refresh(false); } });
                }
            }
            st.save();
            final String m = bad == 0 ? "All books re-read" : bad + (bad == 1 ? " book" : " books") + " of " + all.size() + " couldn't be read and stay as they were";
            h.post(new Runnable() { public void run() { hideBusy(); refresh(false); Ui.toast(LibraryActivity.this, m); } });
        } });
    }

    void resetCover(final Store.Book b) {
        new Thread(new Runnable() { public void run() {
            final boolean ok = ownCover(b, false);
            h.post(new Runnable() { public void run() { refresh(false); if (!ok) Ui.toast(LibraryActivity.this, "Couldn't read the file, so the cover stays"); } });
        } }).start();
    }

    void setCover(final String id, final Uri image) {
        Steady.run(this, "Saving the cover", new Runnable() { public void run() {
            final Store.Book b = st.byId(id);
            if (b == null) return;
            try (InputStream in = getContentResolver().openInputStream(image)) {
                byte[] data = Store.readAll(in);
                String problem = null;
                if ("epub".equals(b.fmt)) {
                    // the new cover replaces the old one inside the EPUB
                    final String err = BookEdit.saveCover(LibraryActivity.this, b, data);
                    if (err == null) {
                        String oldCustom = b.customCover ? b.cover : null;
                        b.customCover = false; b.cover = null; b.problem = null;
                        try { Importer.describe(LibraryActivity.this, b); } catch (Throwable ignored) {}
                        if (oldCustom != null && !oldCustom.equals(b.cover)) new File(oldCustom).delete();
                        st.save();
                        h.post(new Runnable() { public void run() { refresh(false); undoToast(b, "Cover saved to the book file"); } });
                        return;
                    }
                    problem = err;
                }
                File f = new File(st.coversDir(), b.id + "-c" + Long.toString(System.currentTimeMillis(), 36) + ".jpg");
                if (!Importer.saveCover(data, f)) throw new IOException("bad image");
                String old = b.cover;
                b.cover = f.getPath();
                b.customCover = true;
                st.save();
                if (old != null && !old.equals(b.cover)) new File(old).delete();
                final String err = problem;
                h.post(new Runnable() { public void run() {
                    refresh(false);
                    if (err != null) fileProblem(b, "the cover", err);      // it is kept in Folio, and the sheet says why only there
                    else Ui.toast(LibraryActivity.this, "Cover updated");
                } });
            } catch (Throwable e) {
                h.post(new Runnable() { public void run() { Ui.toast(LibraryActivity.this, "Couldn't use that image"); } });
            }
        } });
    }

    String folderName(String uri) {
        if (uri == null) return "a linked folder";
        for (Store.Folder f : st.folders()) if (f.uri.equals(uri)) return f.name;
        return "a linked folder";
    }

    // ---------------- settings ----------------
    /** Set when a palette change recreates the library, so Settings opens again where it was. */
    static boolean reopenSettings;

    void settingsSheet() {
        final LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Sheet.title(this, "Settings"));

        // Duskfall has one palette: no theme picker (the Moonglass palette setting is gone; its stored value is ignored)
        // one list, one line each; what a line holds opens right under it
        c.addView(Sheet.toggleRow(this, "Continue reading card", null, st.showPill(), new Sheet.OnToggle() {
            public void toggled(boolean on) { st.put("pill", on); if (on) st.put("pill_dismissed", ""); updateHero(); } }));
        c.addView(Sheet.toggleRow(this, "Optimize new books", null, st.autoOptimize(), new Sheet.OnToggle() {
            public void toggled(boolean on) { st.put("auto_optimize", on); } }));
        c.addView(keepOriginalsControls());
        c.addView(Sheet.rowTo(this, 0, "Filters & shelves", null, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); shelvesSheet(); }
        }));
        int hidden = st.hiddenCount();
        if (hidden > 0) {
            c.addView(Sheet.row(this, 0, "Show " + hidden + " hidden " + (hidden == 1 ? "book" : "books"), Ui.TEXT, new View.OnClickListener() {
                public void onClick(View v) { st.unhideAll(); Sheet.dismissCurrent(); refresh(true); }
            }));
        }

        final List<Store.Folder> folders = st.folders();
        boolean locked = false;
        for (Store.Folder f : folders) if (!canWrite(f.uri)) locked = true;
        Sheet.Fold links = new Sheet.Fold(this, 0, "Linked folders", folders.isEmpty() ? "None" : locked ? "Read only" : String.valueOf(folders.size()));
        for (final Store.Folder f : folders) links.put(folderRow(f));
        links.put(Sheet.row(this, Ic.PLUS, "Link a folder", Ui.ACCENT, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); pickFolder(); }
        }));
        int imported = st.importedCount();
        if (imported > 0) {
            TextView info = Ui.text(this, imported + (imported == 1 ? " imported copy" : " imported copies") + " · " + sizeText(st.importedBytes())
                    + ". A copy of a book that is also in a linked folder is swapped for the original.", 12.5f, Ui.TEXT3, Ui.REG);
            info.setLineSpacing(Ui.dp(3), 1f);
            info.setPadding(0, Ui.dp(12), 0, Ui.dp(12));
            links.put(info);
        }
        c.addView(links);
        if (!folders.isEmpty()) {
            long last = Sync.lastRun();
            c.addView(Sheet.rowTo(this, 0, "Check for new books", Sync.isRunning() ? "Checking…" : last == 0 ? "" : ago(last), new View.OnClickListener() {
                public void onClick(View v) {
                    Sheet.dismissCurrent();
                    if (Sync.start(LibraryActivity.this, true)) { showBusy("Checking folders…"); updateCount(); }
                }
            }));
        }

        final String bdir = st.prefs.getString("backup_dir", null);
        long lastB = st.prefs.getLong("last_backup", 0);
        Sheet.Fold backup = new Sheet.Fold(this, 0, "Backup", bdir == null ? "Off" : "Daily");
        backup.put(Sheet.row(this, Ic.BACKUP, "Back up now", bdir == null ? null : "To “" + st.prefs.getString("backup_dir_name", "folder") + "”" + (lastB > 0 ? " · last " + ago(lastB) : ""), Ui.TEXT, new View.OnClickListener() {
            public void onClick(View v) { Sheet.dismissCurrent(); backupNow(); }
        }));
        backup.put(Sheet.toggleRow(this, "Daily auto-backup", null, bdir != null, new Sheet.OnToggle() {
            public void toggled(boolean on) {
                if (on) {
                    Sheet.dismissCurrent();
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    try { startActivityForResult(i, REQ_BACKUP_DIR); } catch (Exception e) { Ui.toast(LibraryActivity.this, "No folder picker available"); }
                } else {
                    String d = st.prefs.getString("backup_dir", null);
                    st.prefs.edit().remove("backup_dir").remove("backup_dir_name").apply();
                    if (d != null) releaseQuietly(Uri.parse(d));
                }
            }
        }));
        backup.put(Sheet.row(this, Ic.UNDO, "Restore from a backup…", Ui.TEXT, new View.OnClickListener() {
            public void onClick(View v) {
                Sheet.dismissCurrent();
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
                try { startActivityForResult(i, REQ_RESTORE); } catch (Exception e) { Ui.toast(LibraryActivity.this, "No file picker available"); }
            }
        }));
        c.addView(backup);

        TextView ver = Ui.text(this, "Folio " + versionName(), 11.5f, Ui.TEXT3, Ui.REG);
        ver.setPadding(Ui.dp(24), Ui.dp(14), Ui.dp(24), Ui.dp(4));
        c.addView(ver);
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        Sheet.show(this, root, sv, list);
    }

    /** "just now", "5 minutes ago", "yesterday"… for the middle of a sentence. */
    static String ago(long t) {
        long now = System.currentTimeMillis();
        if (now - t < DateUtils.MINUTE_IN_MILLIS) return "just now";
        String s = String.valueOf(DateUtils.getRelativeTimeSpanString(t, now, DateUtils.MINUTE_IN_MILLIS));
        return s.isEmpty() ? s : s.substring(0, 1).toLowerCase(Locale.getDefault()) + s.substring(1);
    }

    View folderRow(final Store.Folder f) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setTag(Sheet.ROW);
        r.setMinimumHeight(Ui.dp(60));
        r.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
        ImageView iv = new ImageView(this);     // the same icon column as the rows around it
        iv.setImageDrawable(new Ic(Ic.FOLDER, Ui.TEXT2));
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22));
        il.rightMargin = Ui.dp(16);
        r.addView(iv, il);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView nm = Ui.text(this, f.name, 15, Ui.TEXT, Ui.MED);
        nm.setSingleLine(true);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(nm);
        int n = st.countIn(f.uri);
        TextView sub = Ui.text(this, n + (n == 1 ? " item" : " items") + " · " + prettyPath(f.uri), 13.5f, Ui.TEXT2, Ui.REG);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        sub.setPadding(0, Ui.dp(3), 0, 0);
        col.addView(sub);
        if (!canWrite(f.uri)) {
            TextView ro = Ui.text(this, "Read only · Allow changes", 13, Ui.MINT_SOFT, Ui.SEMI);
            ro.setPadding(0, Ui.dp(12), Ui.dp(8), Ui.dp(12));
            ro.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { Sheet.dismissCurrent(); askWrite(f, null, null); } });
            col.addView(ro);
        }
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        // Unlink asks twice: the first tap turns the button rose and says so
        final TextView unlink = Ui.text(this, "Unlink", 13, Ui.TEXT, Ui.SEMI);
        unlink.setGravity(Gravity.CENTER);
        unlink.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        unlink.setBackground(Ui.smallFill(Ui.TEXT));
        Ui.pressable(unlink);
        final boolean[] armed = {false};
        unlink.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            if (!armed[0]) {
                armed[0] = true;
                unlink.setText("Tap to unlink");
                unlink.setTextColor(Ui.LOW);
                unlink.setBackground(Ui.smallFill(Ui.LOW));
                return;
            }
            unlinkFolder(f);
            Sheet.dismissCurrent();
        } });
        LinearLayout.LayoutParams ul = new LinearLayout.LayoutParams(-2, Ui.dp(36));
        ul.leftMargin = Ui.dp(10);
        r.addView(unlink, ul);
        return r;
    }

    static String prettyPath(String uri) {
        String id = Sync.treeId(uri);
        if (id.startsWith("primary:")) id = "Internal storage/" + id.substring(8);
        return id.replace(':', '/');
    }

    String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return ""; }
    }

    // ---------------- backup ----------------
    void backupNow() {
        final String dir = st.prefs.getString("backup_dir", null);
        if (dir != null) {
            showBusy("Backing up…");
            Steady.run(this, "Backing up", new Runnable() { public void run() {
                String msg;
                try { Backup.writeToFolder(LibraryActivity.this, Uri.parse(dir)); msg = "Backed up to “" + st.prefs.getString("backup_dir_name", "folder") + "”"; }
                catch (Exception e) { msg = "Backup failed — pick the folder again in Settings"; }
                final String m = msg;
                h.post(new Runnable() { public void run() { hideBusy(); Ui.toast(LibraryActivity.this, m); } });
            } });
            return;
        }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, Backup.fileName());
        try { startActivityForResult(i, REQ_BACKUP_SAVE); } catch (Exception e) { Ui.toast(this, "No file picker available"); }
    }

    // ---------------- folders ----------------
    void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(i, REQ_FOLDER); } catch (Exception e) { Ui.toast(this, "No folder picker available"); }
    }

    /** True when Folio holds permission to change (not just read) files in this linked folder. */
    boolean canWrite(String folderUri) {
        return Sync.writable(this, folderUri);
    }

    Store.Folder folderOf(Store.Book b) {
        if (!b.linked() || b.folder == null) return null;
        for (Store.Folder f : st.folders()) if (f.uri.equals(b.folder)) return f;
        return null;
    }

    /** The first linked folder among these books that Folio may only read, or null when all can be changed. */
    Store.Folder readOnlyFolder(List<Store.Book> books) {
        for (Store.Book b : books) {
            Store.Folder f = folderOf(b);
            if (f != null && !canWrite(f.uri)) return f;
        }
        return null;
    }

    String writeTarget;     // uri of the folder we are asking write access for
    Runnable afterWrite;    // what to carry on with once it is granted

    /** Explains why, then opens Android's folder picker on that folder so you can allow changes. */
    void askWrite(final Store.Folder f, final Runnable then, final Runnable notNow) {
        Sheet.confirm(this, root, list, "Allow changes in “" + ellip(f.name, 28) + "”?",
                "Folio can only read this folder now. Android shows it next: tap “Use this folder”, then “Allow”. You do this once.",
                "Allow changes", false, new Runnable() { public void run() {
            writeTarget = f.uri;
            afterWrite = then;
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try {
                Uri tree = Uri.parse(f.uri);
                i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                        android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree)));
            } catch (Exception ignored) {}
            try { startActivityForResult(i, REQ_FOLDER_WRITE); } catch (Exception e) { Ui.toast(LibraryActivity.this, "No folder picker available"); }
        } }, "Not now", notNow);
    }

    void writeGranted(Uri tree) {
        String want = writeTarget;
        Runnable then = afterWrite;
        writeTarget = null; afterWrite = null;
        String got = Sync.treeId(tree.toString());
        // Android may have closed Folio behind the folder picker: the folder is then found again by its address
        if (want == null && got != null) for (Store.Folder f : st.folders()) if (got.equals(Sync.treeId(f.uri))) want = f.uri;
        if (want == null) return;
        String need = Sync.treeId(want);
        // the grant has to be for this very folder: Android ties each book's address to the folder it was linked through
        if (got == null || !got.equals(need)) {
            Ui.toast(this, "That's a different folder. Pick the same one to allow changes.");
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException e) {
            Ui.toast(this, "Android didn't grant permission to change that folder");
            return;
        }
        if (!canWrite(want)) { Ui.toast(this, "Android didn't grant permission to change that folder"); return; }
        Ui.toast(this, "Folio can now change files in that folder");
        if (then != null) then.run();
    }

    void linkFolder(Uri tree) {
        Set<String> had = new HashSet<>();
        for (android.content.UriPermission p : getContentResolver().getPersistedUriPermissions()) if (p.isReadPermission()) had.add(p.getUri().toString());
        try {
            getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException e) {
            try {
                getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException e2) {
                Ui.toast(this, "Couldn't get access to that folder");
                return;
            }
        }
        String newId = Sync.treeId(tree.toString());
        List<Store.Folder> fs = st.folders();
        for (Store.Folder f : fs) {
            if (Sync.contains(Sync.treeId(f.uri), newId)) {
                boolean lost = !had.contains(f.uri);
                if (lost && f.uri.equals(tree.toString())) {        // Android had taken the access back: this is the way to give it again
                    showBusy("Reading “" + f.name + "”…");
                    Sync.start(this, true);
                    refresh(true);
                    return;
                }
                Ui.toast(this, lost ? "Folio lost access to “" + f.name + "”, which this folder is in. Link that one again." : "Already included in “" + f.name + "”");
                if (!f.uri.equals(tree.toString())) releaseQuietly(tree);
                return;
            }
        }
        boolean replacedChild = false;
        List<Uri> gone = new ArrayList<>();
        Iterator<Store.Folder> it = fs.iterator();
        while (it.hasNext()) {
            Store.Folder f = it.next();
            if (Sync.contains(newId, Sync.treeId(f.uri))) {
                markFolderMoved(f.uri);
                gone.add(Uri.parse(f.uri));
                it.remove();
                replacedChild = true;
            }
        }
        Store.Folder nf = new Store.Folder();
        nf.uri = tree.toString();
        nf.name = Sync.folderName(this, tree);
        nf.scanned = replacedChild;   // re-found books from a sub-folder aren't "new"
        fs.add(nf);
        st.saveFolders(fs);
        for (Uri u : gone) releaseQuietly(u);
        showBusy("Reading “" + nf.name + "”…");
        Sync.start(this, true);
        refresh(true);
    }

    /** Books from a folder that's being replaced by its parent: mark missing so the scan re-attaches them with progress intact. */
    void markFolderMoved(String uri) {
        synchronized (st) { for (Store.Book b : st.books) if (uri.equals(b.folder)) b.missing = true; }
        st.save();
    }

    void unlinkFolder(Store.Folder f) {
        List<Store.Folder> fs = st.folders();
        Iterator<Store.Folder> it = fs.iterator();
        while (it.hasNext()) if (it.next().uri.equals(f.uri)) it.remove();
        st.saveFolders(fs);
        st.removeFolderBooks(f.uri);
        releaseQuietly(Uri.parse(f.uri));
        Ui.toast(this, "Unlinked “" + f.name + "”. Your files weren't touched.");
        refresh(true);
    }

    /** Gives back Android's permission for a folder, unless Folio still needs it (one folder can be both a library folder and the backup folder). */
    void releaseQuietly(Uri u) {
        String s = u.toString();
        if (s.equals(st.prefs.getString("backup_dir", null))) return;
        for (Store.Folder f : st.folders()) if (f.uri.equals(s)) return;
        try { getContentResolver().releasePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); } catch (Exception ignored) {}
    }

    // ---------------- removal with undo ----------------
    static String sizeText(long s) {
        if (s < 1024) return s + " B";
        if (s < 1024 * 1024) return (s / 1024) + " KB";
        if (s < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", s / 1048576.0);
        return String.format(Locale.US, "%.1f GB", s / 1073741824.0);
    }

    void removeWithUndo(List<Store.Book> books) {
        if (books.isEmpty()) return;
        if (!pendingRemove.isEmpty()) { h.removeCallbacks(commitRemove); commitRemoval(); }
        pendingRemove.addAll(books);
        refresh(false);
        boolean hid = true;     // linked books are only hidden; an imported copy is removed
        for (Store.Book b : books) if (!b.linked()) hid = false;
        String what = books.size() == 1 ? "“" + ellip(books.get(0).title, 28) + "”" : books.size() + " books";
        showUndo((hid ? "Hid " : "Removed ") + what);
        h.postDelayed(commitRemove, 8000);      // as long as the other Undo bars
    }

    /** Asks, then deletes the files of linked books from their folder for good. */
    void confirmDeleteFiles(List<Store.Book> books) {
        final List<Store.Book> files = new ArrayList<>();
        for (Store.Book b : books) if (b.linked()) files.add(b);
        if (files.isEmpty()) return;
        final Store.Folder ro = readOnlyFolder(files);
        if (ro != null) {
            askWrite(ro, new Runnable() { public void run() { confirmDeleteFiles(files); } }, null);
            return;
        }
        endSelection();
        String what = files.size() == 1 ? "“" + ellip(files.get(0).title, 40) + "”" : files.size() + " books";
        Sheet.confirm(this, root, list, "Delete " + what + "?",
                "Gone from your folder, not just from Folio. This can't be undone.",
                "Delete " + (files.size() == 1 ? "file" : files.size() + " files"), true,
                new Runnable() { public void run() { deleteFiles(files); } }, "Cancel", null);
    }

    void deleteFiles(final List<Store.Book> files) {
        showBusy("Deleting…");
        Steady.run(this, "Deleting files", new Runnable() { public void run() {
            int ok = 0, fail = 0;
            for (Store.Book b : files) {
                boolean done = false;
                try { done = android.provider.DocumentsContract.deleteDocument(getContentResolver(), Uri.parse(b.uri)); }
                catch (FileNotFoundException e) { done = true; }
                catch (Exception e) { done = false; }
                if (done) { BookEdit.forget(LibraryActivity.this, b); st.forget(b); ok++; } else fail++;
            }
            final String m = fail == 0 ? (ok == 1 ? "File deleted" : ok + " files deleted")
                    : ok + " deleted, " + fail + " couldn't be deleted — check the folder allows changes";
            runOnUiThread(new Runnable() { public void run() {
                hideBusy();
                Ui.toast(LibraryActivity.this, m);
                refresh(false);
            } });
        } });
    }

    static String ellip(String s, int n) { return s.length() > n ? s.substring(0, n - 1) + "…" : s; }

    void commitRemoval() {
        for (Store.Book b : pendingRemove) st.remove(b);
        pendingRemove.clear();
        hideUndo();
        refresh(false);
    }

    void showUndo(String msg) {
        hideUndo();
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(new Glass(Glass.TOAST, 999));   // a toast with an action: a full pill
        bar.setPadding(Ui.dp(20), Ui.dp(6), Ui.dp(6), Ui.dp(6));
        bar.setElevation(Ui.dp(12));
        Ui.solid(bar);
        TextView t = Ui.text(this, msg, 14, Ui.TEXT, Ui.REG);
        t.setMaxLines(2);           // large text needs the second line
        t.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView u = Ui.text(this, "Undo", 14, Ui.ACCENT, Ui.MED);
        u.setPadding(Ui.dp(16), Ui.dp(12), Ui.dp(16), Ui.dp(12));
        u.setBackground(Ui.ripple(null, 18));
        u.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            h.removeCallbacks(commitRemove);
            pendingRemove.clear();
            hideUndo();
            refresh(false);
        } });
        bar.addView(u);
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        undoBar = bar;
        stack();
        bar.setAlpha(0);
        bar.setTranslationY(Ui.dp(30));
        bar.animate().alpha(1).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
    }

    View fileUndoBar;
    final Runnable hideFileUndo = new Runnable() { public void run() {
        if (fileUndoBar == null) return;
        final View b = fileUndoBar;
        fileUndoBar = null;
        stack();
        b.animate().alpha(0).translationY(Ui.dp(20)).setDuration(180).withEndAction(new Runnable() { public void run() { root.removeView(b); } }).start();
    } };

    /** Finished, or back to unread. Unread forgets the place, and either is easily tapped by mistake, so there is an Undo. */
    void markFinished(final List<Store.Book> books, final boolean finished) {
        if (books.isEmpty()) return;
        final class Was {
            final Store.Book b; final boolean finished; final float progress; final String pos, where; final long opened;
            Was(Store.Book b) { this.b = b; finished = b.finished; progress = b.progress; pos = b.pos; where = b.where; opened = b.opened; }
        }
        final List<Was> before = new ArrayList<>();
        final List<Long> after = new ArrayList<>();
        for (Store.Book b : books) {
            before.add(new Was(b));
            b.finished = finished;
            if (finished) b.progress = 1f; else { b.progress = 0; b.pos = ""; b.where = ""; b.opened = 0; }
            after.add(b.opened);
        }
        st.save();
        refresh(false);
        String how = "arked as " + (finished ? "finished" : "unread");
        showUndoBar(books.size() == 1 ? "M" + how : books.size() + " books m" + how, new Runnable() { public void run() {
            for (int i = 0; i < before.size(); i++) {
                Was w = before.get(i);
                if (w.b.opened != after.get(i)) continue;       // read since: that place counts
                w.b.finished = w.finished; w.b.progress = w.progress; w.b.pos = w.pos; w.b.where = w.where; w.b.opened = w.opened;
            }
            st.save();
            refresh(false);
        } });
    }

    /** The files these messages are about: "a.pdf", "b.pdf" and 2 more. */
    static String named(List<String> errors) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String e : errors) {
            int a = e.indexOf('\u201c'), b = e.lastIndexOf('\u201d');
            if (a < 0 || b < a || n == 3) continue;
            sb.append(n++ > 0 ? ", " : "").append(e, a, b + 1);
        }
        if (n == 0) return errors.get(0);
        return sb + (errors.size() > n ? " and " + (errors.size() - n) + " more" : "");
    }

    /** A message bar with an Undo button that goes away by itself after a few seconds. */
    void showUndoBar(String msg, final Runnable onUndo) {
        h.removeCallbacks(hideFileUndo);
        hideFileUndo.run();
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(new Glass(Glass.TOAST, 999));   // a toast with an action: a full pill
        bar.setPadding(Ui.dp(20), Ui.dp(6), Ui.dp(6), Ui.dp(6));
        bar.setElevation(Ui.dp(12));
        Ui.solid(bar);
        TextView t = Ui.text(this, msg, 14, Ui.TEXT, Ui.REG);
        t.setMaxLines(2);           // large text needs the second line
        t.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView u = Ui.text(this, "Undo", 14, Ui.ACCENT, Ui.MED);
        u.setPadding(Ui.dp(16), Ui.dp(12), Ui.dp(16), Ui.dp(12));
        u.setBackground(Ui.ripple(null, 18));
        u.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            h.removeCallbacks(hideFileUndo);
            hideFileUndo.run();
            onUndo.run();
        } });
        bar.addView(u);
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        fileUndoBar = bar;
        stack();
        bar.setAlpha(0);
        bar.setTranslationY(Ui.dp(30));
        bar.animate().alpha(1).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
        h.postDelayed(hideFileUndo, 8000);
    }

    void hideUndo() {
        if (undoBar != null) {
            final View b = undoBar;
            undoBar = null;
            stack();
            b.animate().alpha(0).translationY(Ui.dp(20)).setDuration(180).withEndAction(new Runnable() {
                public void run() { root.removeView(b); } }).start();
        }
    }

    // ---------------- import ----------------
    void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/epub+zip", "application/pdf", "text/markdown",
                "text/x-markdown", "text/plain", "application/octet-stream",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/vnd.ms-word.document.macroEnabled.12", "application/vnd.ms-excel.sheet.macroEnabled.12",
                "application/vnd.ms-powerpoint.presentation.macroEnabled.12",
                "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
                "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, REQ_IMPORT); } catch (Exception e) { Ui.toast(this, "No file picker available"); }
    }

    @Override protected void onActivityResult(int req, int res, final Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null && data.getClipData() == null) return;
        switch (req) {
            case REQ_FOLDER: linkFolder(data.getData()); return;
            case REQ_FOLDER_WRITE: writeGranted(data.getData()); return;
            case REQ_COVER: if (coverTarget != null) setCover(coverTarget, data.getData()); coverTarget = null; return;
            case REQ_BACKUP_DIR: {
                Uri tree = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (SecurityException e) { Ui.toast(this, "Couldn't get write access to that folder"); return; }
                st.prefs.edit().putString("backup_dir", tree.toString()).putString("backup_dir_name", Sync.folderName(this, tree)).putLong("last_backup", 0).apply();
                backupNow();
                return;
            }
            case REQ_BACKUP_SAVE: {
                final Uri u = data.getData();
                Steady.run(this, "Backing up", new Runnable() { public void run() {
                    String msg = "Backup saved";
                    try (OutputStream out = getContentResolver().openOutputStream(u, "wt")) { Backup.write(LibraryActivity.this, out); }
                    catch (Exception e) { msg = "Couldn't save the backup"; }
                    final String m = msg;
                    h.post(new Runnable() { public void run() { Ui.toast(LibraryActivity.this, m); } });
                } });
                return;
            }
            case REQ_RESTORE: {
                readBackup(data.getData());
                return;
            }
            case REQ_IMPORT: {
                List<Uri> uris = new ArrayList<>();
                if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
                else if (data.getData() != null) uris.add(data.getData());
                importUris(uris, false);
            }
        }
    }

    /** Opens a backup file and asks before anything on the phone is replaced by it. */
    void readBackup(final Uri u) {
        new Thread(new Runnable() { public void run() {
            org.json.JSONObject o = null;
            try (InputStream in = getContentResolver().openInputStream(u)) { o = new org.json.JSONObject(Store.readText(in)); } catch (Exception ignored) {}
            final org.json.JSONObject got = o != null && "folio".equals(o.optString("app")) ? o : null;
            h.post(new Runnable() { public void run() {
                if (got == null) { Ui.toast(LibraryActivity.this, "That isn't a Folio backup"); return; }
                org.json.JSONArray books = got.optJSONArray("books");
                int n = books == null ? 0 : books.length();
                long at = got.optLong("time");
                String when = at > 0 ? " from " + DateUtils.formatDateTime(LibraryActivity.this, at, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR | DateUtils.FORMAT_SHOW_TIME) : "";
                Sheet.confirm(LibraryActivity.this, root, list, "Restore this backup?",
                        "It has " + n + (n == 1 ? " book" : " books") + when + ". Their places, bookmarks, highlights and collections, and Folio's settings, go back to then.",
                        "Restore", false, new Runnable() { public void run() { restoreBackup(got, n); } }, "Cancel", null);
            } });
        } }).start();
    }

    void restoreBackup(final org.json.JSONObject o, final int total) {
        showBusy("Restoring…");
        Steady.run(this, "Restoring a backup", new Runnable() { public void run() {
            String msg;
            boolean ok = false;
            try {
                int n = Backup.restore(LibraryActivity.this, o);
                msg = "Restored " + n + (n == 1 ? " book" : " books") + (total > n ? " · " + (total - n) + " more will restore when their files appear" : "");
                ok = true;
            } catch (Exception e) { msg = "Couldn't read that backup"; }
            final String m = msg;
            final boolean done = ok;
            h.post(new Runnable() { public void run() {
                hideBusy();
                if (!done) { Ui.toast(LibraryActivity.this, m); return; }
                notice = m;         // said by the rebuilt library: a message shown here would go away with this one
                Ui.init(LibraryActivity.this);
                recreate();
            } });
        } });
    }

    void importUris(final List<Uri> uris, final boolean openAfter) {
        if (uris.isEmpty()) return;
        showBusy(uris.size() == 1 ? "Adding…" : "Adding 1 of " + uris.size() + "…");
        Steady.run(this, "Adding books", new Runnable() {
            public void run() {
                final List<String> errors = new ArrayList<>();
                final List<Store.Book> hidden = new ArrayList<>();      // already here, but hidden: adding one again brings it back
                Store.Book last = null;
                int added = 0, dup = 0, optimized = 0;
                for (int i = 0; i < uris.size(); i++) {
                    final int k = i;
                    if (uris.size() > 1) h.post(new Runnable() { public void run() { showBusy("Adding " + (k + 1) + " of " + uris.size() + "…"); } });
                    Importer.Result r;
                    try { r = Importer.importUri(LibraryActivity.this, uris.get(i)); }
                    catch (Throwable t) {       // one file Android won't hand over doesn't end the others
                        t.printStackTrace();
                        r = new Importer.Result();
                        r.error = "One file couldn't be read";
                    }
                    if (r.error != null) errors.add(r.error);
                    else {
                        last = r.book;
                        if (r.existed && r.book.hidden) { hidden.add(r.book); added++; }
                        else if (r.existed) dup++; else added++;
                        if (!r.existed && st.autoOptimize() && "epub".equals(r.book.fmt) && r.book.opt < EpubOptimizer.VERSION) {
                            h.post(new Runnable() { public void run() { showBusy("Optimizing…"); } });
                            EpubOptimizer.Report rep = BookEdit.optimize(LibraryActivity.this, r.book, false, new BookEdit.Percent("Optimizing") {
                                void show(final String text) { h.post(new Runnable() { public void run() { if (busy != null) showBusy(text); } }); }
                            });
                            if (rep.changed) { try { Importer.describe(LibraryActivity.this, r.book); } catch (Throwable ignored) {} optimized++; }
                            st.save();
                        }
                    }
                }
                final Store.Book open = last;
                final int fa = added, fd = dup, fo = optimized;
                h.post(new Runnable() {
                    public void run() {
                        hideBusy();
                        for (Store.Book b : hidden) b.hidden = false;
                        if (!hidden.isEmpty()) st.save();
                        refresh(true);
                        String got = "Added " + fa + (fa == 1 ? " book" : " books"), msg = null;
                        if (!errors.isEmpty()) msg = (fa > 0 ? got + ". " : "") + (errors.size() == 1 ? errors.get(0) : errors.size() + " files couldn't be added: " + named(errors));
                        else if (openAfter) {}       // the book opens, which says enough
                        else if (fa == 0) msg = fd == 1 ? "Already in your library" : "All " + fd + " are already in your library";
                        else msg = got + (fo > 0 ? " · optimized " + fo : "") + (fd > 0 ? " · " + fd + " already here" : "");
                        if (msg != null) Ui.toast(LibraryActivity.this, msg);
                        if (openAfter && open != null) open(open, null);
                    }
                });
            }
        });
    }

    void showBusy(String s) {
        if (busy == null) {
            busy = Ui.text(this, s, 14, Ui.TEXT, Ui.MED);
            busy.setBackground(Ui.floating(999));
            busy.setPadding(Ui.dp(20), Ui.dp(12), Ui.dp(20), Ui.dp(12));
            busy.setElevation(Ui.dp(12));
            Ui.solid(busy);
            busy.setMaxLines(2);
            busy.setGravity(Gravity.CENTER);
            busy.setEllipsize(TextUtils.TruncateAt.END);
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            bl.leftMargin = bl.rightMargin = Ui.dp(20);
            root.addView(busy, bl);
            stack();
            busy.setAlpha(0f);
            busy.setTranslationY(Ui.dp(16));
            busy.animate().alpha(1f).translationY(0).setDuration(Ui.SLIDE).setInterpolator(Ui.floaty()).start();
        }
        busy.setText(s);
    }

    void hideBusy() {
        busySync = false;
        if (busy != null) {
            final View b = busy;
            busy = null;
            b.animate().alpha(0f).translationY(Ui.dp(12)).setDuration(200).withEndAction(new Runnable() {
                public void run() { root.removeView(b); } }).start();
        }
        updateCount();
    }
}
