package com.ev.folio;

import java.io.*;
import java.util.*;

/**
 * What is printed on a PDF's pages, read from the file itself: every letter with its place, size and font, and where the
 * pictures and drawings are. Android gives the words of a page but not how they look, and that is what tells a heading from
 * a paragraph. Places are in points from the top left of the page as it is shown.
 */
final class PdfInk implements Closeable {
    /** A letter, or a few that are one sign in the font (fi). A space has no letter of its own: the next one says it follows a space. */
    static final class Glyph {
        String s;
        float x0, x1, y, size;
        PdfFont font;
        boolean space, ghost, aside;
        /** Not upright: 1, 2, 3 for quarter turns, 4 for any other slant. */
        byte turn;
    }

    /** Something drawn: a picture, a line, a box or a shape. */
    static final class Shape {
        float x0, y0, x1, y1;
        boolean image, stroke;
        /** How many bends and corners it took: a rule or a box has few. */
        int parts, curves;
        float w() { return x1 - x0; }
        float h() { return y1 - y0; }
    }

    static final class Page {
        float w, h;
        final List<Glyph> glyphs = new ArrayList<>();
        final List<Shape> shapes = new ArrayList<>();
    }

    final PdfLinks file;
    final PdfOutline doc;
    private final Map<Object, PdfFont> fonts = new HashMap<>();
    /** What a thing in the file is, for the pictures: they are large, and only their place matters here. */
    private final Map<Integer, String> kinds = new HashMap<>();

    PdfInk(File f, String password) throws IOException { this(new PdfLinks(f, password)); }
    PdfInk(PdfLinks f) { file = f; doc = f.doc; }

    int pages() { return file.refs.size(); }

    @Override public void close() throws IOException { file.close(); }

    // ---------------- reading things from the file ----------------
    Object get(Map<String, Object> d, String key) throws IOException { return fetch(d.get(key)); }

    /** As resolve, without keeping the long ones: hundreds of pages of them would fill the memory. */
    private Object fetch(Object o) throws IOException {
        Object v = doc.resolve(o);
        if (v instanceof PdfOutline.Stream && o instanceof PdfOutline.Ref) doc.cache.remove(((PdfOutline.Ref) o).num);
        return v;
    }

    double num(Map<String, Object> d, String key, double none) throws IOException {
        Object o = doc.resolve(d.get(key));
        return o instanceof Number ? ((Number) o).doubleValue() : none;
    }

    double[] numbers(Object o, int n) throws IOException {
        o = doc.resolve(o);
        if (!(o instanceof List) || ((List<?>) o).size() < n) return null;
        double[] d = new double[n];
        for (int i = 0; i < n; i++) {
            Object x = doc.resolve(((List<?>) o).get(i));
            if (!(x instanceof Number)) return null;
            d[i] = ((Number) x).doubleValue();
        }
        return d;
    }

    /** What is in a stream, unpacked. */
    byte[] bytes(PdfOutline.Stream s) throws IOException {
        Object filter = doc.resolve(s.dict.get("Filter"));
        List<Object> names = new ArrayList<>();
        if (filter instanceof List) names.addAll((List<?>) filter); else if (filter != null) names.add(filter);
        byte[] d = s.raw;
        Object parms = doc.resolve(s.dict.get("DecodeParms"));
        for (int i = 0; i < names.size(); i++) {
            String n = PdfOutline.str(doc.resolve(names.get(i)));
            Map<String, Object> p = PdfOutline.dict(doc.resolve(parms instanceof List ? i < ((List<?>) parms).size() ? ((List<?>) parms).get(i) : null : parms));
            if (n == null) continue;
            switch (n) {
                case "FlateDecode": case "Fl": d = PdfOutline.inflate(d); if (p != null) d = doc.unpredict(d, p); break;
                case "LZWDecode": case "LZW": d = lzw(d, p == null ? 1 : (int) num(p, "EarlyChange", 1)); if (p != null) d = doc.unpredict(d, p); break;
                case "ASCII85Decode": case "A85": d = ascii85(d); break;
                case "ASCIIHexDecode": case "AHx": d = new PdfOutline.Lex(join(new byte[]{'<'}, d), 0, d.length + 1).hex().b; break;
                case "RunLengthDecode": case "RL": d = runs(d); break;
                default: throw new IOException("filter " + n);
            }
        }
        return d;
    }

