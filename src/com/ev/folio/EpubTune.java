package com.ev.folio;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The 2.6 Optimize steps that make a book lighter and better on the phone without touching its words:
 * unused embedded fonts, fixed text sizes, empty span wrappers, line drawings that vanish in dark themes,
 * and camera/editing data inside JPEGs. Every step leaves the text of every page exactly as it was,
 * so reading positions, bookmarks and highlights don't move. Pure Java.
 */
final class EpubTune {
    private EpubTune() {}

    static final int F = Xh.F;
    static final String INK = "folio-ink";

    // =====================================================================================
    // CSS text of the book
    static final class Css { String path; String text; Css(String p, String t) { path = p; text = t; } }

    static List<Css> stylesheets(EpubPkg p) {
        List<Css> l = new ArrayList<>();
        for (EpubPkg.Item it : p.items()) {
            if (!it.type.equals("text/css") && !it.path.toLowerCase(Locale.ROOT).endsWith(".css")) continue;
            String s = p.read(it.path);
            if (s != null) l.add(new Css(it.path, s));
        }
        return l;
    }

    static final Pattern STYLE_BLOCK = Pattern.compile("(<style\\b[^>]*>)(.*?)(</style\\s*>)", F);
    static final Pattern STYLE_ATTR = Pattern.compile("(\\sstyle\\s*=\\s*)(\"[^\"]*\"|'[^']*')", F);

    static final Pattern FONT_TAG = Pattern.compile("<font\\b[^>]*\\sface\\s*=\\s*(\"[^\"]*\"|'[^']*')", F);

    static List<String> pages(EpubPkg p) {
        List<String> l = new ArrayList<>();
        for (EpubPkg.Item it : p.items()) if (it.xhtml() && p.exists(it.path)) l.add(it.path);
        return l;
    }

    /** Every bit of CSS in the book: stylesheets, <style> blocks and style="" attributes. */
    static String allCss(EpubPkg p) {
        StringBuilder sb = new StringBuilder();
        for (Css c : stylesheets(p)) sb.append(c.text).append('\n');
        for (String path : pages(p)) {
            String s = p.read(path);
            if (s == null) continue;
            Matcher m = STYLE_BLOCK.matcher(s);
            while (m.find()) sb.append(m.group(2)).append('\n');
            m = STYLE_ATTR.matcher(s);
            while (m.find()) sb.append(m.group(2)).append(";\n");
            m = FONT_TAG.matcher(s);
            while (m.find()) sb.append("font-family:").append(m.group(1)).append(";\n");
        }
        return sb.toString();
    }

    // =====================================================================================
    // unused fonts
    static final Pattern FONT_FACE = Pattern.compile("@font-face\\s*\\{[^}]*\\}", F);

    static String family(String block) {
        Matcher m = Pattern.compile("font-family\\s*:\\s*(\"[^\"]*\"|'[^']*'|[^;}]+)", F).matcher(block);
        if (!m.find()) return null;
        String f = m.group(1).trim();
        if (f.startsWith("\"") || f.startsWith("'")) f = f.substring(1, f.length() - 1);
        return f.trim().toLowerCase(Locale.ROOT);
    }

    /** True when the family is named anywhere outside @font-face (as a font-family, a font shorthand or <font face>). */
    static boolean familyUsed(String fam, String css) {
        Matcher m = Pattern.compile("(?:font-family|font)\\s*:\\s*([^;}]*)", F).matcher(css);
        while (m.find()) {
            for (String part : m.group(1).split(",")) {
                String x = part.trim().toLowerCase(Locale.ROOT);
                if (x.endsWith("!important")) x = x.substring(0, x.length() - 10).trim();
                x = x.replaceAll("^[\"']|[\"']$", "").trim();
                if (x.equals(fam) || x.endsWith(" " + fam) || x.endsWith("\"" + fam) || x.endsWith("'" + fam)) return true;
            }
        }
        return false;
    }

