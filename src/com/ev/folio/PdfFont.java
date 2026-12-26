package com.ev.folio;

import java.io.IOException;
import java.util.*;

/**
 * One font of a PDF, as far as its words go: which letters a code stands for and how wide they are. What the letters look
 * like is Android's business; this only has to know what is written, and whether it is bold, slanted or a typewriter's.
 */
final class PdfFont {
    /** Stands for a letter the PDF doesn't name: its page is then shown as a picture. */
    static final char LOST = '\ufffd';

    interface Out { /** One letter (or a few, as in fi) and its width as a part of the letter size. */ void glyph(String s, double width, boolean space); }

    String name = "";
    boolean bold, italic, mono, math;
    /** Codes of more than one byte, and lines that run from top to bottom. */
    boolean wide, vertical;
    /** Type 3 fonts have their own measure; how large a letter is when the size is 1. */
    double unit = 0.001, em = 1;
    private final String[] letters = new String[256];
    private final double[] widths = new double[256];
    private CMap to, codes;
    private final Map<Integer, Double> cidWidths = new HashMap<>();
    private double usual = 1000;
    /** 1: the codes are Unicode already. */
    private boolean unicode;

    /** Reads the font; what is missing or damaged is guessed. */
    static PdfFont read(PdfInk ink, Map<String, Object> d) {
        PdfFont f = new PdfFont();
        try { f.fill(ink, d); } catch (Exception ignored) {}
        return f;
    }

    private void fill(PdfInk ink, Map<String, Object> d) throws IOException {
        String type = PdfOutline.str(ink.get(d, "Subtype"));
        Map<String, Object> about = d;
        wide = "Type0".equals(type);
        if (wide) {
            Object kids = ink.get(d, "DescendantFonts");
            Map<String, Object> k = kids instanceof List && !((List<?>) kids).isEmpty() ? PdfOutline.dict(ink.doc.resolve(((List<?>) kids).get(0))) : null;
            if (k != null) about = k;
        }
        String base = PdfOutline.str(ink.get(d, "BaseFont"));
        name = base == null ? "" : base.replaceFirst("^[A-Z]{6}\\+", "");
        Map<String, Object> desc = PdfOutline.dict(ink.get(about, "FontDescriptor"));
        looks(ink, desc);
        Object t = ink.get(d, "ToUnicode");
        if (t instanceof PdfOutline.Stream) to = CMap.read(ink.bytes((PdfOutline.Stream) t));
        if (to != null && to.empty()) to = null;
        if (wide) many(ink, d, about); else single(ink, d, type, desc);
    }

    private void looks(PdfInk ink, Map<String, Object> desc) throws IOException {
        String n = name.toLowerCase(Locale.ROOT);
        int flags = desc == null ? 0 : (int) ink.num(desc, "Flags", 0);
        bold = n.matches(".*(bold|black|heavy|demi|-bd|cmbx|cmb10|sfbx|ptmb|phvb|ecbx).*") || (flags & 1 << 18) != 0 || desc != null && ink.num(desc, "FontWeight", 400) >= 600;
        italic = n.matches(".*(italic|oblique|slanted|-it\\b|-ital|cmti|cmsl|cmmi|sfti|ecti|ptmri).*") || (flags & 1 << 6) != 0 || desc != null && Math.abs(ink.num(desc, "ItalicAngle", 0)) > 2;
        mono = n.matches(".*(courier|mono|consol|menlo|typewriter|cmtt|sftt|ectt|inconsolata|andale).*") || (flags & 1) != 0 && !n.contains("math");
        math = n.matches(".*(cmmi|cmsy|cmex|cmbsy|msam|msbm|eufm|eusm|rsfs|lasy|math|mtmi|mtsy|mtex|stmary|txsy|txex|pxsy|pxex).*") && !n.contains("mathjax_main");
    }