    private static byte[] join(byte[] a, byte[] b) { byte[] r = Arrays.copyOf(a, a.length + b.length); System.arraycopy(b, 0, r, a.length, b.length); return r; }

    static byte[] runs(byte[] d) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < d.length; ) {
            int n = d[i++] & 0xff;
            if (n == 128) break;
            if (n < 128) { int k = Math.min(n + 1, d.length - i); out.write(d, i, k); i += k; }
            else if (i < d.length) { for (int k = 0; k < 257 - n; k++) out.write(d[i]); i++; }
        }
        return out.toByteArray();
    }

    static byte[] ascii85(byte[] d) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long v = 0;
        int n = 0;
        for (byte b : d) {
            int c = b & 0xff;
            if (c == '~') break;
            if (c == 'z' && n == 0) { out.write(0); out.write(0); out.write(0); out.write(0); continue; }
            if (c < '!' || c > 'u') continue;
            v = v * 85 + c - '!';
            if (++n == 5) { for (int k = 24; k >= 0; k -= 8) out.write((int) (v >> k)); v = 0; n = 0; }
        }
        if (n > 1) {
            for (int k = n; k < 5; k++) v = v * 85 + 84;
            for (int k = 0; k < n - 1; k++) out.write((int) (v >> 24 - 8 * k));
        }
        return out.toByteArray();
    }

    static byte[] lzw(byte[] d, int early) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(d.length * 3);
        byte[][] table = new byte[4096][];
        for (int i = 0; i < 256; i++) table[i] = new byte[]{(byte) i};
        int size = 258, bits = 9, buf = 0, have = 0;
        byte[] was = null;
        for (byte b : d) {
            buf = buf << 8 | b & 0xff; have += 8;
            if (have < bits) continue;
            int c = buf >> have - bits & (1 << bits) - 1;
            have -= bits;
            buf &= (1 << have) - 1;
            if (c == 256) { size = 258; bits = 9; was = null; continue; }
            if (c == 257) break;
            byte[] e = c < size && table[c] != null ? table[c] : was == null ? null : join(was, new byte[]{was[0]});
            if (e == null) break;
            out.write(e, 0, e.length);
            if (was != null && size < 4096) table[size++] = join(was, new byte[]{e[0]});
            was = e;
            bits = size + early >= 2048 ? 12 : size + early >= 1024 ? 11 : size + early >= 512 ? 10 : 9;
        }
        return out.toByteArray();
    }

    /** "Image", "Form" or "": told from the first lines of a thing, because a photo can take megabytes. */
    private String kind(Object o) throws IOException {
        if (!(o instanceof PdfOutline.Ref)) { Map<String, Object> d = PdfOutline.dict(o); return d == null ? "" : String.valueOf(PdfOutline.str(doc.resolve(d.get("Subtype")))); }
        int n = ((PdfOutline.Ref) o).num;
        String k = kinds.get(n);
        if (k != null) return k;
        k = "";
        long[] at = doc.xref.get(n);
        if (at != null && at[0] == 1) {
            byte[] b = doc.read(at[1], 16384);
            PdfOutline.Lex lx = new PdfOutline.Lex(b, 0, b.length);
            lx.nextRaw(); lx.nextRaw(); lx.nextRaw();
            Map<String, Object> d = PdfOutline.dict(lx.next());
            if (d != null) k = String.valueOf(PdfOutline.str(doc.resolve(d.get("Subtype"))));
        }
        kinds.put(n, k);
        return k;
    }

    // ---------------- a page ----------------
    /** Never null; a page that can't be made sense of has what was read up to there. */
    Page page(int i) {
        Page out = new Page();
        try {
            Map<String, Object> p = file.page(i);
            if (p == null) return out;
            double[] f = file.frame(p);
            boolean lying = f[4] % 2 == 1;
            out.w = (float) (lying ? f[3] - f[1] : f[2] - f[0]);
            out.h = (float) (lying ? f[2] - f[0] : f[3] - f[1]);
            State s = new State();
            switch ((int) f[4]) {
                case 1: s.m = new double[]{0, 1, 1, 0, -f[1], -f[0]}; break;
                case 2: s.m = new double[]{-1, 0, 0, 1, f[2], -f[1]}; break;
                case 3: s.m = new double[]{0, -1, -1, 0, f[3], f[2]}; break;
                default: s.m = new double[]{1, 0, 0, -1, -f[0], f[3]};
            }
            s.clip = new double[]{0, 0, out.w, out.h};
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            Object c = fetch(p.get("Contents"));
            for (Object o : c instanceof List ? (List<?>) c : Collections.singletonList(c)) {
                o = fetch(o);
                if (!(o instanceof PdfOutline.Stream)) continue;
                try { all.write(bytes((PdfOutline.Stream) o)); all.write('\n'); } catch (Exception ignored) {}
            }
            new Reader(out).run(all.toByteArray(), PdfOutline.dict(doc.resolve(file.inherited(p, "Resources"))), s, 0);
        } catch (Exception | StackOverflowError ignored) {}
        return out;
    }

    /** b after a. */
    static double[] mul(double[] a, double[] b) {
        return new double[]{a[0] * b[0] + a[1] * b[2], a[0] * b[1] + a[1] * b[3], a[2] * b[0] + a[3] * b[2], a[2] * b[1] + a[3] * b[3],
                a[4] * b[0] + a[5] * b[2] + b[4], a[4] * b[1] + a[5] * b[3] + b[5]};
    }

    /** The drawing settings that q keeps and Q brings back. */
    private static final class State implements Cloneable {
        double[] m, clip;
        PdfFont font;
        double size = 1, letter, word, across = 1, lead, rise;
        int mode;
        boolean white, whiteLine;
        State copy() { try { return (State) clone(); } catch (CloneNotSupportedException e) { throw new IllegalStateException(e); } }
    }

    private final class Reader {
        final Page out;
        int steps;
        double[] tm = {1, 0, 0, 1, 0, 0}, line = tm;
        /** The path being drawn: its box, how many parts it has, and whether it cuts off what follows. */
        double[] box;
        int parts, curves;
        double px, py;
        boolean cut;
        /** Inside a header or footer that says it is one; and words that stand for what is drawn (the hyphen of a cut word). */
        final ArrayDeque<String> marks = new ArrayDeque<>();
        int asides;
        String instead;
        boolean space;

        Reader(Page p) { out = p; }

        double n(List<Object> a, int i) { Object o = i < a.size() && i >= 0 ? a.get(i) : null; return o instanceof Number ? ((Number) o).doubleValue() : 0; }

        void run(byte[] b, Map<String, Object> res, State s, int depth) throws IOException {
            PdfOutline.Lex lx = new PdfOutline.Lex(b, 0, b.length);
            List<Object> a = new ArrayList<>();
            ArrayDeque<State> kept = new ArrayDeque<>();
            if (res == null) res = new HashMap<>();
            while (lx.p < lx.end && steps++ < 4000000) {
                Object o = lx.nextRaw();
                if (!(o instanceof PdfOutline.Keyword)) { if (o != null && a.size() < 64) a.add(o); continue; }
                String k = ((PdfOutline.Keyword) o).v;
                switch (k) {
                    case "q": kept.push(s.copy()); break;
                    case "Q": if (!kept.isEmpty()) s = kept.pop(); break;
                    case "cm": s.m = mul(new double[]{n(a, 0), n(a, 1), n(a, 2), n(a, 3), n(a, 4), n(a, 5)}, s.m); break;
                    // text
                    case "BT": tm = line = new double[]{1, 0, 0, 1, 0, 0}; break;
                    case "Tf": if (!a.isEmpty()) { s.font = font(res, PdfOutline.str(a.get(0))); s.size = n(a, 1); } break;
                    case "Tc": s.letter = n(a, 0); break;
                    case "Tw": s.word = n(a, 0); break;
                    case "Tz": s.across = n(a, 0) / 100; break;
                    case "TL": s.lead = n(a, 0); break;
                    case "Ts": s.rise = n(a, 0); break;
                    case "Tr": s.mode = (int) n(a, 0); break;
                    case "Td": move(n(a, 0), n(a, 1)); break;
                    case "TD": s.lead = -n(a, 1); move(n(a, 0), n(a, 1)); break;
                    case "Tm": tm = line = new double[]{n(a, 0), n(a, 1), n(a, 2), n(a, 3), n(a, 4), n(a, 5)}; break;
                    case "T*": move(0, -s.lead); break;
                    case "Tj": if (!a.isEmpty()) show(s, a.get(0)); break;
                    case "'": move(0, -s.lead); if (!a.isEmpty()) show(s, a.get(0)); break;
                    case "\"": s.word = n(a, 0); s.letter = n(a, 1); move(0, -s.lead); if (a.size() > 2) show(s, a.get(2)); break;
                    case "TJ":
                        if (a.isEmpty() || !(a.get(0) instanceof List)) break;
                        for (Object x : (List<?>) a.get(0)) {
                            if (x instanceof Number) step(s, -((Number) x).doubleValue() / 1000 * s.size * s.across);
                            else show(s, x);
                        }
                        break;
                    // colours: what is white can't be seen
                    case "g": s.white = n(a, 0) > 0.97; break;
                    case "G": s.whiteLine = n(a, 0) > 0.97; break;
                    case "rg": s.white = n(a, 0) > 0.97 && n(a, 1) > 0.97 && n(a, 2) > 0.97; break;
                    case "RG": s.whiteLine = n(a, 0) > 0.97 && n(a, 1) > 0.97 && n(a, 2) > 0.97; break;
                    case "k": s.white = n(a, 0) + n(a, 1) + n(a, 2) + n(a, 3) < 0.03; break;
                    case "K": s.whiteLine = n(a, 0) + n(a, 1) + n(a, 2) + n(a, 3) < 0.03; break;
                    case "sc": case "scn": s.white = pale(a); break;
                    case "SC": case "SCN": s.whiteLine = pale(a); break;
                    case "cs": s.white = false; break;
                    case "CS": s.whiteLine = false; break;
                    // drawing
                    case "m": px = n(a, 0); py = n(a, 1); point(s, px, py); break;
                    case "l": px = n(a, 0); py = n(a, 1); point(s, px, py); parts++; break;
                    case "c": point(s, n(a, 0), n(a, 1)); point(s, n(a, 2), n(a, 3)); point(s, n(a, 4), n(a, 5)); parts++; curves++; break;
                    case "v": case "y": point(s, n(a, 0), n(a, 1)); point(s, n(a, 2), n(a, 3)); parts++; curves++; break;
                    case "re":
                        point(s, n(a, 0), n(a, 1)); point(s, n(a, 0) + n(a, 2), n(a, 1) + n(a, 3));
                        point(s, n(a, 0) + n(a, 2), n(a, 1)); point(s, n(a, 0), n(a, 1) + n(a, 3));
                        parts++;
                        break;
                    case "W": case "W*": cut = true; break;
                    case "S": case "s": paint(s, true, false); break;
                    case "f": case "F": case "f*": paint(s, false, true); break;
                    case "B": case "B*": case "b": case "b*": paint(s, true, true); break;
                    case "n": paint(s, false, false); break;
                    case "sh": shape(s.clip.clone(), s, false, 9, 9, false); break;
                    case "BI": picture(s); skipImage(lx); break;
                    case "Do": {
                        Map<String, Object> xs = PdfOutline.dict(doc.resolve(res.get("XObject")));
                        Object x = xs == null || a.isEmpty() ? null : xs.get(PdfOutline.str(a.get(0)));
                        String kind = x == null ? "" : kind(x);
                        if (kind.equals("Image")) picture(s);
                        else if (kind.equals("Form") && depth < 12) {
                            Object form = fetch(x);
                            if (!(form instanceof PdfOutline.Stream)) break;
                            Map<String, Object> d = ((PdfOutline.Stream) form).dict;
                            State in = s.copy();
                            double[] fm = numbers(d.get("Matrix"), 6), bb = numbers(d.get("BBox"), 4), tw = tm, lw = line;
                            if (fm != null) in.m = mul(fm, in.m);
                            if (bb != null) in.clip = meet(in.clip, area(in.m, bb));
                            Map<String, Object> own = PdfOutline.dict(doc.resolve(d.get("Resources")));
                            try { run(bytes((PdfOutline.Stream) form), own != null ? own : res, in, depth + 1); } catch (IOException ignored) {}
                            tm = tw; line = lw; box = null; parts = curves = 0;
                        }
                        break;
                    }
                    case "BMC": case "BDC": mark(a, res); break;
                    case "EMC": if (!marks.isEmpty()) { String was = marks.pop(); if (was.equals("aside")) asides--; if (was.equals("instead")) instead = null; } break;
                    default:
                }
                a.clear();
            }
        }

        boolean pale(List<Object> a) {
            if (a.isEmpty()) return false;
            for (Object o : a) if (!(o instanceof Number)) return false;
            if (a.size() == 4) return n(a, 0) + n(a, 1) + n(a, 2) + n(a, 3) < 0.03;
            if (a.size() == 2) return false;
            for (int i = 0; i < a.size(); i++) if (n(a, i) <= 0.97) return false;
            return a.size() == 3;       // one number may as well be a full dose of black
        }

        void mark(List<Object> a, Map<String, Object> res) throws IOException {
            String tag = a.isEmpty() ? null : PdfOutline.str(a.get(0)), what = "";
            Object o = a.size() > 1 ? a.get(1) : null;
            if (o instanceof PdfOutline.Name) { Map<String, Object> ps = PdfOutline.dict(doc.resolve(res.get("Properties"))); o = ps == null ? null : doc.resolve(ps.get(((PdfOutline.Name) o).v)); }
            Map<String, Object> d = PdfOutline.dict(o);
            if ("Artifact".equals(tag) && d != null && "Pagination".equals(PdfOutline.str(doc.resolve(d.get("Type"))))) { what = "aside"; asides++; }
            Object t = d == null || instead != null ? null : doc.resolve(d.get("ActualText"));
            if (t instanceof PdfOutline.Str) { what = "instead"; instead = PdfOutline.text(((PdfOutline.Str) t).b); }
            marks.push(what);
        }

        PdfFont font(Map<String, Object> res, String name) throws IOException {
            Map<String, Object> fs = PdfOutline.dict(doc.resolve(res.get("Font")));
            Object r = fs == null ? null : fs.get(name);
            if (r == null) return null;
            Object key = r instanceof PdfOutline.Ref ? (Object) ((PdfOutline.Ref) r).num : r;
            PdfFont f = fonts.get(key);
            if (f == null) {
                Map<String, Object> d = PdfOutline.dict(doc.resolve(r));
                if (d == null) return null;
                fonts.put(key, f = PdfFont.read(PdfInk.this, d));
            }
            return f;
        }

        void move(double x, double y) { tm = line = mul(new double[]{1, 0, 0, 1, x, y}, line); }
        void step(State s, double by) { tm = s.font != null && s.font.vertical ? mul(new double[]{1, 0, 0, 1, 0, by}, tm) : mul(new double[]{1, 0, 0, 1, by, 0}, tm); }

        void show(final State s, Object o) {
            if (!(o instanceof PdfOutline.Str) || s.font == null) return;
            final PdfFont f = s.font;
            f.show(((PdfOutline.Str) o).b, new PdfFont.Out() { public void glyph(String t, double width, boolean sp) {
                double[] m = mul(mul(new double[]{s.size * s.across, 0, 0, s.size, 0, s.rise}, tm), s.m);
                double go = f.vertical ? -s.size : (width * s.size + s.letter + (sp ? s.word : 0)) * s.across;
                boolean blank = true;
                for (int i = 0; i < t.length() && blank; i++) blank = TextIndex.ws(t.charAt(i)) || t.charAt(i) == '\u00ad' && instead == null;
                if (instead != null) {
                    // the first letter carries all of it, the others none
                    t = instead; instead = "";
                    blank = t.trim().isEmpty();
                    if (t.isEmpty() && !out.glyphs.isEmpty()) { Glyph g = out.glyphs.get(out.glyphs.size() - 1); double[] e = mul(new double[]{1, 0, 0, 1, width, 0}, m); if (g.turn == 0) g.x1 = Math.max(g.x1, (float) e[4]); }
                }
                if (blank) { if (!t.isEmpty()) space = true; }
                else {
                    Glyph g = new Glyph();
                    g.s = t;
                    g.font = f;
                    double tall = Math.hypot(m[2], m[3]), wide = Math.hypot(m[0], m[1]);
                    g.size = (float) (tall * f.em);
                    g.x0 = (float) m[4]; g.y = (float) m[5];
                    g.x1 = (float) (m[4] + m[0] * width);
                    double slant = wide == 0 ? 0 : Math.toDegrees(Math.atan2(m[1], m[0]));
                    g.turn = (byte) (Math.abs(slant) < 4 ? 0 : Math.abs(slant - 90) < 4 ? 1 : Math.abs(Math.abs(slant) - 180) < 4 ? 2 : Math.abs(slant + 90) < 4 ? 3 : 4);
                    if (f.vertical && g.turn == 0) g.turn = 1;
                    g.space = space;
                    g.ghost = s.mode == 3 || s.mode == 7;
                    g.aside = asides > 0;
                    if (g.x1 < g.x0) { float x = g.x0; g.x0 = g.x1; g.x1 = x; }
                    // what is cut off by the edge of the paper or of a box isn't there to be read
                    double cy = g.y - g.size * 0.3, cx = (g.x0 + g.x1) / 2;
                    if (g.size > 0.5 && cx >= s.clip[0] - 1 && cx <= s.clip[2] + 1 && cy >= s.clip[1] - 1 && cy <= s.clip[3] + 1) { out.glyphs.add(g); space = false; }
                }
                step(s, go);
            } });
        }

        void point(State s, double x, double y) {
            double u = x * s.m[0] + y * s.m[2] + s.m[4], v = x * s.m[1] + y * s.m[3] + s.m[5];
            if (box == null) box = new double[]{u, v, u, v};
            else { box[0] = Math.min(box[0], u); box[1] = Math.min(box[1], v); box[2] = Math.max(box[2], u); box[3] = Math.max(box[3], v); }
        }

        double[] area(double[] m, double[] r) {
            double[] o = {1e9, 1e9, -1e9, -1e9};
            for (int i = 0; i < 4; i++) {
                double x = r[i % 2 * 2], y = r[i / 2 * 2 + 1], u = x * m[0] + y * m[2] + m[4], v = x * m[1] + y * m[3] + m[5];
                o[0] = Math.min(o[0], u); o[1] = Math.min(o[1], v); o[2] = Math.max(o[2], u); o[3] = Math.max(o[3], v);
            }
            return o;
        }

        double[] meet(double[] a, double[] b) { return new double[]{Math.max(a[0], b[0]), Math.max(a[1], b[1]), Math.min(a[2], b[2]), Math.min(a[3], b[3])}; }

        void paint(State s, boolean line, boolean fill) {
            if (box != null) {
                if (line && !s.whiteLine || fill && !s.white) shape(box, s, false, parts, curves, line);
                if (cut) s.clip = meet(s.clip, box);
            }
            box = null; parts = curves = 0; cut = false;
        }

        void shape(double[] b, State s, boolean image, int parts, int curves, boolean stroke) {
            b = meet(b, s.clip);
            if (b[2] < b[0] || b[3] < b[1] || out.shapes.size() > 60000) return;
            Shape p = new Shape();
            p.x0 = (float) b[0]; p.y0 = (float) b[1]; p.x1 = (float) b[2]; p.y1 = (float) b[3];
            p.image = image; p.parts = parts; p.curves = curves; p.stroke = stroke;
            out.shapes.add(p);
        }

        void picture(State s) { shape(area(s.m, new double[]{0, 0, 1, 1}), s, true, 0, 0, false); }

        /** Past the data of a picture that is written in the page itself. */
        void skipImage(PdfOutline.Lex lx) {
            while (lx.p < lx.end) { Object o = lx.nextRaw(); if (o instanceof PdfOutline.Keyword && ((PdfOutline.Keyword) o).v.equals("ID")) break; }
            for (int i = lx.p + 1; i + 2 < lx.end; i++) {
                if (lx.b[i] != 'E' || lx.b[i + 1] != 'I' || !lx.ws(lx.b[i - 1] & 0xff) || !lx.ws(lx.b[i + 2] & 0xff)) continue;
                boolean text = true;        // the data can hold these letters by chance: what follows must read as orders
                for (int k = i + 2; k < Math.min(lx.end, i + 12) && text; k++) text = (lx.b[k] & 0xff) < 127 && ((lx.b[k] & 0xff) >= 32 || lx.ws(lx.b[k] & 0xff));
                if (text) { lx.p = i + 2; return; }
            }
            lx.p = lx.end;
        }
    }
}
