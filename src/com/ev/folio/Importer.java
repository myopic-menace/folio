package com.ev.folio;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.*;

/** Copies a document into the library and pulls out title / author / cover. */
public final class Importer {
    public static final class Result { public Store.Book book; public boolean existed; public String error; }

    public static Result importUri(Context c, Uri uri) {
        Result r = new Result();
        ContentResolver cr = c.getContentResolver();
        String name = null;
        long size = -1;
        try (Cursor cur = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                name = cur.getString(0);
                if (!cur.isNull(1)) size = cur.getLong(1);
            }
        } catch (Exception ignored) {}
        if (name == null) name = uri.getLastPathSegment() == null ? "document" : uri.getLastPathSegment();
        String fmt = formatOf(name, cr.getType(uri));
        if (fmt == null) {
            String legacy = Office.legacy(name.toLowerCase(Locale.ROOT));
            r.error = legacy != null ? legacy : "“" + name + "” isn't a kind Folio reads: EPUB, PDF, Markdown, text and Office files";
            return r;
        }
        Store st = Store.get(c);
        if (size > 0) {
            Store.Book dup = st.findDuplicate(name, size);
            if (dup != null) { r.book = dup; r.existed = true; return r; }
        }
        String id = newId();
        File dst = new File(st.booksDir(), id + "." + fmt);
        try (InputStream in = cr.openInputStream(uri); OutputStream out = new FileOutputStream(dst)) {
            if (in == null) throw new IOException("Can't open file");
            byte[] buf = new byte[65536];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); total += n; }
            size = total;
        } catch (Exception e) {
            dst.delete();
            r.error = "Couldn't copy “" + name + "”";
            return r;
        }
        Store.Book dup = st.findDuplicate(name, size);
        if (dup != null) { dst.delete(); r.book = dup; r.existed = true; return r; }

        Store.Book b = new Store.Book();
        b.id = id; b.fmt = fmt; b.file = dst.getPath(); b.srcName = name; b.size = size; b.srcSize = size;
        b.added = System.currentTimeMillis();
        b.title = prettyName(name);
        b.author = "";
        try {
            describe(c, b);
        } catch (Throwable e) {
            e.printStackTrace();
            if ("epub".equals(fmt) || "pdf".equals(fmt) || Office.is(fmt)) {
                // a PDF with a password asks for it when it is opened
                boolean mended = "pdf".equals(fmt) && e instanceof SecurityException && PdfPass.canAsk();
                if ("epub".equals(fmt)) {
                    // Optimize can put back together some books that don't open as they are
                    try {
                        if (BookEdit.optimize(c, b, true).changed) { describe(c, b); mended = true; }
                    } catch (Throwable t) { t.printStackTrace(); }
                }
                if (!mended) {
                    BookEdit.forget(c, b);
                    String not = notThat(dst, fmt);
                    dst.delete();
                    r.error = "pdf".equals(fmt) && e instanceof SecurityException ? "“" + name + "” needs a password, which this version of Android can't take"
                            : not != null ? "“" + name + "” " + not
                            : "“" + name + "” looks damaged, so it wasn't added";
                    return r;
                }
            }
        }
        b.fresh = true;
        Backup.applyPending(c, b);
        st.add(b);
        r.book = b;
        return r;
    }

    /** Fills title / author / cover. Works for imported copies and linked originals. */
    public static final int META_VERSION = 5;

    public static void describe(Context c, Store.Book b) throws Exception {
        b.meta = META_VERSION;
        File cover = new File(Store.get(c).coversDir(), b.id + ".jpg");
        switch (b.fmt) {
            case "epub": {
                try (Docs.Handle h = Docs.file(c, b); Epub e = new Epub(h.file)) {
                    OpfMeta m = null;
                    try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(h.file)) {
                        String opf = Xh.decode(EpubWriter.bytes(z, z.getEntry(EpubWriter.opfPath(z))))[0];
                        m = OpfMeta.read(opf);
                        if (opf.contains("folio:optimized")) b.opt = EpubOptimizer.marker(opf);
                    } catch (Throwable ignored) {}
                    if (!b.edited) {
                        if (m != null) {
                            if (m.title.isEmpty()) m.title = e.title;
                            if (m.authors.isEmpty() && e.author != null && !e.author.isEmpty()) m.authors.add(new String[]{e.author, ""});
                            // never lose a series the reader-side parser can see
                            if (m.series.isEmpty() && e.series != null && !e.series.isEmpty()) { m.series = e.series; m.seriesIndex = e.seriesIndex; }
                            b.setDetails(m);
                        } else {
                            if (!e.title.isEmpty()) b.title = e.title;
                            b.author = e.author;
                            b.series = e.series;
                            b.seriesIndex = e.seriesIndex;
                        }
                    }
                    if (!b.genreUser) b.genre = Genre.classify(e.subjects);
                    if (e.coverPath != null && !b.customCover) {
                        try (InputStream in = e.entry(e.coverPath)) {
                            byte[] data = Store.readAll(in);
                            if (saveCover(data, cover)) b.cover = cover.getPath();
                        } catch (Exception ignored) {}
                    }
                    if (e.spine.isEmpty()) throw new IOException("empty book");
                }
                break;
            }
            case "pdf": {
                try (Docs.Handle h = Docs.file(c, b)) {
                    String t = pdfTitle(h.file, PdfPass.of(c, b));
                    if (t != null && !b.edited) b.title = t;
                } catch (Exception ignored) {}
                try (ParcelFileDescriptor pfd = Docs.pfd(c, b);
                     PdfRenderer pr = PdfPass.open(c, b, pfd)) {
                    if (pr.getPageCount() == 0) throw new IOException("empty pdf");
                    if (b.customCover && b.cover != null) break;
                    PdfRenderer.Page p = pr.openPage(0);
                    int w = 400, h = Math.max(1, Math.round(400f * p.getHeight() / p.getWidth()));
                    Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    bm.eraseColor(Color.WHITE);
                    p.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    p.close();
                    try (FileOutputStream o = new FileOutputStream(cover)) { bm.compress(Bitmap.CompressFormat.JPEG, 88, o); }
                    bm.recycle();
                    b.cover = cover.getPath();
                }
                break;
            }
            case "md": {
                String text;
                try (InputStream in = Docs.stream(c, b)) { text = Store.readText(in); }
                List<String> html = new ArrayList<>();
                Md m = Md.parse(text.length() > 200000 ? text.substring(0, 200000) : text, html);
                if (m.title != null && !m.title.isEmpty() && !b.edited) b.title = m.title;
                break;
            }
            case "docx": case "xlsx": case "pptx": {
                try (Docs.Handle h = Docs.file(c, b); java.util.zip.ZipFile z = new java.util.zip.ZipFile(h.file)) {
                    String[] m = Office.meta(z, b.fmt);
                    if (!b.edited) {
                        if (!m[0].isEmpty()) b.title = m[0];
                        if (!m[1].isEmpty()) b.author = m[1];
                    }
                    if (!b.customCover) {
                        byte[] th = Office.thumbnail(z);
                        if (th != null && saveCover(th, cover)) b.cover = cover.getPath();
                    }
                }
                break;
            }
            default: break;
        }
    }

    static boolean saveCover(byte[] data, File out) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (o.outWidth <= 0) return false;
        int sample = 1;
        int turn = ImageInfo.orientation(data);
        while ((turn >= 5 ? o.outHeight : o.outWidth) / (sample * 2) >= 400) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (bm == null) return false;
        bm = BookEdit.upright(bm, turn);
        if (bm.hasAlpha()) {
            // a JPEG has no see-through parts: they would turn black, under a title that is often black too
            Bitmap w = Bitmap.createBitmap(bm.getWidth(), bm.getHeight(), Bitmap.Config.ARGB_8888);
            w.eraseColor(Color.WHITE);
            new android.graphics.Canvas(w).drawBitmap(bm, 0, 0, null);
            bm.recycle();
            bm = w;
        }
        if (bm.getWidth() > 480) {
            Bitmap s = Bitmap.createScaledBitmap(bm, 480, Math.round(480f * bm.getHeight() / bm.getWidth()), true);
            bm.recycle();
            bm = s;
        }
        try (FileOutputStream f = new FileOutputStream(out)) {
            bm.compress(Bitmap.CompressFormat.JPEG, 88, f);
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            bm.recycle();
        }
    }

    /** Best-effort /Title from the PDF info dictionary (plain-string form only). */
    static String pdfTitle(File f, String password) {
        String t = PdfOutline.title(f, password);
        if (t == null || t.length() < 2 || t.length() > 200 || t.indexOf('\uFFFD') >= 0) return null;
        if (t.toLowerCase(Locale.ROOT).matches("(untitled.*|microsoft word.*|microsoft powerpoint.*|powerpoint presentation|.*\\.(docx?|pptx?|pdf|indd|tex|dvi))")) return null;
        return t;
    }

    public static String formatOf(String name, String mime) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".epub")) return "epub";
        if (n.endsWith(".pdf")) return "pdf";
        if (n.endsWith(".md") || n.endsWith(".markdown") || n.endsWith(".mdown") || n.endsWith(".mkd")) return "md";
        if (n.endsWith(".txt") || n.endsWith(".text")) return "txt";
        String office = Office.format(n);
        if (office != null) return office;
        if (Office.legacy(n) != null) return null;
        if (mime == null) return null;
        String om = Office.formatOfMime(mime);
        if (om != null) return om;
        if (mime.equals("application/epub+zip")) return "epub";
        if (mime.equals("application/pdf")) return "pdf";
        if (mime.contains("markdown")) return "md";
        if (mime.equals("text/plain")) return "txt";
        return null;
    }

    public static String newId() {
        return Long.toString(System.currentTimeMillis(), 36) + Integer.toString(new Random().nextInt(1 << 24), 36);
    }

    static String prettyName(String name) {
        String n = name;
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        if (!n.contains(" ")) n = n.replace('_', ' ').replace('-', ' ');
        n = n.replaceAll("\\s+", " ").trim();
        return n.isEmpty() ? name : n;
    }

    /** What is wrong when the file isn't what its name says (an empty download, a web page saved in its place), or null. */
    static String notThat(File f, String fmt) {
        if (f.length() == 0) return "is an empty file. Try downloading it again";
        byte[] b = new byte[1024];
        int n;
        try (InputStream in = new FileInputStream(f)) { n = in.read(b); } catch (IOException e) { return null; }
        String s = new String(b, 0, Math.max(0, n), java.nio.charset.StandardCharsets.ISO_8859_1).toLowerCase(java.util.Locale.ROOT);
        if (!s.contains("%pdf") && !s.startsWith("pk") && (s.contains("<html") || s.contains("<!doctype html"))) return "is a web page, not a book. The site may want you to sign in before downloading";
        return null;
    }
}
