package com.ev.folio;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Vector drawings written more compactly, drawing exactly the same: comments, the data drawing programs keep
 * for themselves (Inkscape, Sodipodi, Illustrator, Sketch, Figma, RDF metadata) and namespaces nothing uses go,
 * and path data is written with the fewest characters for the very same numbers ("l0.500 -1.250l2.0 3" becomes
 * "l.5-1.25 2 3"). Nothing is rounded. Pure Java.
 */
final class Svg {
    private Svg() {}

    /** Namespaces of drawing programs' own data (as svgo lists them). */
    static final Set<String> EDITOR_NS = new HashSet<>(Arrays.asList(
            "http://inkscape.sourceforge.net/DTD/sodipodi-0.dtd", "http://sodipodi.sourceforge.net/DTD/sodipodi-0.dtd",
            "http://www.inkscape.org/namespaces/inkscape", "http://www.bohemiancoding.com/sketch/ns",
            "http://ns.adobe.com/AdobeIllustrator/10.0/", "http://ns.adobe.com/Graphs/1.0/",
            "http://ns.adobe.com/AdobeSVGViewerExtensions/3.0/", "http://ns.adobe.com/Variables/1.0/",
            "http://ns.adobe.com/SaveForWeb/1.0/", "http://ns.adobe.com/Extensibility/1.0/", "http://ns.adobe.com/Flows/1.0/",
            "http://ns.adobe.com/ImageReplacement/1.0/", "http://ns.adobe.com/GenericCustomNamespace/1.0/",
            "http://ns.adobe.com/XPath/1.0/", "http://schemas.microsoft.com/visio/2003/SVGExtensions/",
            "http://taptrix.com/vectorillustrator/svg_extensions", "http://www.figma.com/figma/ns",
            "http://purl.org/dc/elements/1.1/", "http://creativecommons.org/ns#", "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
            "http://www.serif.com/", "http://www.vector.evaxdesign.sk"));

    static final Pattern XMLNS = Pattern.compile("\\s+xmlns:([\\w.-]+)\\s*=\\s*(\"([^\"]*)\"|'([^']*)')");
    static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    static final Pattern METADATA = Pattern.compile("<metadata\\b[^>]*?(?:/>|>.*?</metadata\\s*>)", Pattern.DOTALL);

    /** The drawing written more compactly, or null when nothing can be saved safely. */
    static String tidy(String svg) {
        if (svg == null || !svg.contains("<svg")) return null;
        try {
            String s = svg;
            boolean cdata = s.contains("<![CDATA[");
            if (!cdata) s = COMMENT.matcher(s).replaceAll("");
            s = METADATA.matcher(s).replaceAll("");
            s = dropEditorData(s);
            s = dropUnusedNamespaces(s);
            s = numbers(s);
            if (!cdata && !s.contains("<text") && !s.contains(":text") && !s.contains("xml:space") && !s.contains("foreignObject"))
                s = s.replaceAll(">\\s+<", "><").trim() + "\n";
            if (s.length() >= svg.length() || Xh.wellFormed(s) != null) return null;
            return s;
        } catch (RuntimeException e) {
            return null;
        } catch (StackOverflowError e) {
            return null;
        }
    }

    /** Elements and attributes in a drawing program's namespace (the declarations go later, once nothing uses them). */
    static String dropEditorData(String s) {
        Set<String> prefixes = new HashSet<>();
        Matcher m = XMLNS.matcher(s);
        while (m.find()) {
            String uri = m.group(3) != null ? m.group(3) : m.group(4);
            if (EDITOR_NS.contains(uri)) prefixes.add(m.group(1));
        }
        for (String p : prefixes) {
            String t = dropElements(s, p);
            if (t == null) continue;            // couldn't follow its elements: leave this program's data
            s = Pattern.compile("\\s+" + Pattern.quote(p) + ":[\\w.-]+\\s*=\\s*(\"[^\"]*\"|'[^']*')").matcher(t).replaceAll("");
        }
        return s;
    }

    static boolean nameChar(char c) { return Character.isLetterOrDigit(c) || c == ':' || c == '-' || c == '_' || c == '.'; }

    /** Index of "<" + name (or "</" + name with close) as a whole tag name at or after from, or -1. */
    static int tagAt(String s, String name, boolean close, int from) {
        String key = (close ? "</" : "<") + name;
        int i = from;
        while ((i = s.indexOf(key, i)) >= 0) {
            int e = i + key.length();
            if (e >= s.length() || !nameChar(s.charAt(e))) return i;
            i = e;
        }
        return -1;
    }

