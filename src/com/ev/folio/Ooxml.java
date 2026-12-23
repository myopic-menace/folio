package com.ev.folio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

/** Shared bits for Office Open XML (docx / xlsx / pptx): a small XML tree, relationships, themes and colours. */
final class Ooxml {
    private Ooxml() {}

    // ---------------- tiny XML tree (local names only) ----------------
    static final class X {
        final String n;
        String[] a = NO_ATTRS;
        ArrayList<Object> k;
        static final String[] NO_ATTRS = new String[0];
        static final List<X> NONE = Collections.emptyList();

        X(String n) { this.n = n; }

        String attr(String name) {
            for (int i = 0; i < a.length; i += 2) if (a[i].equals(name)) return a[i + 1];
            return null;
        }
        String attr(String name, String def) { String v = attr(name); return v == null ? def : v; }
        int num(String name, int def) {
            String v = attr(name);
            if (v == null) return def;
            try { return Integer.parseInt(v.trim()); } catch (Exception e) {
                try { return (int) Math.round(Double.parseDouble(v.trim())); } catch (Exception e2) { return def; }
            }
        }
        long lnum(String name, long def) {
            String v = attr(name);
            if (v == null) return def;
            try { return Long.parseLong(v.trim()); } catch (Exception e) {
                try { return Math.round(Double.parseDouble(v.trim())); } catch (Exception e2) { return def; }
            }
        }
        /** OOXML on/off: present without val, or val not 0/false/off. */
        boolean on(String name) {
            X c = c(name);
            if (c == null) return false;
            String v = c.attr("val");
            return v == null || !(v.equals("0") || v.equals("false") || v.equals("off") || v.equals("none"));
        }
        X c(String name) {
            if (k != null) for (Object o : k) if (o instanceof X && ((X) o).n.equals(name)) return (X) o;
            return null;
        }
        String cv(String name) { X c = c(name); return c == null ? null : c.attr("val"); }
        List<X> cs(String name) {
            if (k == null) return NONE;
            List<X> out = new ArrayList<>();
            for (Object o : k) if (o instanceof X && ((X) o).n.equals(name)) out.add((X) o);
            return out;
        }
        List<X> els() {
            if (k == null) return NONE;
            List<X> out = new ArrayList<>(k.size());
            for (Object o : k) if (o instanceof X) out.add((X) o);
            return out;
        }
        X path(String... names) {
            X x = this;
            for (String s : names) { x = x.c(s); if (x == null) return null; }
            return x;
        }
        /** First descendant (depth-first) with this name. */
        X find(String name) {
            if (k == null) return null;
            for (Object o : k) if (o instanceof X) {
                X x = (X) o;
                if (x.n.equals(name)) return x;
                X f = x.find(name);
                if (f != null) return f;
            }
            return null;
        }
        void findAll(String name, List<X> out) {
            if (k == null) return;
            for (Object o : k) if (o instanceof X) {
                X x = (X) o;
                if (x.n.equals(name)) out.add(x);
                else x.findAll(name, out);
            }
        }
        /** Concatenated text of every descendant text node. */
        String text() { StringBuilder sb = new StringBuilder(); text(sb); return sb.toString(); }
        /** The text of a paragraph on one line: a line break or tab in it is a space, or the words on either side would run together. */
        String words() { StringBuilder sb = new StringBuilder(); words(sb); return sb.toString().replaceAll("\\s+", " ").trim(); }
        private void words(StringBuilder sb) {
            if (n.equals("br") || n.equals("tab") || n.equals("cr")) sb.append(' ');
            if (k != null) for (Object o : k) { if (o instanceof String) sb.append((String) o); else ((X) o).words(sb); }
        }
        void text(StringBuilder sb) {
            if (k == null) return;
            for (Object o : k) { if (o instanceof String) sb.append((String) o); else ((X) o).text(sb); }
        }
    }

    static XmlPullParser parser(InputStream in) throws Exception {
        XmlPullParserFactory f = XmlPullParserFactory.newInstance();
        f.setNamespaceAware(true);
        XmlPullParser p = f.newPullParser();
        p.setInput(new BufferedInputStream(in, 65536), null);
        return p;
    }

    /** Attribute local name; relationship ids (r:id, r:embed …) keep an "r:" prefix so they don't collide with plain ids. */
    static String attrName(XmlPullParser p, int i) {
        String ns = p.getAttributeNamespace(i), n = p.getAttributeName(i);
        return ns != null && ns.endsWith("/relationships") ? "r:" + n : n;
    }