    /**
     * Drops @font-face rules whose family nothing uses, then their font files when no other rule points at them.
     * Returns {fonts removed, bytes saved}.
     */
    static long[] unusedFonts(EpubPkg p) {
        String css = allCss(p);
        String outside = FONT_FACE.matcher(css).replaceAll(" ");
        List<Css> sheets = stylesheets(p);
        Set<String> dropped = new LinkedHashSet<>();
        Set<String> kept = new HashSet<>();
        for (Css c : sheets) {
            Matcher m = FONT_FACE.matcher(c.text);
            StringBuffer sb = new StringBuffer();
            boolean any = false;
            while (m.find()) {
                String fam = family(m.group());
                Set<String> files = Xh.refs(m.group(), Xh.dirOf(c.path));
                if (fam == null || fam.isEmpty() || familyUsed(fam, outside)) { kept.addAll(files); m.appendReplacement(sb, Matcher.quoteReplacement(m.group())); continue; }
                dropped.addAll(files);
                m.appendReplacement(sb, "");
                any = true;
            }
            m.appendTail(sb);
            if (any) p.put(c.path, sb.toString().replaceAll("\\n{3,}", "\n\n"));
        }
        long n = 0, bytes = 0;
        for (String f : dropped) {
            if (kept.contains(f) || !p.exists(f)) continue;
            // still referenced somewhere else (another stylesheet, a page)?
            if (referencedOutsideFontFace(p, f)) continue;
            long len = p.size(f);
            EpubPkg.Item it = p.itemAt(f);
            if (it != null) p.removeItem(it.id);
            p.remove(f);
            dropEncrypted(p, f);
            n++;
            bytes += Math.max(0, len);
        }
        return new long[]{n, bytes};
    }

    static boolean referencedOutsideFontFace(EpubPkg p, String path) {
        for (Css c : stylesheets(p)) if (Xh.refs(c.text, Xh.dirOf(c.path)).contains(path)) return true;
        for (String pg : pages(p)) {
            String s = p.read(pg);
            if (s != null && s.contains(Xh.baseName(path)) && Xh.refs(s, Xh.dirOf(pg)).contains(path)) return true;
        }
        return false;
    }

    /** Removes a file's entry from META-INF/encryption.xml (font obfuscation), and the file itself when it ends up empty. */
    static void dropEncrypted(EpubPkg p, String path) {
        String enc = p.read("META-INF/encryption.xml");
        if (enc == null) return;
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?EncryptedData\\b.*?</(?:[\\w-]+:)?EncryptedData\\s*>\\s*", F).matcher(enc);
        StringBuffer sb = new StringBuffer();
        boolean any = false, left = false;
        while (m.find()) {
            Matcher u = Pattern.compile("URI\\s*=\\s*[\"']([^\"']+)[\"']", F).matcher(m.group());
            String uri = u.find() ? EpubWriter.decode(u.group(1)) : null;
            if (path.equals(uri)) { m.appendReplacement(sb, ""); any = true; }
            else { m.appendReplacement(sb, Matcher.quoteReplacement(m.group())); left = true; }
        }
        m.appendTail(sb);
        if (!any) return;
        if (!left) p.remove("META-INF/encryption.xml");
        else p.put("META-INF/encryption.xml", sb.toString());
    }

    // =====================================================================================
    // fixed text sizes
    static final Pattern ABS = Pattern.compile("(font-size|line-height)(\\s*:\\s*)(\\d*\\.?\\d+)\\s*(pt|px)\\b", F);
    static final Pattern FONT_SHORT = Pattern.compile("(\\bfont\\s*:\\s*)([^;}\"']*)", F);