    /** s without every element whose name has prefix p (with everything inside it); null when the tags don't pair up. */
    static String dropElements(String s, String p) {
        String open = "<" + p + ":";
        StringBuilder sb = new StringBuilder(s.length());
        int last = 0, i = 0;
        while ((i = s.indexOf(open, i)) >= 0) {
            int nameEnd = i + 1;
            while (nameEnd < s.length() && nameChar(s.charAt(nameEnd))) nameEnd++;
            String name = s.substring(i + 1, nameEnd);
            int te = tagEnd(s, nameEnd);
            if (te < 0 || s.charAt(te - 1) != '>') return null;
            int end = te;
            if (s.charAt(te - 2) != '/') {
                int depth = 1, k = te;
                while (depth > 0) {
                    int o = tagAt(s, name, false, k), c = tagAt(s, name, true, k);
                    if (c < 0) return null;
                    if (o >= 0 && o < c) {
                        int oe = tagEnd(s, o + 1 + name.length());
                        if (oe < 0 || s.charAt(oe - 1) != '>') return null;
                        if (s.charAt(oe - 2) != '/') depth++;
                        k = oe;
                    } else {
                        int ce = s.indexOf('>', c);
                        if (ce < 0) return null;
                        depth--;
                        k = ce + 1;
                    }
                }
                end = k;
            }
            sb.append(s, last, i);
            last = end;
            i = end;
        }
        sb.append(s, last, s.length());
        return sb.toString();
    }

    /** Removes xmlns:p declarations whose prefix no element or attribute uses any more. */
    static String dropUnusedNamespaces(String s) {
        Matcher m = XMLNS.matcher(s);
        List<int[]> drop = new ArrayList<>();
        while (m.find()) {
            String p = m.group(1);
            String rest = s.substring(0, m.start()) + s.substring(m.end());
            if (Pattern.compile("[<\\s/]" + Pattern.quote(p) + ":[\\w.-]").matcher(rest).find()) continue;
            drop.add(new int[]{m.start(), m.end()});
        }
        if (drop.isEmpty()) return s;
        StringBuilder sb = new StringBuilder(s.length());
        int last = 0;
        for (int[] d : drop) { sb.append(s, last, d[0]); last = d[1]; }
        sb.append(s, last, s.length());
        return sb.toString();
    }

    // =====================================================================================
    // path data and point lists
    /** Rewrites every d="…" of a path or glyph and every points="…" of a polyline or polygon that can be shortened. */
    static String numbers(String s) { return values(s, false); }

    /**
     * The drawing without its path data and point lists (d="" and points="" left empty). Path data holds only
     * command letters and numbers, so it has no links, colours, names or tags: whatever is looked for in those
     * reads the same in this much shorter text.
     */
    static String light(String s) { return values(s, true); }

    static String values(String s, boolean empty) {
        StringBuilder out = null;
        int last = 0, i = 0, n = s.length();
        while (true) {
            int lt = s.indexOf('<', i);
            if (lt < 0 || lt + 1 >= n) break;
            int nameEnd = lt + 1;
            while (nameEnd < n && (Character.isLetterOrDigit(s.charAt(nameEnd)) || s.charAt(nameEnd) == ':' || s.charAt(nameEnd) == '-' || s.charAt(nameEnd) == '_')) nameEnd++;
            String name = s.substring(lt + 1, nameEnd);
            int colon = name.indexOf(':');
            String local = colon >= 0 ? name.substring(colon + 1) : name;
            String attr = local.equals("path") || local.equals("glyph") || local.equals("missing-glyph") ? "d"
                    : local.equals("polyline") || local.equals("polygon") ? "points" : null;
            int end = tagEnd(s, nameEnd);
            if (end < 0) break;
            if (attr != null) {
                int[] v = attrValue(s, nameEnd, end, attr);
                if (v != null && v[1] > v[0]) {
                    String nu = empty ? "" : attr.equals("d") ? path(s.substring(v[0], v[1])) : points(s.substring(v[0], v[1]));
                    if (nu != null && nu.length() < v[1] - v[0]) {
                        if (out == null) out = new StringBuilder(s.length());
                        out.append(s, last, v[0]).append(nu);
                        last = v[1];
                    }
                }
            }
            i = end;
        }
        if (out == null) return s;
        out.append(s, last, n);
        return out.toString();
    }

