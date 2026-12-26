package com.ev.folio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * The links on a PDF's pages: where they are and what they lead to. Android's own reader of links (API 35) only knows
 * some of the ways a link can be written (it misses Word's, and any that lead to a whole page), so they are read from the
 * file here. Places are parts of the page as it is shown, 0 to 1 from its top left, after turning and cropping.
 */
public final class PdfLinks implements Closeable {
    public static final class Link {
        /** Four numbers (left, top, right, bottom) for each piece: a link over two lines has two. */
        public float[] boxes;
        /** The page it leads to and how far down, or -1; -1 for the page when it leads out of the PDF. */
        public int page = -1;
        public float y = -1;
        /** A web or mail address. */
        public String url;
    }

    final RandomAccessFile file;
    final PdfOutline doc;
    /** The file is locked and the password isn't known, or the lock is of an unknown kind: only Android can read it. */
    public final boolean locked;
    final List<PdfOutline.Ref> refs = new ArrayList<>();
    final Map<Integer, List<Link>> done = new HashMap<>();

    /** The password may be null: most locked files only forbid printing or copying, and open without one. */
    public PdfLinks(File f, String password) throws IOException {
        file = new RandomAccessFile(f, "r");
        try {
            doc = new PdfOutline(file, password);
            doc.prepare();
            // packed objects are kept unpacked from here on, so their packed form can go
            for (Iterator<Object> i = doc.cache.values().iterator(); i.hasNext(); ) if (i.next() instanceof PdfOutline.Stream) i.remove();
            locked = doc.shut;
            PdfOutline.Ref[] at = new PdfOutline.Ref[doc.pageCount];
            for (Map.Entry<Integer, Integer> e : doc.pages.entrySet()) at[e.getValue()] = new PdfOutline.Ref(e.getKey(), 0);
            refs.addAll(Arrays.asList(at));
        } catch (Throwable e) {
            file.close();
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    public List<PdfOutline.Item> outline() { try { return doc.outline(); } catch (Throwable t) { return new ArrayList<>(); } }

    @Override public void close() throws IOException { file.close(); }

    /** Never null; a page or a link that can't be made sense of has none. */
    public List<Link> on(int page) {
        List<Link> l = done.get(page);
        if (l == null) {
            l = new ArrayList<>();
            try { read(page, l); } catch (Throwable ignored) {}
            done.put(page, l);
        }
        return l;
    }

    Map<String, Object> page(int i) throws IOException { return i < 0 || i >= refs.size() || refs.get(i) == null ? null : PdfOutline.dict(doc.resolve(refs.get(i))); }

    /** A page's own setting, or the one it has from the group of pages it is in. */
    Object inherited(Map<String, Object> p, String key) throws IOException {
        for (int up = 0; p != null && up < 40; up++) {
            Object v = doc.resolve(p.get(key));
            if (v != null) return v;
            p = PdfOutline.dict(doc.resolve(p.get("Parent")));
        }
        return null;
    }

    private double[] numbers(Object o, int least) throws IOException {
        o = doc.resolve(o);
        if (!(o instanceof List) || ((List<?>) o).size() < least) return null;
        List<?> l = (List<?>) o;
        double[] d = new double[l.size()];
        for (int i = 0; i < d.length; i++) {
            Object n = doc.resolve(l.get(i));
            if (!(n instanceof Number)) return null;
            d[i] = ((Number) n).doubleValue();
        }
        return d;
    }

    private static double[] upright(double[] r) { return new double[]{Math.min(r[0], r[2]), Math.min(r[1], r[3]), Math.max(r[0], r[2]), Math.max(r[1], r[3])}; }

    /** The part of the paper that is shown (left, bottom, right, top) and the quarter turns it is shown with. */
    double[] frame(Map<String, Object> p) throws IOException {
        double[] m = numbers(inherited(p, "MediaBox"), 4), c = numbers(inherited(p, "CropBox"), 4);
        m = m == null ? new double[]{0, 0, 612, 792} : upright(m);
        if (m[2] <= m[0] || m[3] <= m[1]) m = new double[]{0, 0, 612, 792};
        if (c != null) {
            c = upright(c);
            c = new double[]{Math.max(m[0], c[0]), Math.max(m[1], c[1]), Math.min(m[2], c[2]), Math.min(m[3], c[3])};
            if (c[2] > c[0] && c[3] > c[1]) m = c;
        }
        Object t = inherited(p, "Rotate");
        int turns = t instanceof Number ? (((Number) t).intValue() / 90 % 4 + 4) % 4 : 0;
        return new double[]{m[0], m[1], m[2], m[3], turns};
    }

    /** A point of the paper as a part of the page the way it is shown. */
    static float[] shown(double[] f, double x, double y) {
        float u = (float) ((x - f[0]) / (f[2] - f[0])), v = (float) ((f[3] - y) / (f[3] - f[1]));
        switch ((int) f[4]) {
            case 1: return new float[]{1 - v, u};
            case 2: return new float[]{1 - u, 1 - v};
            case 3: return new float[]{v, 1 - u};
            default: return new float[]{u, v};
        }
    }

    private static float[] box(double[] f, double x0, double y0, double x1, double y1) {
        float[] a = shown(f, x0, y0), b = shown(f, x1, y1);
        return new float[]{Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[0], b[0]), Math.max(a[1], b[1])};
    }

    private void read(int page, List<Link> out) throws IOException {
        Map<String, Object> p = page(page);
        Object annots = p == null || locked ? null : doc.resolve(p.get("Annots"));
        if (!(annots instanceof List)) return;
        double[] f = frame(p);
        for (Object o : (List<?>) annots) {
            if (out.size() >= 5000) return;
            Map<String, Object> a = PdfOutline.dict(doc.resolve(o));
            if (a == null || !"Link".equals(PdfOutline.str(doc.resolve(a.get("Subtype"))))) continue;
            Object flags = doc.resolve(a.get("F"));
            if (flags instanceof Number && (((Number) flags).intValue() & (2 | 32)) != 0) continue;       // hidden, or only on paper
            double[] r = numbers(a.get("Rect"), 4);
            if (r == null) continue;
            r = upright(r);
            Link l = new Link();
            if (!target(a, page, l)) continue;
            l.boxes = pieces(f, r, numbers(a.get("QuadPoints"), 8));
            out.add(l);
        }
    }

    /** The lines of the link when it says where they are, as long as they are inside the box it gives as a whole. */
    private static float[] pieces(double[] f, double[] r, double[] q) {
        if (q != null && q.length % 8 == 0) {
            float[] out = new float[q.length / 2];
            boolean ok = true;
            for (int i = 0; i < q.length && ok; i += 8) {
                double x0 = Math.min(Math.min(q[i], q[i + 2]), Math.min(q[i + 4], q[i + 6])), x1 = Math.max(Math.max(q[i], q[i + 2]), Math.max(q[i + 4], q[i + 6]));
                double y0 = Math.min(Math.min(q[i + 1], q[i + 3]), Math.min(q[i + 5], q[i + 7])), y1 = Math.max(Math.max(q[i + 1], q[i + 3]), Math.max(q[i + 5], q[i + 7]));
                ok = x1 > x0 && y1 > y0 && x0 >= r[0] - 2 && x1 <= r[2] + 2 && y0 >= r[1] - 2 && y1 <= r[3] + 2;
                System.arraycopy(box(f, x0, y0, x1, y1), 0, out, i / 2, 4);
            }
            if (ok) return out;
        }
        return box(f, r[0], r[1], r[2], r[3]);
    }

    private boolean target(Map<String, Object> a, int page, Link l) throws IOException {
        Object dest = doc.resolve(a.get("Dest"));
        if (dest == null) {
            Map<String, Object> act = PdfOutline.dict(doc.resolve(a.get("A")));
            String s = act == null ? null : PdfOutline.str(doc.resolve(act.get("S")));
            if ("URI".equals(s)) {
                Object u = doc.resolve(act.get("URI"));
                l.url = u instanceof PdfOutline.Str ? address(new String(((PdfOutline.Str) u).b, StandardCharsets.UTF_8)) : null;
                return l.url != null;
            }
            if ("Named".equals(s)) {
                String n = String.valueOf(PdfOutline.str(doc.resolve(act.get("N"))));
                int to = n.equals("NextPage") ? page + 1 : n.equals("PrevPage") ? page - 1 : n.equals("FirstPage") ? 0 : n.equals("LastPage") ? refs.size() - 1 : -1;
                l.page = to < refs.size() ? to : -1;
                return l.page >= 0;
            }
            if (!"GoTo".equals(s)) return false;
            dest = doc.resolve(act.get("D"));
        }
        List<?> to = doc.dest(dest);
        l.page = doc.destPage(to);
        if (l.page < 0 || l.page >= refs.size()) return false;
        l.y = down(to, page(l.page));
        return true;
    }

    /** How far down its page a destination is, or -1 when it is the page as a whole. */
    private float down(List<?> to, Map<String, Object> p) throws IOException {
        String how = to.size() > 1 ? PdfOutline.str(doc.resolve(to.get(1))) : null;
        int left = "XYZ".equals(how) || "FitR".equals(how) ? 2 : -1, top = "XYZ".equals(how) ? 3 : "FitH".equals(how) || "FitBH".equals(how) ? 2 : "FitR".equals(how) ? 5 : -1;
        if (p == null || top < 0 || top >= to.size()) return -1;
        double[] f = frame(p);
        Object x = left < 0 ? null : doc.resolve(to.get(left)), y = doc.resolve(to.get(top));
        // on a page shown on its side, "down" is the paper's left to right
        if (!((f[4] % 2 == 0 ? y : x) instanceof Number)) return -1;
        float d = shown(f, x instanceof Number ? ((Number) x).doubleValue() : f[0], y instanceof Number ? ((Number) y).doubleValue() : f[3])[1];
        return d <= 0.001f ? -1 : Math.min(1, d);
    }

    /** An address another app can open, or null. Only the web and mail: a PDF gets to start nothing else. */
    public static String address(String u) {
        u = u == null ? "" : u.replaceAll("[\\x00-\\x20]+", " ").trim().replace(" ", "%20");
        String low = u.toLowerCase(Locale.ROOT);
        if (low.startsWith("www.")) return "https://" + u;
        int colon = low.indexOf(':');
        String scheme = colon < 0 ? "" : low.substring(0, colon);
        if (!scheme.equals("http") && !scheme.equals("https") && !scheme.equals("mailto") || u.length() <= colon + 3) return null;
        return scheme + u.substring(colon);      // Android only knows schemes in small letters
    }

    /** The link at a point of the page, or null: the smallest one when they lie over each other. nearX and nearY: how far beside it still counts. */
    public static Link at(List<Link> links, float x, float y, float nearX, float nearY) {
        Link best = null;
        float least = 0;
        for (Link l : links) for (int i = 0; i + 3 < l.boxes.length; i += 4) {
            float[] b = l.boxes;
            float dx = Math.max(0, Math.max(b[i] - x, x - b[i + 2])), dy = Math.max(0, Math.max(b[i + 1] - y, y - b[i + 3]));
            if (dx > nearX || dy > nearY) continue;
            float score = (dx + dy > 0 ? 10 + dx + dy : 0) + (b[i + 2] - b[i]) * (b[i + 3] - b[i + 1]);
            if (best == null || score < least) { best = l; least = score; }
        }
        return best;
    }
}
