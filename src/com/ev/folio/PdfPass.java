package com.ev.folio;

import android.app.Activity;
import android.content.Context;
import android.graphics.pdf.LoadParams;
import android.graphics.pdf.PdfRenderer;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/**
 * PDFs that open only with a password (Android 15 and later take one). It is asked for once and kept on this phone:
 * no backup takes it along, neither Folio's nor Android's.
 */
final class PdfPass {
    private PdfPass() {}

    static boolean canAsk() { return Build.VERSION.SDK_INT >= 35; }

    /** Those used since Folio started, by book: a phone too full to write one down can still open the PDF. */
    private static final Map<String, String> known = new HashMap<>();

    /** Each password is a small file where Android's own backup and the move to a new phone never look. */
    private static File file(Context c, String id) { return new File(new File(c.getNoBackupFilesDir(), "pdf"), id); }

    static synchronized String of(Context c, Store.Book b) {
        String p = known.get(b.id);
        if (p != null) return p;
        File f = file(c, b.id);
        if (!f.isFile()) return null;
        try { p = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); } catch (IOException e) { e.printStackTrace(); return null; }
        known.put(b.id, p);
        return p;
    }

    static synchronized void keep(Context c, Store.Book b, String pass) {
        known.put(b.id, pass);
        File f = file(c, b.id), part = new File(f.getPath() + ".part");
        try {
            f.getParentFile().mkdirs();
            Files.write(part.toPath(), pass.getBytes(StandardCharsets.UTF_8));
            if (!part.renameTo(f)) throw new IOException("not renamed");
        } catch (IOException e) { e.printStackTrace(); part.delete(); }       // asked for again next time
    }

    static synchronized void forget(Context c, String id) { known.remove(id); file(c, id).delete(); }

    static PdfRenderer open(Context c, Store.Book b, ParcelFileDescriptor pfd) throws IOException { return open(pfd, of(c, b)); }

    static PdfRenderer open(ParcelFileDescriptor pfd, String pass) throws IOException { return pass == null || !canAsk() ? new PdfRenderer(pfd) : New.open(pfd, pass); }

    /** Apart, so that older Android never meets a class it doesn't have. */
    private static final class New {
        static PdfRenderer open(ParcelFileDescriptor pfd, String pass) throws IOException { return new PdfRenderer(pfd, new LoadParams.Builder().setPassword(pass).build()); }
    }

    private static boolean right(Context c, Store.Book b, String pass) throws Exception {
        try (ParcelFileDescriptor pfd = Docs.pfd(c, b); PdfRenderer r = open(pfd, pass)) { return r.getPageCount() > 0; } catch (SecurityException e) { return false; }
    }

    /** Asks for the password of this PDF. When it is right, the cover and the title are read as well and then runs; closed without one, left runs. */
    static void ask(final Activity a, final FrameLayout root, final Store.Book b, final Runnable then, final Runnable left) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(6));
        TextView title = Ui.h2(a, "This PDF has a password", 16);
        title.setPadding(Ui.dp(2), Ui.dp(4), 0, Ui.dp(4));
        c.addView(title);
        final String about = "Folio asks once and keeps it on this phone.";
        final TextView hint = Ui.text(a, about, 13.5f, Ui.TEXT3, Ui.REG);
        hint.setPadding(Ui.dp(2), 0, 0, Ui.dp(12));
        hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        c.addView(hint);
        final EditText et = new EditText(a);
        et.setSingleLine(true);
        et.setHint("Password");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        Ui.fieldGlass(et, false);
        c.addView(et);
        final TextView open = Ui.text(a, "Open", 15, Ui.TEXT, Ui.MED);
        open.setGravity(Gravity.CENTER);
        Ui.openPrimary(open);
        Ui.pressable(open);
        open.setPadding(Ui.dp(24), Ui.dp(13), Ui.dp(24), Ui.dp(13));
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, -2);
        ol.topMargin = Ui.dp(16);
        c.addView(open, ol);
        final boolean[] state = {false, false};      // looking, done
        final Runnable go = new Runnable() { public void run() {
            final String pass = et.getText().toString();
            if (state[0] || pass.isEmpty()) return;
            state[0] = true;
            hint.setTextColor(Ui.TEXT3);
            hint.setText("Opening…");
            new Thread(new Runnable() { public void run() {
                String wrong = null;
                try {
                    if (right(a, b, pass)) {
                        keep(a, b, pass);
                        try { Importer.describe(a, b); } catch (Throwable e) { e.printStackTrace(); }
                    } else wrong = "That isn’t the password. Capital letters count.";
                } catch (Throwable e) { e.printStackTrace(); wrong = "Couldn’t open this PDF — it may have been moved or damaged"; }
                final String say = wrong;
                et.post(new Runnable() { public void run() {
                    state[0] = false;
                    if (say != null) { hint.setTextColor(Ui.DANGER); hint.setText(say); et.selectAll(); return; }
                    if (a.isFinishing() || a.isDestroyed()) return;
                    state[1] = true;
                    Store.get(a).save();
                    Marks.hideKeyboard(a, et);
                    Sheet.dismissCurrent();
                    then.run();
                } });
            } }).start();
        } };
        open.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { go.run(); } });
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() { public boolean onEditorAction(TextView v, int k, KeyEvent e) { go.run(); return true; } });
        Sheet.show(a, root, c, null).onDismiss(new Runnable() { public void run() {
            Marks.hideKeyboard(a, et);
            if (!state[1]) left.run();
        } });
        Marks.keyboard(a, et);
    }
}