    /** Index just past the '>' that ends the tag whose name ends at from (quotes respected), or -1. */
    static int tagEnd(String s, int from) {
        char q = 0;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (q != 0) { if (c == q) q = 0; }
            else if (c == '"' || c == '\'') q = c;
            else if (c == '>') return i + 1;
            else if (c == '<') return i;     // not a tag after all
        }
        return -1;
    }

    /** {start, end} of the value of attribute name within a tag's text, or null. */
    static int[] attrValue(String s, int from, int to, String name) {
        int i = from;
        while (i < to) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') { int e = s.indexOf(c, i + 1); if (e < 0 || e >= to) return null; i = e + 1; continue; }
            if (Character.isWhitespace(c) && s.startsWith(name, i + 1)) {
                int k = i + 1 + name.length();
                while (k < to && Character.isWhitespace(s.charAt(k))) k++;
                if (k < to && s.charAt(k) == '=') {
                    k++;
                    while (k < to && Character.isWhitespace(s.charAt(k))) k++;
                    if (k < to && (s.charAt(k) == '"' || s.charAt(k) == '\'')) {
                        int e = s.indexOf(s.charAt(k), k + 1);
                        if (e < 0 || e >= to) return null;
                        return new int[]{k + 1, e};
                    }
                    return null;
                }
            }
            i++;
        }
        return null;
    }

    /** How many numbers each path command takes. */
    static int arity(char c) {
        switch (c) {
            case 'M': case 'm': case 'L': case 'l': case 'T': case 't': return 2;
            case 'H': case 'h': case 'V': case 'v': return 1;
            case 'C': case 'c': return 6;
            case 'S': case 's': case 'Q': case 'q': return 4;
            case 'Z': case 'z': return 0;
            default: return -1;      // arcs (whose flags may be written run together) and anything else: left alone
        }
    }

    /** Tokens of path data as ranges of its text: c[k] is the command letter, or 0 for the number in [s[k], e[k]). */
    static final class Toks {
        int n;
        int[] s = new int[256], e = new int[256];
        char[] c = new char[256];

        void add(char cmd, int st, int en) {
            if (n == s.length) { s = Arrays.copyOf(s, n * 2); e = Arrays.copyOf(e, n * 2); c = Arrays.copyOf(c, n * 2); }
            c[n] = cmd; s[n] = st; e[n] = en; n++;
        }
    }

    /** The commands and numbers of path data (or a point list), or null when it isn't plain path data. */
    static Toks scan(String d) {
        Toks t = new Toks();
        int i = 0, n = d.length();
        while (i < n) {
            char ch = d.charAt(i);
            if (ch == ' ' || ch == ',' || ch == '\n' || ch == '\r' || ch == '\t' || ch == '\f') { i++; continue; }
            if (ch != 'e' && ch != 'E' && Character.isLetter(ch)) {
                if (arity(ch) < 0) return null;
                t.add(ch, i, i + 1);
                i++;
                continue;
            }
            int st = i;
            if (ch == '+' || ch == '-') i++;
            int digits = 0;
            while (i < n && d.charAt(i) >= '0' && d.charAt(i) <= '9') { i++; digits++; }
            if (i < n && d.charAt(i) == '.') {
                i++;
                while (i < n && d.charAt(i) >= '0' && d.charAt(i) <= '9') { i++; digits++; }
            }
            if (digits == 0) return null;
            if (i < n && (d.charAt(i) == 'e' || d.charAt(i) == 'E')) {
                int k = i + 1;
                if (k < n && (d.charAt(k) == '+' || d.charAt(k) == '-')) k++;
                int ed = 0;
                while (k < n && d.charAt(k) >= '0' && d.charAt(k) <= '9') { k++; ed++; }
                if (ed == 0) return null;
                i = k;
            }
            t.add((char) 0, st, i);
        }
        return t;
    }

    /**
     * Appends the number in d[st, en) in the fewest characters ("0.500" → ".5", "-0.0" → "0", "+3" → "3"; a number
     * with an exponent is kept as written, without a plus sign). Returns 1 when it has a dot, 2 when an exponent.
     */
    static int appendNum(StringBuilder sb, String d, int st, int en) {
        int i = st;
        if (d.charAt(i) == '+') i++;
        int dot = -1;
        for (int k = i; k < en; k++) {
            char c = d.charAt(k);
            if (c == 'e' || c == 'E') { sb.append(d, i, en); return 2 | (dot >= 0 ? 1 : 0); }
            if (c == '.') dot = k;
        }
        boolean neg = d.charAt(i) == '-';
        if (neg) i++;
        int ipEnd = dot < 0 ? en : dot, a = i;
        while (a < ipEnd && d.charAt(a) == '0') a++;
        int fs = dot < 0 ? en : dot + 1, b = en;
        while (b > fs && d.charAt(b - 1) == '0') b--;
        if (a == ipEnd && b == fs) { sb.append('0'); return 0; }
        if (neg) sb.append('-');
        sb.append(d, a, ipEnd);
        if (b > fs) { sb.append('.').append(d, fs, b); return 1; }
        return 0;
    }

    /** A number token in the fewest characters (see {@link #appendNum}). */
    static String num(String tok) { StringBuilder sb = new StringBuilder(); appendNum(sb, tok, 0, tok.length()); return sb.toString(); }

    /**
     * Appends number d[st, en) after the number whose flags are prev (-1: none, a command letter came last) with the
     * separator it needs: none before a minus sign, nor before a dot after a number that has a dot (".5.25" is .5 and
     * .25). Returns its flags.
     */
    static int join(StringBuilder sb, StringBuilder tmp, int prev, String d, int st, int en) {
        tmp.setLength(0);
        int f = appendNum(tmp, d, st, en);
        char first = tmp.charAt(0);
        if (prev >= 0 && first != '-' && !(first == '.' && prev == 1)) sb.append(' ');
        sb.append(tmp);
        return f;
    }

    /** Path data written compactly, or null when it can't be read as plain path data (arcs, errors) or nothing is gained. */
    static String path(String d) {
        Toks t = scan(d);
        if (t == null || t.n == 0 || !(t.c[0] == 'M' || t.c[0] == 'm')) return null;
        StringBuilder sb = new StringBuilder(d.length()), tmp = new StringBuilder(24);
        char prevCmd = 0;
        int prev = -1, i = 0;
        while (i < t.n) {
            char c = t.c[i];
            if (c == 0) return null;
            int k = arity(c), j = i + 1;
            while (j < t.n && t.c[j] == 0) j++;
            int count = j - i - 1;
            if (k == 0 ? count != 0 : count == 0 || count % k != 0) return null;
            // the same command again can go without its letter (never after M, whose repeats are lines, or Z)
            if (c != prevCmd || "MmZz".indexOf(c) >= 0) { sb.append(c); prev = -1; }
            for (int a = i + 1; a < j; a++) prev = join(sb, tmp, prev, d, t.s[a], t.e[a]);
            prevCmd = c;
            i = j;
        }
        if (sb.length() >= d.length()) return null;
        String out = sb.toString();
        String want = canonical(d, t);
        return want != null && want.equals(canonical(out, scan(out))) ? out : null;
    }

    /**
     * The path as one string, every command written out before its numbers (an M's repeats as L, an m's as l)
     * and every number in its shortest form: two paths that draw the same give the same string. Null when the
     * numbers don't fit the commands.
     */
    static String canonical(String d, Toks t) {
        if (t == null) return null;
        StringBuilder sb = new StringBuilder(d.length() + t.n);
        char cur = 0;
        int i = 0;
        while (i < t.n) {
            if (t.c[i] != 0) {
                cur = t.c[i++];
                if (arity(cur) == 0) sb.append(cur);
                continue;
            }
            int k = cur == 0 ? -1 : arity(cur);
            if (k <= 0 || i + k > t.n) return null;
            sb.append(cur);
            for (int a = 0; a < k; a++) {
                if (t.c[i + a] != 0) return null;
                appendNum(sb, d, t.s[i + a], t.e[i + a]);
                sb.append(',');
            }
            i += k;
            if (cur == 'M') cur = 'L';
            else if (cur == 'm') cur = 'l';
        }
        return sb.toString();
    }

    /** True when two pieces of path data draw the same. */
    static boolean sameDrawing(String a, String b) {
        String x = canonical(a, scan(a));
        return x != null && x.equals(canonical(b, scan(b)));
    }

    /** A point list ("10,20 30.50,40") written compactly, or null. */
    static String points(String v) {
        Toks t = scan(v);
        if (t == null || t.n == 0 || t.n % 2 != 0) return null;
        StringBuilder sb = new StringBuilder(v.length()), tmp = new StringBuilder(24);
        int prev = -1;
        for (int k = 0; k < t.n; k++) {
            if (t.c[k] != 0) return null;
            prev = join(sb, tmp, prev, v, t.s[k], t.e[k]);
        }
        String out = sb.toString();
        Toks b = scan(out);
        if (b == null || b.n != t.n) return null;
        StringBuilder x = new StringBuilder(), y = new StringBuilder();
        for (int k = 0; k < t.n; k++) {
            if (b.c[k] != 0) return null;
            appendNum(x, v, t.s[k], t.e[k]); x.append(',');
            appendNum(y, out, b.s[k], b.e[k]); y.append(',');
        }
        return x.toString().equals(y.toString()) ? out : null;
    }
}