    /**
     * Fixed sizes (12pt, 16px) ignore the reader's text-size setting. Turns them into rem, which follows it
     * (the reader sets the root size to your text size), keeping every size in proportion. 12pt = 16px = 1rem.
     */
    static String relSizes(String css, int[] n) {
        Matcher m = ABS.matcher(css);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            double v = Double.parseDouble(m.group(3));
            double rem = m.group(4).equalsIgnoreCase("pt") ? v / 12.0 : v / 16.0;
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + m.group(2) + num(rem) + "rem"));
            n[0]++;
        }
        m.appendTail(sb);
        String s = sb.toString();
        m = FONT_SHORT.matcher(s);
        sb = new StringBuffer();
        while (m.find()) {
            Matcher v = Pattern.compile("(?<![\\w.-])(\\d*\\.?\\d+)(pt|px)\\b", F).matcher(m.group(2));
            StringBuffer vb = new StringBuffer();
            while (v.find()) {
                double x = Double.parseDouble(v.group(1));
                v.appendReplacement(vb, num(v.group(2).equalsIgnoreCase("pt") ? x / 12.0 : x / 16.0) + "rem");
                n[0]++;
            }
            v.appendTail(vb);
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + vb));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String num(double d) {
        String s = String.format(Locale.US, "%.4f", d).replaceAll("0+$", "").replaceAll("\\.$", "");
        return s.startsWith("0.") ? s.substring(1) : s;
    }

    /** Returns how many sizes were changed. Skips @page rules (paper margins, not text). */
    static int fixedSizes(EpubPkg p) {
        int[] n = {0};
        for (Css c : stylesheets(p)) {
            String s = outsidePage(c.text, n);
            if (!s.equals(c.text)) p.put(c.path, s);
        }
        for (String path : pages(p)) {
            String s = p.read(path);
            if (s == null || !(s.contains("pt") || s.contains("px"))) continue;
            Matcher m = STYLE_BLOCK.matcher(s);
            StringBuffer sb = new StringBuffer();
            while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + outsidePage(m.group(2), n) + m.group(3)));
            m.appendTail(sb);
            String t = sb.toString();
            m = STYLE_ATTR.matcher(t);
            sb = new StringBuffer();
            while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + relSizes(m.group(2), n)));
            m.appendTail(sb);
            t = sb.toString();
            if (!t.equals(s) && Xh.wellFormed(t) == null) p.put(path, t);
        }
        return n[0];
    }

    static String outsidePage(String css, int[] n) {
        Matcher m = Pattern.compile("@page\\b[^{]*\\{[^}]*\\}", F).matcher(css);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) { sb.append(relSizes(css.substring(last, m.start()), n)).append(m.group()); last = m.end(); }
        sb.append(relSizes(css.substring(last), n));
        return sb.toString();
    }

    // =====================================================================================
    // empty span wrappers
    static final Pattern RULE = Pattern.compile("([^{}]+)\\{([^{}]*)\\}");

    /** Classes that can go from a span: never in the CSS, or only ever as ".name { font-size: 1em }"-style no-ops. Null when spans are styled by type. */
    static Set<String> idleClasses(String css, Set<String> used) {
        String c = css.replaceAll("(?s)/\\*.*?\\*/", " ");
        c = FONT_FACE.matcher(c).replaceAll(" ");
        Set<String> busy = new HashSet<>(), simple = new HashSet<>();
        for (String[] rule : rules(c)) {
            String sels = rule[0], decls = rule[1];
            if (sels.trim().startsWith("@")) continue;
            boolean noop = noop(decls);
            for (String sel : sels.split(",")) {
                String s = sel.trim();
                if (s.isEmpty()) continue;
                if (SPAN_TYPE.matcher(s).find()) return null;   // span styled by type
                Matcher k = DOT_CLASS.matcher(s);
                boolean only = ONE_CLASS.matcher(s).matches();
                while (k.find()) {
                    if (only && noop) simple.add(k.group(1));
                    else busy.add(k.group(1));
                }
            }
        }
        Set<String> idle = new HashSet<>();
        for (String u : used) if (!busy.contains(u)) idle.add(u);
        return idle;
    }

    static final Pattern SPAN_TYPE = Pattern.compile("(^|[\\s>+~(])span\\b", Pattern.CASE_INSENSITIVE);
    static final Pattern DOT_CLASS = Pattern.compile("\\.([\\w-]+)");
    static final Pattern ONE_CLASS = Pattern.compile("\\.[\\w-]+");

    /**
     * Each match of RULE, ([^{}]+)\{([^{}]*)\}, as {selectors, declarations}, found by walking the braces. The
     * pattern itself starts over at every character of a stretch that turns out not to be a rule, which took
     * most of Optimize's time on some stylesheets.
     */
    static List<String[]> rules(String c) {
        List<String[]> out = new ArrayList<>();
        int at = 0, n = c.length();
        while (at < n) {
            int open = brace(c, at);
            if (open < 0) break;
            if (open == at || c.charAt(open) == '}') { at = open + 1; continue; }
            int close = brace(c, open + 1);
            if (close < 0) break;
            if (c.charAt(close) == '{') { at = open + 1; continue; }
            out.add(new String[]{c.substring(at, open), c.substring(open + 1, close)});
            at = close + 1;
        }
        return out;
    }

    private static int brace(String s, int from) {
        for (int i = from, n = s.length(); i < n; i++) { char ch = s.charAt(i); if (ch == '{' || ch == '}') return i; }
        return -1;
    }

    static boolean noop(String decls) {
        for (String d : decls.split(";")) {
            String x = d.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
            if (x.isEmpty()) continue;
            if (x.equals("font-size:1em") || x.equals("font-size:100%") || x.equals("font-size:inherit") || x.equals("display:inline")) continue;
            return false;
        }
        return true;
    }

    static final Pattern SPAN = Pattern.compile("<span\\b([^>]*?)(/?)>|</span\\s*>", F);

    /** Unwraps <span>s that do nothing. Returns how many went. */
    static int idleSpans(EpubPkg p) {
        String css = allCss(p);
        Set<String> used = new HashSet<>();
        List<String> paths = pages(p);
        for (String path : paths) {
            String s = p.read(path);
            if (s == null) continue;
            Matcher m = SPAN.matcher(s);
            while (m.find()) if (m.group(1) != null) { String cl = Xh.attr("<x" + m.group(1) + ">", "class"); if (cl != null) used.addAll(Arrays.asList(cl.trim().split("\\s+"))); }
        }
        Set<String> idle = idleClasses(css, used);
        if (idle == null) return 0;
        int total = 0;
        for (String path : paths) {
            String s = p.read(path);
            if (s == null || !s.contains("<span")) continue;
            int bodyAt = s.indexOf("<body");
            if (bodyAt < 0) continue;
            Matcher m = SPAN.matcher(s);
            StringBuilder sb = new StringBuilder(s.length());
            Deque<Boolean> stack = new ArrayDeque<>();
            int last = 0, n = 0;
            while (m.find()) {
                if (m.start() < bodyAt) continue;
                boolean drop;
                if (m.group(1) == null) {                     // </span>
                    if (stack.isEmpty()) continue;
                    drop = stack.pop();
                } else if (!m.group(2).isEmpty()) {           // <span/>
                    drop = m.group(1).trim().isEmpty();
                } else {
                    drop = idle(m.group(1), idle);
                    stack.push(drop);
                    if (drop) n++;
                }
                if (drop) { sb.append(s, last, m.start()); last = m.end(); }
            }
            if (n == 0) continue;
            sb.append(s.substring(last));
            String t = sb.toString();
            if (Xh.wellFormed(t) != null || !Xh.text(t).equals(Xh.text(s))) continue;
            p.put(path, t);
            total += n;
        }
        return total;
    }

    static boolean idle(String attrs, Set<String> idle) {
        String a = attrs.trim();
        if (a.isEmpty()) return true;
        Matcher m = Pattern.compile("([\\w:.-]+)\\s*=\\s*(\"[^\"]*\"|'[^']*')").matcher(a);
        int consumed = 0;
        while (m.find()) {
            consumed += m.group().length();
            if (!m.group(1).equals("class")) return false;
            String v = m.group(2).substring(1, m.group(2).length() - 1).trim();
            if (v.isEmpty()) continue;
            for (String c : v.split("\\s+")) if (!idle.contains(c)) return false;
        }
        return consumed > 0 && a.replaceAll("([\\w:.-]+)\\s*=\\s*(\"[^\"]*\"|'[^']*')", "").trim().isEmpty();
    }

    // =====================================================================================
    // line drawings in dark themes
    static final Pattern SVG_PAINTED = Pattern.compile("<(?:[\\w-]+:)?(image|foreignObject|linearGradient|radialGradient|pattern)\\b", F);
    static final Pattern SVG_INK = Pattern.compile("(?:fill|stroke|stop-color|color)\\s*[:=]\\s*[\"']?\\s*([#\\w(),.%\\s]+?)\\s*[\"';}]", F);
    static final Pattern SVG_TITLE = Pattern.compile("(?s)<title.*?</title>|<desc.*?</desc>");

    /** True when an SVG is drawn in dark ink with nothing behind it (so it vanishes on a dark page). */
    static boolean svgInk(String svg) {
        if (svg == null || SVG_PAINTED.matcher(svg).find()) return false;
        Matcher m = SVG_INK.matcher(SVG_TITLE.matcher(svg).replaceAll(""));
        int dark = 0;
        while (m.find()) {
            String v = m.group(1).trim().toLowerCase(Locale.ROOT);
            if (v.equals("none") || v.equals("transparent") || v.equals("currentcolor") || v.equals("inherit") || v.startsWith("url")) continue;
            double l = luminance(v);
            if (l < 0) return false;            // a colour we can't read: leave it alone
            if (l > 0.35) return false;         // a light or coloured part (a background, a highlight)
            dark++;
        }
        return true;                            // only dark ink, or no colours at all (black by default)
    }

    static double luminance(String v) {
        int r, g, b;
        if (v.equals("black")) return 0;
        if (v.equals("white")) return 1;
        if (v.matches("#[0-9a-f]{3}")) { r = Integer.parseInt(v.substring(1, 2), 16) * 17; g = Integer.parseInt(v.substring(2, 3), 16) * 17; b = Integer.parseInt(v.substring(3, 4), 16) * 17; }
        else if (v.matches("#[0-9a-f]{6}")) { r = Integer.parseInt(v.substring(1, 3), 16); g = Integer.parseInt(v.substring(3, 5), 16); b = Integer.parseInt(v.substring(5, 7), 16); }
        else {
            Matcher m = Pattern.compile("rgba?\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)").matcher(v);
            if (!m.find()) return v.matches("gr[ae]y|dimgr[ae]y|darkslategr[ae]y") ? 0.3 : -1;
            r = Integer.parseInt(m.group(1)); g = Integer.parseInt(m.group(2)); b = Integer.parseInt(m.group(3));
        }
        if (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) > 60) return 1;   // a real colour: not ink
        return (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0;
    }

    /** Adds class folio-ink to every <img> showing one of these pictures. Returns how many pictures got it. */
    static int markInk(EpubPkg p, Set<String> ink) {
        if (ink.isEmpty()) return 0;
        Set<String> done = new HashSet<>();
        for (String path : pages(p)) {
            String s = p.read(path);
            if (s == null || !s.contains("<img")) continue;
            String dir = Xh.dirOf(path);
            Matcher m = Pattern.compile("<img\\b[^>]*>", F).matcher(s);
            StringBuffer sb = new StringBuffer();
            boolean any = false;
            while (m.find()) {
                String tag = m.group();
                String src = Xh.attr(tag, "src");
                String t = src == null ? null : Xh.target(dir, src);
                if (t == null || !ink.contains(t)) { m.appendReplacement(sb, Matcher.quoteReplacement(tag)); continue; }
                done.add(t);
                String cl = Xh.attr(tag, "class");
                if (cl != null && (" " + cl + " ").contains(" " + INK + " ")) { m.appendReplacement(sb, Matcher.quoteReplacement(tag)); continue; }
                String nt = cl == null ? tag.replaceFirst("(?i)^<img\\b", "<img class=\"" + INK + "\"")
                        : tag.replaceFirst("(?i)(\\sclass\\s*=\\s*)([\"'])", "$1$2" + INK + " ");
                m.appendReplacement(sb, Matcher.quoteReplacement(nt));
                any = true;
            }
            m.appendTail(sb);
            if (any && Xh.wellFormed(sb.toString()) == null) p.put(path, sb.toString());
        }
        return done.size();
    }

    // =====================================================================================
    // JPEG data that isn't the picture
    /** EXIF orientation (1 = upright), or 1 when there is none. */
    static int orientation(byte[] j) {
        int i = 2;
        while (i + 4 < j.length && (j[i] & 255) == 0xFF) {
            int mk = j[i + 1] & 255;
            if (mk == 0xDA || mk == 0xD9) break;
            int len = ((j[i + 2] & 255) << 8) | (j[i + 3] & 255);
            if (mk == 0xE1 && len > 16 && i + 4 + 6 <= j.length && new String(j, i + 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1).equals("Exif")) {
                int t = i + 10;
                boolean le = j[t] == 'I';
                int ifd = t + u32(j, t + 4, le);
                if (ifd + 2 > j.length) return 1;
                int count = u16(j, ifd, le);
                for (int e = 0; e < count; e++) {
                    int at = ifd + 2 + e * 12;
                    if (at + 12 > j.length) break;
                    if (u16(j, at, le) == 0x0112) return u16(j, at + 8, le);
                }
                return 1;
            }
            i += 2 + len;
        }
        return 1;
    }

    static int u16(byte[] b, int i, boolean le) { return le ? (b[i] & 255) | ((b[i + 1] & 255) << 8) : ((b[i] & 255) << 8) | (b[i + 1] & 255); }
    static int u32(byte[] b, int i, boolean le) { return le ? u16(b, i, true) | (u16(b, i + 2, true) << 16) : (u16(b, i, false) << 16) | u16(b, i + 2, false); }

    /**
     * Drops EXIF (with its thumbnail), XMP, Photoshop data and comments from a JPEG without touching the picture.
     * Keeps the colour profile (APP2) and Adobe's colour-transform marker (APP14). Null when nothing to drop
     * or the file isn't a plain JPEG.
     */
    static byte[] stripJpeg(byte[] j) {
        if (j.length < 4 || (j[0] & 255) != 0xFF || (j[1] & 255) != 0xD8) return null;
        if (orientation(j) != 1) return null;        // turned by EXIF: dropping it would turn the picture
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(j.length);
        o.write(0xFF); o.write(0xD8);
        int i = 2;
        boolean any = false;
        while (true) {
            if (i + 4 > j.length || (j[i] & 255) != 0xFF) return null;
            int mk = j[i + 1] & 255;
            if (mk == 0xFF) { i++; continue; }                     // fill byte
            if (mk == 0xDA) { o.write(j, i, j.length - i); break; } // start of scan: the picture itself
            int len = ((j[i + 2] & 255) << 8) | (j[i + 3] & 255);
            if (len < 2 || i + 2 + len > j.length) return null;
            boolean drop = mk == 0xE1 || mk == 0xED || mk == 0xFE || (mk >= 0xE3 && mk <= 0xEC) || mk == 0xEF;
            if (drop) any = true; else o.write(j, i, 2 + len);
            i += 2 + len;
        }
        return any ? o.toByteArray() : null;
    }

    // =====================================================================================
    /**
     * What a picture looks like, from its pixels (ARGB): {has see-through pixels 0/1, distinct colours (up to 4096),
     * share of visible pixels that are dark grey ink 0–100, share of see-through pixels 0–100}.
     */
    static int[] look(int[] px) {
        int alpha = 0, see = 0, vis = 0, ink = 0;
        Set<Integer> colors = new HashSet<>();
        for (int p : px) {
            int a = p >>> 24;
            if (a < 250) alpha = 1;
            if (a < 128) { see++; continue; }
            vis++;
            int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
            if (colors.size() < 4096) colors.add(p & 0xFFFFFF);
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            if (0.2126 * r + 0.7152 * g + 0.0722 * b < 90 && mx - mn < 60) ink++;
        }
        return new int[]{alpha, colors.size(), vis == 0 ? 0 : ink * 100 / vis, px.length == 0 ? 0 : see * 100 / px.length};
    }

    /** Dark lines or text on a see-through background. */
    static boolean inkLook(int[] l) { return l != null && l[0] == 1 && l[3] >= 25 && l[2] >= 85; }
    /** A photo or painting (many colours), as opposed to artwork, a diagram or text. */
    static boolean photoLook(int[] l) { return l != null && l[1] >= 1500; }
}