    // ---- fonts with one byte for a letter ----
    private void single(PdfInk ink, Map<String, Object> d, String type, Map<String, Object> desc) throws IOException {
        Object e = ink.get(d, "Encoding");
        Map<String, Object> ed = PdfOutline.dict(e);
        String kind = e instanceof PdfOutline.Name ? PdfOutline.str(e) : ed == null ? null : PdfOutline.str(ink.get(ed, "BaseEncoding"));
        String low = name.toLowerCase(Locale.ROOT);
        boolean dings = low.contains("dingbat"), wings = low.contains("wingding") || low.contains("webding"), symbol = low.startsWith("symbol");
        boolean own = desc != null && ((int) ink.num(desc, "Flags", 0) & 4) != 0;
        for (int c = 0; c < 256; c++) {
            char u;
            if (dings || wings) u = sign(c, wings);
            else if (symbol && kind == null) u = c >= 32 && c - 32 < SYMBOL.length() ? SYMBOL.charAt(c - 32) : 0;
            else if ("MacRomanEncoding".equals(kind)) u = c < 32 ? 0 : c < 127 ? (char) c : c < 128 ? 0 : MAC.charAt(c - 128);
            else if ("WinAnsiEncoding".equals(kind) || kind == null && "TrueType".equals(type)) u = win(c);
            else u = c < 32 || c == 127 ? 0 : c == 39 ? '\u2019' : c == 96 ? '\u2018' : c < 127 ? (char) c : STANDARD.charAt(c - 128);
            if (u != 0) letters[c] = String.valueOf(u);
        }
        if ("Type3".equals(type)) Arrays.fill(letters, null);
        else if (kind == null && !symbol && !dings && !wings && desc != null && ink.get(desc, "FontFile") instanceof PdfOutline.Stream) builtIn(ink.bytes((PdfOutline.Stream) ink.get(desc, "FontFile")));
        Object diff = ed == null ? null : ink.get(ed, "Differences");
        if (diff instanceof List) {
            int c = 0;
            for (Object o : (List<?>) diff) {
                o = ink.doc.resolve(o);
                if (o instanceof Number) c = ((Number) o).intValue();
                else if (o instanceof PdfOutline.Name && c >= 0 && c < 256) { letters[c] = named(((PdfOutline.Name) o).v, c); c++; }
            }
        }
        // TeX's own letters keep fi and its kind here, whatever the file forgets to say
        if (low.matches("(cm|sf|lm)(r|b|bx|ti|sl|ss|csc|bxti|bxsl|ssbx|ssi|dunh|rm|ro|ri)\\w*\\d+")) for (int c = 11; c < 16; c++) if (letters[c] == null || letters[c].indexOf(LOST) >= 0) letters[c] = new String[]{"ff", "fi", "fl", "ffi", "ffl"}[c - 11];
        if (to != null) for (int c = 0; c < 256; c++) { String s = clean(to.text(c), wings, dings); if (s != null) letters[c] = s; }
        // how wide they are
        Object w = ink.get(d, "Widths");
        int first = (int) ink.num(d, "FirstChar", 0);
        double none = desc == null ? 0 : ink.num(desc, "MissingWidth", 0);
        boolean type3 = "Type3".equals(type);
        if (type3) {
            double[] m = ink.numbers(d.get("FontMatrix"), 6), box = ink.numbers(d.get("FontBBox"), 4);
            if (m != null && m[0] != 0) unit = Math.abs(m[0]);
            double tall = box == null || m == null ? 0 : Math.abs((box[3] - box[1]) * m[3]);
            if (tall > 0) em = tall / 1.15;
        }
        double sum = 0;
        int n = 0;
        for (int c = 0; c < 256; c++) {
            double v = -1;
            if (w instanceof List && c >= first && c - first < ((List<?>) w).size()) {
                Object x = ink.doc.resolve(((List<?>) w).get(c - first));
                if (x instanceof Number) v = ((Number) x).doubleValue();
            }
            if (v < 0) v = w instanceof List ? none : guess(c, low);
            widths[c] = v;
            if (v > 0) { sum += v; n++; }
        }
        if (type3 && em == 1 && n > 0) em = sum / n * unit / 0.5;
        if (!mono && n > 20 && w instanceof List && !type3) {
            boolean same = true;
            for (int c = 'a'; c <= 'z'; c++) same &= widths[c] == widths['i'];
            mono = same && widths['i'] > 0 && widths['W'] == widths['i'];
        }
        // some files say so of every font
        if (mono && widths['i'] > 0 && widths['m'] > widths['i'] * 1.1) mono = false;
    }

    /** A letter by its name, or by its number where the name is only that (a65, as TeX's old fonts of dots have it). */
    private static String named(String n, int c) {
        String s = letter(n, null);
        if (s == null || s.indexOf(LOST) < 0 || !n.matches("[A-Za-z]{1,2}" + c)) return s;
        if (c >= 32 && c < 127) return String.valueOf((char) c);
        int k = "\u000b\u000c\r\u000e\u000f\u0010\u0011\u0015\u0016\u001b\u001c\u001d\u001e\u001f".indexOf((char) c);
        return k < 0 ? s : new String[]{"ff", "fi", "fl", "ffi", "ffl", "\u201c", "\u201d", "\u2013", "\u2014", "ff", "fi", "fl", "ffi", "ffl"}[k];
    }

    static char win(int c) { return c < 32 || c == 127 ? 0 : c < 128 || c >= 160 ? (char) (c == 173 ? '-' : c) : WINDOWS.charAt(c - 128); }

    /** The widths of the fonts every PDF reader has, which a file needn't give. */
    private static double guess(int c, String name) {
        if (name.contains("courier")) return 600;
        short[] w = name.contains("times") ? TIMES : HELVETICA;
        return c >= 32 && c - 32 < w.length ? w[c - 32] : 550;
    }