    static X parse(InputStream in) throws Exception {
        XmlPullParser p = parser(in);
        ArrayDeque<X> stack = new ArrayDeque<>();
        X root = null;
        int ev;
        while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                X x = new X(p.getName());
                int n = p.getAttributeCount();
                if (n > 0) {
                    x.a = new String[n * 2];
                    for (int i = 0; i < n; i++) { x.a[i * 2] = attrName(p, i); x.a[i * 2 + 1] = p.getAttributeValue(i); }
                }
                X parent = stack.peek();
                if (parent != null) { if (parent.k == null) parent.k = new ArrayList<>(4); parent.k.add(x); }
                else root = x;
                stack.push(x);
            } else if (ev == XmlPullParser.END_TAG) {
                stack.pop();
            } else if (ev == XmlPullParser.TEXT) {
                X parent = stack.peek();
                if (parent == null) continue;
                String t = p.getText();
                if (t == null || t.isEmpty()) continue;
                if (!parent.n.equals("t") && t.trim().isEmpty()) continue;
                if (parent.k == null) parent.k = new ArrayList<>(1);
                parent.k.add(t);
            }
        }
        return root;
    }

    static X parse(ZipFile z, String path) {
        if (path == null) return null;
        ZipEntry e = z.getEntry(path);
        if (e == null) return null;
        try (InputStream in = z.getInputStream(e)) { return parse(in); } catch (Exception ex) { return null; }
    }

    static byte[] bytes(ZipFile z, String path) throws IOException {
        ZipEntry e = z.getEntry(path);
        if (e == null) throw new FileNotFoundException(path);
        try (InputStream in = z.getInputStream(e)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.max(1024, Math.min(e.getSize(), 1 << 24)));
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        }
    }

    // ---------------- relationships ----------------
    static final class Rel { String id, type, target; boolean external; }

    static Map<String, Rel> rels(ZipFile z, String part) {
        Map<String, Rel> m = new HashMap<>();
        int sl = part.lastIndexOf('/');
        String dir = sl < 0 ? "" : part.substring(0, sl + 1);
        String file = sl < 0 ? part : part.substring(sl + 1);
        X r = parse(z, dir + "_rels/" + file + ".rels");
        if (r == null) return m;
        for (X x : r.cs("Relationship")) {
            Rel rel = new Rel();
            rel.id = x.attr("Id");
            rel.type = x.attr("Type", "");
            rel.external = "External".equalsIgnoreCase(x.attr("TargetMode"));
            String t = x.attr("Target", "");
            if (!rel.external) t = t.startsWith("/") ? t.substring(1) : resolve(dir + t);
            rel.target = t;
            if (rel.id != null) m.put(rel.id, rel);
        }
        return m;
    }

    static Rel relOfType(Map<String, Rel> rels, String suffix) {
        for (Rel r : rels.values()) if (r.type.endsWith(suffix)) return r;
        return null;
    }

    static String resolve(String path) {
        String[] parts = path.replace('\\', '/').split("/");
        ArrayDeque<String> out = new ArrayDeque<>();
        for (String p : parts) {
            if (p.isEmpty() || p.equals(".")) continue;
            if (p.equals("..")) { if (!out.isEmpty()) out.removeLast(); continue; }
            out.addLast(p);
        }
        StringBuilder sb = new StringBuilder();
        for (String p : out) { if (sb.length() > 0) sb.append('/'); sb.append(p); }
        try { return java.net.URLDecoder.decode(sb.toString().replace("+", "%2B"), "UTF-8"); } catch (Exception e) { return sb.toString(); }
    }

    /** The package's main part (word/document.xml, xl/workbook.xml, ppt/presentation.xml). */
    static String mainPart(ZipFile z, String fallback) {
        Map<String, Rel> r = rels(z, "");
        Rel main = relOfType(r, "/officeDocument");
        if (main != null && z.getEntry(main.target) != null) return main.target;
        return fallback;
    }

    /** Title and author from docProps/core.xml. */
    static String[] core(ZipFile z) {
        X c = parse(z, "docProps/core.xml");
        String t = c == null || c.c("title") == null ? "" : c.c("title").text().trim();
        String a = c == null || c.c("creator") == null ? "" : c.c("creator").text().trim();
        return new String[]{t, a};
    }

    // ---------------- web image paths ----------------
    static boolean webImage(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        return p.endsWith(".png") || p.endsWith(".jpg") || p.endsWith(".jpeg") || p.endsWith(".gif") || p.endsWith(".webp")
                || p.endsWith(".svg") || p.endsWith(".bmp") || p.endsWith(".avif");
    }

    /** URL for a zip entry, served by the reader at /__z/. */
    static String zurl(String entry) {
        StringBuilder sb = new StringBuilder("/__z/");
        byte[] b = entry.getBytes(StandardCharsets.UTF_8);
        for (byte x : b) {
            int c = x & 0xFF;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '/' || c == '.' || c == '-' || c == '_') sb.append((char) c);
            else { sb.append('%'); sb.append(Character.toUpperCase(Character.forDigit(c >> 4, 16))); sb.append(Character.toUpperCase(Character.forDigit(c & 15, 16))); }
        }
        return sb.toString();
    }

    // ---------------- text helpers ----------------
    static String esc(String s) {
        if (s == null) return "";
        StringBuilder sb = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            String r = c == '&' ? "&amp;" : c == '<' ? "&lt;" : c == '>' ? "&gt;" : c == '"' ? "&quot;" : null;
            if (r == null && c < 0x20 && c != '\t' && c != '\n') r = "";
            if (r != null) {
                if (sb == null) { sb = new StringBuilder(s.length() + 16); sb.append(s, 0, i); }
                sb.append(r);
            } else if (sb != null) sb.append(c);
        }
        return sb == null ? s : sb.toString();
    }

    /** Compact decimal for CSS (up to 3 places). */
    static String f(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "0";
        long r = Math.round(v * 1000);
        if (r % 1000 == 0) return Long.toString(r / 1000);
        String s = Double.toString(r / 1000.0);
        if (s.contains("E")) return String.format(Locale.ROOT, "%.3f", v);
        return s;
    }

    // ---------------- colours ----------------
    static final class Theme {
        final Map<String, Integer> colors = new HashMap<>();
        String major = "", minor = "";
        X fillStyles, bgFillStyles, lineStyles;
        Theme() {
            String[] k = {"dk1", "lt1", "dk2", "lt2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink"};
            int[] v = {0x000000, 0xFFFFFF, 0x44546A, 0xE7E6E6, 0x4472C4, 0xED7D31, 0xA5A5A5, 0xFFC000, 0x5B9BD5, 0x70AD47, 0x0563C1, 0x954F72};
            for (int i = 0; i < k.length; i++) colors.put(k[i], 0xFF000000 | v[i]);
        }
    }

    static Theme theme(ZipFile z, String path) {
        Theme t = new Theme();
        X r = parse(z, path);
        if (r == null) return t;
        X te = r.path("themeElements");
        if (te == null) return t;
        X cs = te.c("clrScheme");
        if (cs != null) for (X c : cs.els()) {
            Integer col = null;
            X s = c.c("srgbClr");
            if (s != null) col = hex(s.attr("val"));
            X sys = c.c("sysClr");
            if (sys != null) col = hex(sys.attr("lastClr", "windowText".equals(sys.attr("val")) ? "000000" : "FFFFFF"));
            if (col != null) t.colors.put(c.n, col);
        }
        X fs = te.c("fontScheme");
        if (fs != null) {
            X mj = fs.path("majorFont", "latin"), mn = fs.path("minorFont", "latin");
            if (mj != null) t.major = mj.attr("typeface", "");
            if (mn != null) t.minor = mn.attr("typeface", "");
        }
        X fmt = te.c("fmtScheme");
        if (fmt != null) { t.fillStyles = fmt.c("fillStyleLst"); t.bgFillStyles = fmt.c("bgFillStyleLst"); t.lineStyles = fmt.c("lnStyleLst"); }
        return t;
    }

    static Integer hex(String s) {
        if (s == null) return null;
        s = s.trim();
        if (s.startsWith("#")) s = s.substring(1);
        try {
            if (s.length() == 8) return (int) Long.parseLong(s, 16);   // ARGB (spreadsheet style)
            if (s.length() == 6) return 0xFF000000 | Integer.parseInt(s, 16);
        } catch (Exception ignored) {}
        return null;
    }

    static final Map<String, Integer> PRESET = new HashMap<>();
    static {
        Object[] p = {"black", 0x000000, "white", 0xFFFFFF, "red", 0xFF0000, "green", 0x008000, "blue", 0x0000FF, "yellow", 0xFFFF00,
                "cyan", 0x00FFFF, "magenta", 0xFF00FF, "gray", 0x808080, "grey", 0x808080, "darkGray", 0xA9A9A9, "lightGray", 0xD3D3D3,
                "darkBlue", 0x00008B, "darkRed", 0x8B0000, "darkGreen", 0x006400, "darkCyan", 0x008B8B, "darkMagenta", 0x8B008B,
                "darkYellow", 0x808000, "orange", 0xFFA500, "purple", 0x800080, "navy", 0x000080, "teal", 0x008080, "silver", 0xC0C0C0,
                "maroon", 0x800000, "olive", 0x808000, "lime", 0x00FF00, "pink", 0xFFC0CB, "brown", 0xA52A2A, "gold", 0xFFD700};
        for (int i = 0; i < p.length; i += 2) PRESET.put((String) p[i], 0xFF000000 | (Integer) p[i + 1]);
    }

    /**
     * Resolves the first DrawingML colour child of {@code parent} (srgbClr, schemeClr, …) with its modifiers.
     * clrMap maps bg1/tx1/bg2/tx2 to theme slots; ph is the placeholder colour (phClr). Returns ARGB or null.
     */
    static Integer color(X parent, Theme th, Map<String, String> clrMap, Integer ph) {
        if (parent == null || parent.k == null) return null;
        for (Object o : parent.k) {
            if (!(o instanceof X)) continue;
            X c = (X) o;
            Integer base = null;
            switch (c.n) {
                case "srgbClr": base = hex(c.attr("val")); break;
                case "sysClr": base = hex(c.attr("lastClr", "windowText".equals(c.attr("val")) ? "000000" : "FFFFFF")); break;
                case "prstClr": base = PRESET.get(c.attr("val", "")); break;
                case "scrgbClr": base = 0xFF000000 | (lin(c.num("r", 0) / 100000.0) << 16) | (lin(c.num("g", 0) / 100000.0) << 8) | lin(c.num("b", 0) / 100000.0); break;
                case "hslClr": {
                    float[] hsl = {c.num("hue", 0) / 60000f / 360f, c.num("sat", 0) / 100000f, c.num("lum", 0) / 100000f};
                    base = 0xFF000000 | hslToRgb(hsl);
                    break;
                }
                case "schemeClr": {
                    String v = c.attr("val", "");
                    if (v.equals("phClr")) { base = ph; break; }
                    String slot = v;
                    if (clrMap != null && clrMap.containsKey(v)) slot = clrMap.get(v);
                    else if (v.equals("bg1")) slot = "lt1"; else if (v.equals("tx1")) slot = "dk1";
                    else if (v.equals("bg2")) slot = "lt2"; else if (v.equals("tx2")) slot = "dk2";
                    base = th == null ? null : th.colors.get(slot);
                    break;
                }
                default: continue;
            }
            if (base == null) return null;
            return mods(base, c);
        }
        return null;
    }

    static int lin(double v) {
        v = Math.max(0, Math.min(1, v));
        double s = v <= 0.0031308 ? v * 12.92 : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
        return (int) Math.round(s * 255);
    }

    static int mods(int argb, X c) {
        int a = (argb >>> 24) & 255, r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
        if (c.k == null) return argb;
        for (X m : c.els()) {
            double v = m.num("val", 0) / 100000.0;
            switch (m.n) {
                case "alpha": a = (int) Math.round(255 * v); break;
                case "tint": r = (int) Math.round(r * v + 255 * (1 - v)); g = (int) Math.round(g * v + 255 * (1 - v)); b = (int) Math.round(b * v + 255 * (1 - v)); break;
                case "shade": r = (int) Math.round(r * v); g = (int) Math.round(g * v); b = (int) Math.round(b * v); break;
                case "lumMod": case "lumOff": case "satMod": case "satOff": case "hueOff": case "hueMod": {
                    float[] hsl = rgbToHsl(r, g, b);
                    if (m.n.equals("lumMod")) hsl[2] *= v;
                    else if (m.n.equals("lumOff")) hsl[2] += v;
                    else if (m.n.equals("satMod")) hsl[1] *= v;
                    else if (m.n.equals("satOff")) hsl[1] += v;
                    else if (m.n.equals("hueOff")) hsl[0] += m.num("val", 0) / 60000f / 360f;
                    else hsl[0] *= v;
                    hsl[0] = ((hsl[0] % 1) + 1) % 1;
                    hsl[1] = Math.max(0, Math.min(1, hsl[1]));
                    hsl[2] = Math.max(0, Math.min(1, hsl[2]));
                    int rgb = hslToRgb(hsl);
                    r = (rgb >> 16) & 255; g = (rgb >> 8) & 255; b = rgb & 255;
                    break;
                }
                case "gray": { int y = (int) Math.round(r * .299 + g * .587 + b * .114); r = g = b = y; break; }
                case "inv": r = 255 - r; g = 255 - g; b = 255 - b; break;
                default: break;
            }
            r = clamp(r); g = clamp(g); b = clamp(b); a = clamp(a);
        }
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    static int clamp(int v) { return v < 0 ? 0 : v > 255 ? 255 : v; }

    static float[] rgbToHsl(int r, int g, int b) {
        float rf = r / 255f, gf = g / 255f, bf = b / 255f;
        float max = Math.max(rf, Math.max(gf, bf)), min = Math.min(rf, Math.min(gf, bf));
        float h = 0, s, l = (max + min) / 2;
        if (max == min) s = 0;
        else {
            float d = max - min;
            s = l > 0.5f ? d / (2 - max - min) : d / (max + min);
            if (max == rf) h = (gf - bf) / d + (gf < bf ? 6 : 0);
            else if (max == gf) h = (bf - rf) / d + 2;
            else h = (rf - gf) / d + 4;
            h /= 6;
        }
        return new float[]{h, s, l};
    }

    static int hslToRgb(float[] hsl) {
        float h = hsl[0], s = hsl[1], l = hsl[2];
        float r, g, b;
        if (s == 0) r = g = b = l;
        else {
            float q = l < 0.5f ? l * (1 + s) : l + s - l * s, p = 2 * l - q;
            r = hue(p, q, h + 1 / 3f); g = hue(p, q, h); b = hue(p, q, h - 1 / 3f);
        }
        return (clamp(Math.round(r * 255)) << 16) | (clamp(Math.round(g * 255)) << 8) | clamp(Math.round(b * 255));
    }

    static float hue(float p, float q, float t) {
        if (t < 0) t += 1;
        if (t > 1) t -= 1;
        if (t < 1 / 6f) return p + (q - p) * 6 * t;
        if (t < 1 / 2f) return q;
        if (t < 2 / 3f) return p + (q - p) * (2 / 3f - t) * 6;
        return p;
    }

    static double luminance(int c) {
        double r = ch((c >> 16) & 255), g = ch((c >> 8) & 255), b = ch(c & 255);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    static double ch(int v) { double s = v / 255.0; return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4); }

    /** CSS colour, with alpha when not opaque. */
    static String css(int argb) {
        int a = (argb >>> 24) & 255;
        if (a >= 255) return String.format(Locale.ROOT, "#%06X", argb & 0xFFFFFF);
        return "rgba(" + ((argb >> 16) & 255) + "," + ((argb >> 8) & 255) + "," + (argb & 255) + "," + f(a / 255.0) + ")";
    }

    static String rgbTriplet(int c) { return ((c >> 16) & 255) + "," + ((c >> 8) & 255) + "," + (c & 255); }

    /**
     * Theme-aware text colour for reflowed documents: dark colours follow the reader theme on dark backgrounds,
     * light ones on light backgrounds, mid tones always show. Returns {class, style} or null.
     */
    static String[] textColor(int c) {
        float[] hsl = rgbToHsl((c >> 16) & 255, (c >> 8) & 255, c & 255);
        double l = luminance(c);
        String cls = hsl[1] > 0.3f && hsl[2] > 0.1f && hsl[2] < 0.93f ? "cm" : l < 0.18 ? "cd" : l > 0.6 ? "cl" : "cm";
        return new String[]{cls, "--c:" + rgbTriplet(c)};
    }

    /** Fill tint for reflowed documents; near-white fills are dropped (they only mean "no colour" on paper). */
    static String fillStyle(Integer c) {
        if (c == null) return null;
        if (((c >>> 24) & 255) < 40) return null;
        if (Math.min((c >> 16) & 255, Math.min((c >> 8) & 255, c & 255)) > 232) return null;
        return "--f:" + rgbTriplet(c);
    }
}