    /** The list of codes at the start of an old Type 1 font: dup 65 /A put. */
    private void builtIn(byte[] font) {
        String s = new String(font, 0, Math.min(font.length, 20000), java.nio.charset.StandardCharsets.ISO_8859_1);
        int from = s.indexOf("/Encoding"), end = s.indexOf("eexec");
        if (from < 0 || s.startsWith("StandardEncoding", from + 10)) return;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("dup\\s+(\\d{1,3})\\s*/(\\S+)\\s+put").matcher(s.substring(from, end > from ? end : s.length()));
        boolean any = false;
        while (m.find()) {
            int c = Integer.parseInt(m.group(1));
            if (c > 255) continue;
            if (!any) { Arrays.fill(letters, null); any = true; }
            letters[c] = letter(m.group(2), null);
        }
    }

    // ---- fonts with several bytes for a letter ----
    private void many(PdfInk ink, Map<String, Object> d, Map<String, Object> kid) throws IOException {
        Object e = ink.get(d, "Encoding");
        if (e instanceof PdfOutline.Stream) {
            codes = CMap.read(ink.bytes((PdfOutline.Stream) e));
            vertical = ink.num(((PdfOutline.Stream) e).dict, "WMode", 0) == 1;
        } else if (e instanceof PdfOutline.Name) {
            String n = PdfOutline.str(e);
            vertical = n.endsWith("-V");
            unicode = n.matches("Uni.*(UCS2|UTF16).*");
        }
        usual = ink.num(kid, "DW", 1000);
        Object w = ink.get(kid, "W");
        if (w instanceof List) widths((List<?>) w, ink);
        if (new HashSet<>(cidWidths.values()).size() > 4) mono = false;
    }

    private void widths(List<?> l, PdfInk ink) throws IOException {
        for (int i = 0; i + 1 < l.size(); ) {
            Object a = ink.doc.resolve(l.get(i)), b = ink.doc.resolve(l.get(i + 1));
            if (!(a instanceof Number)) return;
            int c = ((Number) a).intValue();
            if (b instanceof List) {
                for (Object o : (List<?>) b) { o = ink.doc.resolve(o); if (o instanceof Number) cidWidths.put(c, ((Number) o).doubleValue()); c++; }
                i += 2;
            } else {
                Object v = i + 2 < l.size() ? ink.doc.resolve(l.get(i + 2)) : null;
                if (!(b instanceof Number) || !(v instanceof Number)) return;
                for (int k = c, last = Math.min(((Number) b).intValue(), c + 70000); k <= last; k++) cidWidths.put(k, ((Number) v).doubleValue());
                i += 3;
            }
        }
    }

    /** Everything a string in the page's text stands for, letter by letter. */
    void show(byte[] b, Out out) {
        if (!wide) {
            for (byte x : b) {
                int c = x & 0xff;
                String s = letters[c];
                out.glyph(s != null ? s : widths[c] == 0 ? "" : c == 32 ? " " : String.valueOf(LOST), widths[c] * unit, c == 32);
            }
            return;
        }
        for (int i = 0; i < b.length; ) {
            int n = Math.min(b.length - i, codes != null ? codes.length(b, i) : 2), c = 0;
            for (int k = 0; k < n; k++) c = c << 8 | b[i + k] & 0xff;
            i += n;
            int cid = codes != null ? codes.cid(c) : c;
            String s = to == null ? null : clean(to.text(c), false, false);
            if (s == null && unicode) s = String.valueOf((char) c);
            Double w = cidWidths.get(cid);
            double wd = (w != null ? w : usual) / 1000;
            // a narrow one that a careful file leaves out of its list is a kind of space
            boolean blank = s == null && to != null && wd < 0.35;
            out.glyph(s != null ? s : wd == 0 ? "" : blank ? " " : String.valueOf(LOST), wd, blank || n == 1 && c == 32);
        }
    }

    /** What the PDF says a code stands for, or null when that is nothing: controls, or the private letters of a symbol font. */
    private String clean(String s, boolean wings, boolean dings) {
        if (s == null || s.isEmpty()) return null;
        char c = s.charAt(0);
        if (c == 0 || c == LOST || c < ' ' && c != '\t' && s.length() == 1) return null;
        if (c >= 0xf000 && c <= 0xf0ff && s.length() == 1) {
            int k = c - 0xf000;
            String low = name.toLowerCase(Locale.ROOT);
            char u = low.startsWith("symbol") ? k >= 32 && k - 32 < SYMBOL.length() ? SYMBOL.charAt(k - 32) : 0 : low.contains("wingding") || low.contains("webding") ? sign(k, true) : 0;
            return u != 0 ? String.valueOf(u) : null;
        }
        if (c >= 0xe000 && c < 0xf900) return null;
        return s;
    }

    /** The signs of the dingbat fonts that turn up in text; the rest are nearly always used as bullets. */
    private static char sign(int c, boolean wings) {
        if (c < 32) return 0;
        if (c == 32) return ' ';
        String from = wings ? "\u00a7lnqu\u0076\u00d8\u00fc\u00fb\u00e0\u00a8" : "lnqtsuHvw46\u00d4", to = wings ? "\u25aa\u25cf\u25a0\u2751\u25c6\u2756\u27a2\u2713\u2717\u2192\u25fb" : "\u25cf\u25a0\u2751\u25bc\u25b2\u25c6\u2605\u2756\u25d7\u2714\u2716\u2192";
        int k = from.indexOf((char) c);
        return k >= 0 ? to.charAt(k) : '\u2022';
    }

    private static final Map<String, Integer> GLYPHS = new HashMap<>();

    /** A letter by its name in the font: "quoteright", "uni2019", "f_i", "a.sc". */
    static String letter(String n, String none) {
        synchronized (GLYPHS) {
            if (GLYPHS.isEmpty()) { String[] t = NAMES.trim().split(" "); for (int i = 0; i + 1 < t.length; i += 2) GLYPHS.put(t[i], Integer.parseInt(t[i + 1], 16)); }
        }
        if (n.equals(".notdef")) return null;
        int dot = n.indexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        if (n.length() == 1 || n.equals("ff") || n.equals("fi") || n.equals("fl") || n.equals("ffi") || n.equals("ffl")) return n;
        if (n.equals("circlecopyrt")) return "\u00a9";
        Integer u = GLYPHS.get(n);
        if (u != null) return String.valueOf((char) (int) u);
        if (n.indexOf('_') > 0) {
            StringBuilder sb = new StringBuilder();
            for (String p : n.split("_")) { String s = p.isEmpty() ? "" : letter(p, null); if (s == null) return String.valueOf(LOST); sb.append(s); }
            return sb.toString();
        }
        try {
            if (n.matches("uni([0-9A-Fa-f]{4})+")) {
                StringBuilder sb = new StringBuilder();
                for (int i = 3; i < n.length(); i += 4) sb.append((char) Integer.parseInt(n.substring(i, i + 4), 16));
                return sb.toString();
            }
            if (n.matches("u[0-9A-Fa-f]{4,6}")) return new String(Character.toChars(Integer.parseInt(n.substring(1), 16)));
        } catch (Exception ignored) {}
        return String.valueOf(LOST);
    }

    /** A list from codes to letters (ToUnicode), or from codes to a font's own numbers. */
    static final class CMap {
        private final Map<Integer, String> one = new HashMap<>();
        private final List<int[]> ranges = new ArrayList<>(), cids = new ArrayList<>();
        private final List<String> starts = new ArrayList<>();
        /** For each number of bytes, the lowest and highest code. */
        private final List<int[]> spaces = new ArrayList<>();

        boolean empty() { return one.isEmpty() && ranges.isEmpty(); }

        static int code(Object o) {
            if (!(o instanceof PdfOutline.Str)) return -1;
            int c = 0;
            for (byte x : ((PdfOutline.Str) o).b) c = c << 8 | x & 0xff;
            return c;
        }

        static String text(Object o) { return o instanceof PdfOutline.Str ? new String(((PdfOutline.Str) o).b, java.nio.charset.StandardCharsets.UTF_16BE) : ""; }

        static CMap read(byte[] b) {
            CMap m = new CMap();
            PdfOutline.Lex lx = new PdfOutline.Lex(b, 0, b.length);
            List<Object> args = new ArrayList<>();
            while (lx.p < lx.end) {
                Object o = lx.nextRaw();
                if (!(o instanceof PdfOutline.Keyword)) { if (o != null) args.add(o); continue; }
                String k = ((PdfOutline.Keyword) o).v;
                int n = args.size();
                if (k.equals("endbfchar")) for (int i = 0; i + 1 < n; i += 2) { if (text(args.get(i + 1)).length() > 0) m.one.put(code(args.get(i)), text(args.get(i + 1))); }
                else if (k.equals("endbfrange")) for (int i = 0; i + 2 < n; i += 3) {
                    int lo = code(args.get(i)), hi = code(args.get(i + 1));
                    Object to = args.get(i + 2);
                    if (lo < 0 || hi < lo) continue;
                    if (to instanceof List) { int c = lo; for (Object x : (List<?>) to) if (c <= hi) m.one.put(c++, text(x)); }
                    else if (text(to).length() > 0) { m.ranges.add(new int[]{lo, hi}); m.starts.add(text(to)); }
                } else if (k.equals("endcodespacerange")) for (int i = 0; i + 1 < n; i += 2) { if (args.get(i) instanceof PdfOutline.Str) m.spaces.add(new int[]{((PdfOutline.Str) args.get(i)).b.length, code(args.get(i)), code(args.get(i + 1))}); }
                else if (k.equals("endcidrange")) for (int i = 0; i + 2 < n; i += 3) { if (args.get(i + 2) instanceof Number) m.cids.add(new int[]{code(args.get(i)), code(args.get(i + 1)), ((Number) args.get(i + 2)).intValue()}); }
                else if (k.equals("endcidchar")) for (int i = 0; i + 1 < n; i += 2) { if (args.get(i + 1) instanceof Number) m.cids.add(new int[]{code(args.get(i)), code(args.get(i)), ((Number) args.get(i + 1)).intValue()}); }
                args.clear();
            }
            return m;
        }

        String text(int c) {
            String s = one.get(c);
            if (s != null) return s;
            for (int i = 0; i < ranges.size(); i++) {
                int[] r = ranges.get(i);
                if (c < r[0] || c > r[1]) continue;
                s = starts.get(i);
                return s.substring(0, s.length() - 1) + (char) (s.charAt(s.length() - 1) + c - r[0]);
            }
            return null;
        }

        int cid(int c) {
            for (int[] r : cids) if (c >= r[0] && c <= r[1]) return r[2] + c - r[0];
            return cids.isEmpty() ? c : 0;
        }

        /** How many bytes the next code has. */
        int length(byte[] b, int at) {
            int c = 0;
            for (int n = 1; n <= 4 && at + n <= b.length; n++) {
                c = c << 8 | b[at + n - 1] & 0xff;
                for (int[] s : spaces) if (s[0] == n && c >= s[1] && c <= s[2]) return n;
            }
            return spaces.isEmpty() ? 2 : spaces.get(0)[0];
        }
    }

    // What the codes from 128 on stand for in the three ways a PDF may count letters, and the letters of the Symbol font
    // from 32 on; \u0000 is none.
    private static final String STANDARD = "\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000"
            + "\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u00a1\u00a2\u00a3\u2044\u00a5\u0192\u00a7\u00a4\u0027\u201c\u00ab\u2039\u203a\u0000\u0000"
            + "\u0000\u2013\u2020\u2021\u00b7\u0000\u00b6\u2022\u201a\u201e\u201d\u00bb\u2026\u2030\u0000\u00bf\u0000\u0060\u00b4\u02c6\u02dc\u00af\u02d8\u02d9"
            + "\u00a8\u0000\u02da\u00b8\u0000\u02dd\u02db\u02c7\u2014\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000"
            + "\u0000\u00c6\u0000\u00aa\u0000\u0000\u0000\u0000\u0141\u00d8\u0152\u00ba\u0000\u0000\u0000\u0000\u0000\u00e6\u0000\u0000\u0000\u0131\u0000\u0000"
            + "\u0142\u00f8\u0153\u00df\u0000\u0000\u0000\u0000";
    private static final String MAC = "\u00c4\u00c5\u00c7\u00c9\u00d1\u00d6\u00dc\u00e1\u00e0\u00e2\u00e4\u00e3\u00e5\u00e7\u00e9\u00e8\u00ea\u00eb\u00ed\u00ec\u00ee\u00ef\u00f1\u00f3"
            + "\u00f2\u00f4\u00f6\u00f5\u00fa\u00f9\u00fb\u00fc\u2020\u00b0\u00a2\u00a3\u00a7\u2022\u00b6\u00df\u00ae\u00a9\u2122\u00b4\u00a8\u2260\u00c6\u00d8"
            + "\u221e\u00b1\u2264\u2265\u00a5\u00b5\u2202\u2211\u220f\u03c0\u222b\u00aa\u00ba\u03a9\u00e6\u00f8\u00bf\u00a1\u00ac\u221a\u0192\u2248\u2206\u00ab"
            + "\u00bb\u2026\u00a0\u00c0\u00c3\u00d5\u0152\u0153\u2013\u2014\u201c\u201d\u2018\u2019\u00f7\u25ca\u00ff\u0178\u2044\u20ac\u2039\u203a\ufb01\ufb02"
            + "\u2021\u00b7\u201a\u201e\u2030\u00c2\u00ca\u00c1\u00cb\u00c8\u00cd\u00ce\u00cf\u00cc\u00d3\u00d4\uf8ff\u00d2\u00da\u00db\u00d9\u0131\u02c6\u02dc"
            + "\u00af\u02d8\u02d9\u02da\u00b8\u02dd\u02db\u02c7";
    private static final String WINDOWS = "\u20ac\u2022\u201a\u0192\u201e\u2026\u2020\u2021\u02c6\u2030\u0160\u2039\u0152\u2022\u017d\u2022\u2022\u2018\u2019\u201c\u201d\u2022\u2013\u2014"
            + "\u02dc\u2122\u0161\u203a\u0153\u2022\u017e\u0178";
    private static final String SYMBOL = "\u0020\u0021\u2200\u0023\u2203\u0025\u0026\u220b\u0028\u0029\u2217\u002b\u002c\u2212\u002e\u002f\u0030\u0031\u0032\u0033\u0034\u0035\u0036\u0037"
            + "\u0038\u0039\u003a\u003b\u003c\u003d\u003e\u003f\u2245\u0391\u0392\u03a7\u2206\u0395\u03a6\u0393\u0397\u0399\u03d1\u039a\u039b\u039c\u039d\u039f"
            + "\u03a0\u0398\u03a1\u03a3\u03a4\u03a5\u03c2\u2126\u039e\u03a8\u0396\u005b\u2234\u005d\u22a5\u005f\u0000\u03b1\u03b2\u03c7\u03b4\u03b5\u03c6\u03b3"
            + "\u03b7\u03b9\u03d5\u03ba\u03bb\u00b5\u03bd\u03bf\u03c0\u03b8\u03c1\u03c3\u03c4\u03c5\u03d6\u03c9\u03be\u03c8\u03b6\u007b\u007c\u007d\u223c\u0000"
            + "\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000"
            + "\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u20ac\u03d2\u2032\u2264\u2044\u221e\u0192\u2663\u2666\u2665\u2660\u2194\u2190\u2191\u2192\u2193"
            + "\u00b0\u00b1\u2033\u2265\u00d7\u221d\u2202\u2022\u00f7\u2260\u2261\u2248\u2026\u0000\u0000\u21b5\u2135\u2111\u211c\u2118\u2297\u2295\u2205\u2229"
            + "\u222a\u2283\u2287\u2284\u2282\u2286\u2208\u2209\u2220\u2207\u00ae\u00a9\u2122\u220f\u221a\u22c5\u00ac\u2227\u2228\u21d4\u21d0\u21d1\u21d2\u21d3"
            + "\u25ca\u27e8\u00ae\u00a9\u2122\u2211\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u27e9\u222b\u2320\u0000\u2321\u0000\u0000"
            + "\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000";
    private static final short[] HELVETICA = {278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
            1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
            333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556, 556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584};
    private static final short[] TIMES = {250, 333, 408, 500, 500, 833, 778, 180, 333, 333, 500, 564, 250, 333, 250, 278, 500, 500, 500, 500, 500, 500, 500, 500, 500, 500, 278, 278, 564, 564, 564, 444,
            921, 722, 667, 667, 722, 611, 556, 722, 722, 333, 389, 722, 611, 889, 722, 722, 556, 722, 667, 556, 611, 722, 722, 944, 722, 722, 611, 333, 278, 333, 469, 500,
            333, 444, 500, 444, 500, 444, 333, 500, 500, 278, 278, 500, 278, 778, 500, 500, 500, 500, 333, 389, 278, 500, 500, 722, 500, 500, 444, 480, 200, 480, 541};
    /** The names of letters in fonts, each with its Unicode number (from Adobe's list, and TeX's own names). */
    private static final String NAMES = "nbspace 20 nonbreakingspace 20 space 20 exclam 21 quotedbl 22 numbersign 23 dollar 24 percent 25 ampersand 26 quotesingle 27 parenleft 28 parenleftBig "
            + "28 parenleftBigg 28 parenleftbig 28 parenleftbigg 28 parenright 29 parenrightBig 29 parenrightBigg 29 parenrightbig 29 parenrightbigg 29 asterisk 2a "
            + "plus 2b comma 2c hyphen 2d hyphenminus 2d sfthyphen 2d softhyphen 2d period 2e period1 2e slash 2f zero 30 one 31 two 32 three 33 four 34 five 35 six "
            + "36 seven 37 eight 38 nine 39 colon 3a semicolon 3b less 3c equal 3d greater 3e question 3f at 40 A 41 B 42 C 43 D 44 E 45 F 46 G 47 H 48 I 49 J 4a K "
            + "4b L 4c M 4d N 4e O 4f P 50 Q 51 R 52 S 53 T 54 U 55 V 56 W 57 X 58 Y 59 Z 5a bracketleft 5b bracketleftBig 5b bracketleftbig 5b bracketleftbigg 5b "
            + "backslash 5c bracketright 5d bracketrightBig 5d bracketrightbig 5d bracketrightbigg 5d asciicircum 5e underscore 5f grave 60 a 61 b 62 c 63 d 64 e 65 "
            + "f 66 g 67 h 68 i 69 j 6a k 6b l 6c m 6d n 6e o 6f p 70 q 71 r 72 s 73 t 74 u 75 v 76 w 77 x 78 y 79 z 7a braceleft 7b braceleftbig 7b braceleftbigg 7b "
            + "bar 7c braceright 7d bracerightbig 7d bracerightbigg 7d asciitilde 7e exclamdown a1 cent a2 sterling a3 currency a4 yen a5 brokenbar a6 section a7 "
            + "dieresis a8 copyright a9 ordfeminine aa guillemotleft ab logicalnot ac registered ae macron af degree b0 plusminus b1 acute b4 mu b5 paragraph b6 "
            + "periodcentered b7 cedilla b8 ordmasculine ba guillemotright bb onequarter bc onehalf bd threequarters be questiondown bf Agrave c0 Aacute c1 "
            + "Acircumflex c2 Atilde c3 Adieresis c4 Aring c5 AE c6 Ccedilla c7 Egrave c8 Eacute c9 Ecircumflex ca Edieresis cb Igrave cc Iacute cd Icircumflex ce "
            + "Idieresis cf Eth d0 Ntilde d1 Ograve d2 Oacute d3 Ocircumflex d4 Otilde d5 Odieresis d6 multiply d7 Oslash d8 Ugrave d9 Uacute da Ucircumflex db "
            + "Udieresis dc Yacute dd Thorn de germandbls df agrave e0 aacute e1 acircumflex e2 atilde e3 adieresis e4 aring e5 ae e6 ccedilla e7 egrave e8 eacute e9 "
            + "ecircumflex ea edieresis eb igrave ec iacute ed icircumflex ee idieresis ef eth f0 ntilde f1 ograve f2 oacute f3 ocircumflex f4 otilde f5 odieresis f6 "
            + "divide f7 oslash f8 ugrave f9 uacute fa ucircumflex fb udieresis fc yacute fd thorn fe ydieresis ff Amacron 100 amacron 101 Abreve 102 abreve 103 "
            + "Aogonek 104 aogonek 105 Cacute 106 cacute 107 Ccircumflex 108 ccircumflex 109 Cdotaccent 10a cdotaccent 10b Ccaron 10c ccaron 10d Dcaron 10e dcaron "
            + "10f Dcroat 110 dcroat 111 Emacron 112 emacron 113 Ebreve 114 ebreve 115 Edotaccent 116 edotaccent 117 Eogonek 118 eogonek 119 Ecaron 11a ecaron 11b "
            + "Gcircumflex 11c gcircumflex 11d Gbreve 11e gbreve 11f Gdotaccent 120 gdotaccent 121 Hcircumflex 124 hcircumflex 125 Hbar 126 hbar 127 Itilde 128 "
            + "itilde 129 Imacron 12a imacron 12b Ibreve 12c ibreve 12d Iogonek 12e iogonek 12f Idotaccent 130 dotlessi 131 IJ 132 ij 133 Jcircumflex 134 jcircumflex "
            + "135 kgreenlandic 138 Lacute 139 lacute 13a Lcaron 13d lcaron 13e Ldot 13f ldot 140 Lslash 141 lslash 142 Nacute 143 nacute 144 Ncaron 147 ncaron 148 "
            + "napostrophe 149 Eng 14a eng 14b Omacron 14c omacron 14d Obreve 14e obreve 14f Ohungarumlaut 150 ohungarumlaut 151 OE 152 oe 153 Racute 154 racute 155 "
            + "Rcaron 158 rcaron 159 Sacute 15a sacute 15b Scircumflex 15c scircumflex 15d Scedilla 15e scedilla 15f Scaron 160 scaron 161 Tcommaaccent 162 Tcaron "
            + "164 tcaron 165 Tbar 166 tbar 167 Utilde 168 utilde 169 Umacron 16a umacron 16b Ubreve 16c ubreve 16d Uring 16e uring 16f Uhungarumlaut 170 "
            + "uhungarumlaut 171 Uogonek 172 uogonek 173 Wcircumflex 174 wcircumflex 175 Ycircumflex 176 ycircumflex 177 Ydieresis 178 Zacute 179 zacute 17a "
            + "Zdotaccent 17b zdotaccent 17c Zcaron 17d zcaron 17e longs 17f florin 192 Ohorn 1a0 ohorn 1a1 Uhorn 1af uhorn 1b0 Gcaron 1e6 gcaron 1e7 Aringacute 1fa "
            + "aringacute 1fb AEacute 1fc aeacute 1fd Oslashacute 1fe oslashacute 1ff dotlessj 237 circumflex 2c6 caron 2c7 breve 2d8 dotaccent 2d9 ring 2da ogonek "
            + "2db tilde 2dc hungarumlaut 2dd gravecomb 300 acutecomb 301 tildecomb 303 hookabovecomb 309 dotbelowcomb 323 negationslash 338 tonos 384 dieresistonos "
            + "385 Alphatonos 386 anoteleia 387 Epsilontonos 388 Etatonos 389 Iotatonos 38a Omicrontonos 38c Upsilontonos 38e Omegatonos 38f iotadieresistonos 390 "
            + "Alpha 391 Beta 392 Gamma 393 Epsilon 395 Zeta 396 Eta 397 Theta 398 Iota 399 Kappa 39a Lambda 39b Mu 39c Nu 39d Xi 39e Omicron 39f Pi 3a0 Rho 3a1 "
            + "Sigma 3a3 Tau 3a4 Upsilon 3a5 Phi 3a6 Chi 3a7 Psi 3a8 Iotadieresis 3aa Upsilondieresis 3ab alphatonos 3ac epsilontonos 3ad etatonos 3ae iotatonos 3af "
            + "upsilondieresistonos 3b0 alpha 3b1 beta 3b2 gamma 3b3 delta 3b4 epsilon 3b5 zeta 3b6 eta 3b7 theta 3b8 iota 3b9 kappa 3ba lambda 3bb nu 3bd xi 3be "
            + "omicron 3bf pi 3c0 rho 3c1 sigma1 3c2 sigma 3c3 tau 3c4 upsilon 3c5 phi 3c6 chi 3c7 psi 3c8 omega 3c9 iotadieresis 3ca upsilondieresis 3cb "
            + "omicrontonos 3cc upsilontonos 3cd omegatonos 3ce theta1 3d1 Upsilon1 3d2 phi1 3d5 omega1 3d6 epsilon1 3f5 Wgrave 1e80 wgrave 1e81 Wacute 1e82 wacute "
            + "1e83 Wdieresis 1e84 wdieresis 1e85 Ygrave 1ef2 ygrave 1ef3 figuredash 2012 endash 2013 emdash 2014 bardbl 2016 underscoredbl 2017 quoteleft 2018 "
            + "quoteright 2019 quotesinglbase 201a quotereversed 201b quotedblleft 201c quotedblright 201d quotedblbase 201e dagger 2020 daggerdbl 2021 bullet 2022 "
            + "onedotenleader 2024 twodotenleader 2025 ellipsis 2026 perthousand 2030 minute 2032 prime 2032 second 2033 guilsinglleft 2039 guilsinglright 203a "
            + "exclamdbl 203c fraction 2044 colonmonetary 20a1 franc 20a3 lira 20a4 peseta 20a7 dong 20ab Euro 20ac Ifraktur 2111 lscript 2113 weierstrass 2118 "
            + "Rfraktur 211c prescription 211e trademark 2122 Omega 2126 estimated 212e aleph 2135 onethird 2153 twothirds 2154 oneeighth 215b threeeighths 215c "
            + "fiveeighths 215d seveneighths 215e arrowleft 2190 arrowup 2191 arrowright 2192 arrowdown 2193 arrowboth 2194 arrowupdn 2195 mapsto 21a6 arrowupdnbse "
            + "21a8 carriagereturn 21b5 arrowdblleft 21d0 arrowdblup 21d1 arrowdblright 21d2 arrowdbldown 21d3 arrowdblboth 21d4 universal 2200 partialdiff 2202 "
            + "existential 2203 emptyset 2205 Delta 2206 gradient 2207 element 2208 notelement 2209 owner 220b suchthat 220b product 220f productdisplay 220f "
            + "producttext 220f summation 2211 summationdisplay 2211 summationtext 2211 minus 2212 minusplus 2213 asteriskmath 2217 radical 221a radicalBig 221a "
            + "radicalbig 221a radicalbigg 221a proportional 221d infinity 221e orthogonal 221f angle 2220 logicaland 2227 logicalor 2228 intersection 2229 union "
            + "222a integral 222b integraldisplay 222b integraltext 222b therefore 2234 similar 223c equalorsimilar 2243 congruent 2245 approxequal 2248 notequal "
            + "2260 equivalence 2261 lessequal 2264 greaterequal 2265 lessmuch 226a greatermuch 226b precedes 227a follows 227b propersubset 2282 propersuperset 2283 "
            + "notsubset 2284 reflexsubset 2286 reflexsuperset 2287 intersectionsq 2293 unionsq 2294 circleplus 2295 circlemultiply 2297 perpendicular 22a5 dotmath "
            + "22c5 house 2302 revlogicalnot 2310 integraltp 2320 integralbt 2321 angleleft 2329 angleright 232a visiblespace 2423 upblock 2580 dnblock 2584 block "
            + "2588 lfblock 258c rtblock 2590 ltshade 2591 shade 2592 dkshade 2593 filledbox 25a0 H22073 25a1 H18543 25aa H18551 25ab filledrect 25ac triagup 25b2 "
            + "triagrt 25ba triagdn 25bc triaglf 25c4 lozenge 25ca circle 25cb H18533 25cf invbullet 25d8 invcircle 25d9 openbullet 25e6 smileface 263a invsmileface "
            + "263b sun 263c female 2640 male 2642 spade 2660 club 2663 heart 2665 diamond 2666 musicalnote 266a musicalnotedbl 266b angbracketleft 27e8 "
            + "angbracketright 27e9 ff fb00 ";
}
