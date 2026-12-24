package com.ev.folio;

import java.util.*;
import java.util.regex.*;

/**
 * A chapter's visible text, normalized exactly like the reader page's index (folio.js): body text only,
 * soft hyphens dropped, every run of whitespace collapsed to one space, no leading space. Offsets into this
 * string are what highlights and search results store, so the two sides must agree.
 */
public final class TextIndex {
    static final Pattern BODY = Pattern.compile("<body\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    static final Pattern DROP = Pattern.compile("<!--.*?-->|<(script|style|noscript|title)\\b[^>]*(?<!/)>.*?</\\1\\s*>|<\\?.*?\\?>|<!\\[CDATA\\[|\\]\\]>|<svg class=\"noidx\"[^>]*>.*?</svg>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    static final Pattern ENTITY = Pattern.compile("&(#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]*);");
    static final Map<String, String> NAMED = new HashMap<>();
    static {
        // every character name of XHTML 1.1, with its number in hex as browsers read it
        String e = "quot 22 amp 26 apos 27 lt 3c gt 3e nbsp a0 iexcl a1 cent a2 pound a3 curren a4 yen a5 brvbar a6 sect a7 uml a8 copy a9 ordf aa laquo ab not ac shy ad "
                + "reg ae macr af deg b0 plusmn b1 sup2 b2 sup3 b3 acute b4 micro b5 para b6 middot b7 cedil b8 sup1 b9 ordm ba raquo bb frac14 bc frac12 bd frac34 be "
                + "iquest bf Agrave c0 Aacute c1 Acirc c2 Atilde c3 Auml c4 Aring c5 AElig c6 Ccedil c7 Egrave c8 Eacute c9 Ecirc ca Euml cb Igrave cc Iacute cd Icirc ce "
                + "Iuml cf ETH d0 Ntilde d1 Ograve d2 Oacute d3 Ocirc d4 Otilde d5 Ouml d6 times d7 Oslash d8 Ugrave d9 Uacute da Ucirc db Uuml dc Yacute dd THORN de "
                + "szlig df agrave e0 aacute e1 acirc e2 atilde e3 auml e4 aring e5 aelig e6 ccedil e7 egrave e8 eacute e9 ecirc ea euml eb igrave ec iacute ed icirc ee "
                + "iuml ef eth f0 ntilde f1 ograve f2 oacute f3 ocirc f4 otilde f5 ouml f6 divide f7 oslash f8 ugrave f9 uacute fa ucirc fb uuml fc yacute fd thorn fe "
                + "yuml ff OElig 152 oelig 153 Scaron 160 scaron 161 Yuml 178 fnof 192 circ 2c6 tilde 2dc Alpha 391 Beta 392 Gamma 393 Delta 394 Epsilon 395 Zeta 396 "
                + "Eta 397 Theta 398 Iota 399 Kappa 39a Lambda 39b Mu 39c Nu 39d Xi 39e Omicron 39f Pi 3a0 Rho 3a1 Sigma 3a3 Tau 3a4 Upsilon 3a5 Phi 3a6 Chi 3a7 Psi 3a8 "
                + "Omega 3a9 alpha 3b1 beta 3b2 gamma 3b3 delta 3b4 epsilon 3b5 zeta 3b6 eta 3b7 theta 3b8 iota 3b9 kappa 3ba lambda 3bb mu 3bc nu 3bd xi 3be omicron 3bf "
                + "pi 3c0 rho 3c1 sigmaf 3c2 sigma 3c3 tau 3c4 upsilon 3c5 phi 3c6 chi 3c7 psi 3c8 omega 3c9 thetasym 3d1 upsih 3d2 piv 3d6 ensp 2002 emsp 2003 "
                + "thinsp 2009 zwnj 200c zwj 200d lrm 200e rlm 200f ndash 2013 mdash 2014 lsquo 2018 rsquo 2019 sbquo 201a ldquo 201c rdquo 201d bdquo 201e dagger 2020 "
                + "Dagger 2021 bull 2022 hellip 2026 permil 2030 prime 2032 Prime 2033 lsaquo 2039 rsaquo 203a oline 203e frasl 2044 euro 20ac image 2111 weierp 2118 "
                + "real 211c trade 2122 alefsym 2135 larr 2190 uarr 2191 rarr 2192 darr 2193 harr 2194 crarr 21b5 lArr 21d0 uArr 21d1 rArr 21d2 dArr 21d3 hArr 21d4 "
                + "forall 2200 part 2202 exist 2203 empty 2205 nabla 2207 isin 2208 notin 2209 ni 220b prod 220f sum 2211 minus 2212 lowast 2217 radic 221a prop 221d "
                + "infin 221e ang 2220 and 2227 or 2228 cap 2229 cup 222a int 222b there4 2234 sim 223c cong 2245 asymp 2248 ne 2260 equiv 2261 le 2264 ge 2265 sub 2282 "
                + "sup 2283 nsub 2284 sube 2286 supe 2287 oplus 2295 otimes 2297 perp 22a5 sdot 22c5 lceil 2308 rceil 2309 lfloor 230a rfloor 230b lang 27e8 rang 27e9 "
                + "loz 25ca spades 2660 clubs 2663 hearts 2665 diams 2666";
        String[] t = e.split(" ");
        for (int i = 0; i < t.length; i += 2) NAMED.put(t[i], String.valueOf((char) Integer.parseInt(t[i + 1], 16)));
    }

    /** What the numbers 128 to 159 stand for: browsers read them as Windows letters, so &#146; is a quote mark. */
    static final String WIN = "\u20ac\u0081\u201a\u0192\u201e\u2026\u2020\u2021\u02c6\u2030\u0160\u2039\u0152\u008d\u017d\u008f"
            + "\u0090\u2018\u2019\u201c\u201d\u2022\u2013\u2014\u02dc\u2122\u0161\u203a\u0153\u009d\u017e\u0178";

    public static String ofHtml(String html) { return normalize(strip(html, "")); }

    /**
     * Places in {@link #ofHtml}'s text where a new line starts on the page but the file has no space ("end." and "Start"
     * in two paragraphs), in order. The text itself must stay as it is, because the page counts the same way; a quoted
     * passage puts a space there.
     */
    public static int[] breaks(String html) {
        String s = strip(html, BREAK);
        int[] at = new int[16];
        int n = 0, len = 0;
        boolean lastSpace = true, block = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == BREAK.charAt(0)) { block = true; continue; }
            if (c == '\u00ad') continue;
            if (ws(c)) { if (!lastSpace) len++; lastSpace = true; continue; }
            if (block && !lastSpace) {
                if (n == at.length) at = Arrays.copyOf(at, n * 2);
                at[n++] = len;
            }
            len++;
            lastSpace = block = false;
        }
        return Arrays.copyOf(at, n);
    }

    static final Pattern ANCHOR = Pattern.compile("<[a-zA-Z][^<>]*?\\s(?:id|name)\\s*=\\s*(?:\"([^\"<>]*)\"|'([^'<>]*)')");

    /** Where in {@link #ofHtml}'s text each of these anchors is: 0 for an empty one (the start of the file), -1 for one that isn't there. */
    public static int[] anchors(String html, List<String> ids) {
        int[] at = new int[ids.size()];
        Map<String, List<Integer>> want = new HashMap<>();
        for (int i = 0; i < at.length; i++) {
            String id = ids.get(i);
            if (id == null || id.isEmpty()) continue;
            at[i] = -1;
            if (!want.containsKey(id)) want.put(id, new ArrayList<Integer>());
            want.get(id).add(i);
        }
        if (want.isEmpty()) return at;
        // a mark before each of their tags, counted in the text
        char mark = '\uF8F6';
        Matcher bm = BODY.matcher(html);
        String s = DROP.matcher(bm.find() ? html.substring(bm.end()) : html).replaceAll("").replace(String.valueOf(mark), "");
        List<List<Integer>> order = new ArrayList<>();
        StringBuilder out = new StringBuilder(s.length() + 64);
        int from = 0;
        for (Matcher m = ANCHOR.matcher(s); !want.isEmpty() && m.find(); ) {
            List<Integer> l = want.remove(decode(m.group(1) != null ? m.group(1) : m.group(2)));
            if (l == null) continue;
            out.append(s, from, m.start()).append(mark);
            from = m.start();
            order.add(l);
        }
        s = decode(untag(out.append(s, from, s.length()).toString(), ""));
        int len = 0, k = 0;
        boolean lastSpace = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == mark) { if (k < order.size()) for (int x : order.get(k++)) at[x] = len; continue; }
            if (c == '\u00ad') continue;
            if (ws(c)) { if (!lastSpace) len++; lastSpace = true; }
            else { len++; lastSpace = false; }
        }
        return at;
    }

    /** Stands for the start or end of a block while looking for breaks; a private character no book uses for text. */
    static final String BREAK = "\uF8F7";
    static final Set<String> BLOCKS = new HashSet<>(Arrays.asList(("p div h1 h2 h3 h4 h5 h6 li ul ol dl dt dd blockquote section article aside header footer nav "
            + "figure figcaption table tr td th hr br pre center").split(" ")));

    static String strip(String html, String block) {
        Matcher bm = BODY.matcher(html);
        String s = bm.find() ? html.substring(bm.end()) : html;
        s = DROP.matcher(s).replaceAll("");
        return decode(untag(s, block));
    }

    /** The text without its tags, read the way a browser reads them; the tags that start or end a line leave the block mark. */
    static String untag(String s, String block) {
        StringBuilder out = new StringBuilder(s.length());
        int n = s.length(), from = 0;
        for (int lt = s.indexOf('<'); lt >= 0; lt = s.indexOf('<', from)) {
            out.append(s, from, lt);
            int i = lt + 1;
            boolean close = i < n && s.charAt(i) == '/';
            if (close) i++;
            char c = i < n ? s.charAt(i) : ' ';
            if (!letter(c) && !close && c != '!' && c != '?') { out.append('<'); from = lt + 1; continue; }       // "a < b"
            int end = letter(c) ? tagEnd(s, i) : s.indexOf('>', i);
            if (end < 0) return out.toString();         // a tag that never ends hides the rest
            from = end + 1;
            if (!letter(c)) continue;
            int e = i;
            while (e < end && s.charAt(e) != '/' && !ws(s.charAt(e))) e++;
            String name = s.substring(i, e).toLowerCase(Locale.ROOT);
            if (!block.isEmpty() && BLOCKS.contains(name)) out.append(block);
            // the first line break in a <pre> isn't part of it
            if (!close && name.equals("pre")) { if (s.startsWith("\r\n", from)) from += 2; else if (s.startsWith("\n", from)) from++; }
        }
        return out.append(s, from, n).toString();
    }

    private static boolean letter(char c) { return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'; }

    /** Where the tag ends whose name starts at i. A > inside a quoted value (alt="a > b") doesn't end it. -1 when it never ends. */
    static int tagEnd(String s, int i) {
        boolean value = false;          // after an =, where a quote opens a value
        for (int n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if (c == '>') return i;
            if (value && (c == '"' || c == '\'')) {
                i = s.indexOf(c, i + 1);
                if (i < 0) return -1;
                value = false;
            } else if (c == '=') value = true;
            else if (!ws(c)) value = false;
        }
        return -1;
    }

    /** Part of the text, with a space at each break inside it. */
    static String quote(String text, int from, int to, int[] breaks) {
        if (breaks == null || breaks.length == 0) return text.substring(from, to);
        int k = Arrays.binarySearch(breaks, from + 1);
        if (k < 0) k = -k - 1;
        StringBuilder sb = new StringBuilder(to - from + 8);
        int at = from;
        for (; k < breaks.length && breaks[k] < to; k++) { sb.append(text, at, breaks[k]).append(' '); at = breaks[k]; }
        return sb.append(text, at, to).toString();
    }

    static String decode(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = ENTITY.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String g = m.group(1), rep;
            if (g.startsWith("#x") || g.startsWith("#X")) rep = cp(number(g.substring(2), 16));
            else if (g.startsWith("#")) rep = cp(number(g.substring(1), 10));
            else rep = NAMED.containsKey(g) ? NAMED.get(g) : m.group();
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** A character number, or -1 (shown as the replacement character, as browsers do) when it is absurdly large. */
    static int number(String s, int radix) {
        try { return Integer.parseInt(s, radix); } catch (NumberFormatException e) { return -1; }
    }

    static String cp(int c) {
        if (c >= 128 && c < 160) return WIN.substring(c - 128, c - 127);
        if (c == 0 || c >= 0xD800 && c < 0xE000) c = -1;
        try { return new String(Character.toChars(c)); } catch (Exception e) { return "�"; }
    }

    /** Same character class as JavaScript's \s (plus U+00A0 / U+FEFF, which \s already includes). */
    static boolean ws(char c) {
        switch (c) {
            case '\t': case '\n': case '\u000b': case '\f': case '\r': case ' ': case ' ': case ' ':
            case ' ': case ' ': case ' ': case ' ': case '　': case '﻿':
                return true;
            default:
                return c >= ' ' && c <= ' ';
        }
    }

    public static String normalize(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean lastSpace = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '­') continue;
            if (ws(c)) { if (lastSpace) continue; out.append(' '); lastSpace = true; }
            else { out.append(c); lastSpace = false; }
        }
        return out.toString();
    }

    public static String lower(String s) {
        char[] a = s.toCharArray();
        for (int i = 0; i < a.length; i++) a[i] = Character.toLowerCase(a[i]);
        return new String(a);
    }

    /** Plain letters for U+00C0 to U+024F and U+1E00 to U+1EFF, or 0 where a letter has none. */
    private static final char[] PLAIN = new char[0x190], PLAIN2 = new char[0x100];
    static {
        for (int i = 0; i < PLAIN.length; i++) PLAIN[i] = plain((char) (0xC0 + i));
        for (int i = 0; i < PLAIN2.length; i++) PLAIN2[i] = plain((char) (0x1E00 + i));
        String odd = "\u00d8O\u00f8o\u0110D\u0111d\u0141L\u0142l\u0131i";
        for (int i = 0; i < odd.length(); i += 2) PLAIN[odd.charAt(i) - 0xC0] = odd.charAt(i + 1);
    }

    private static char plain(char c) {
        String d = java.text.Normalizer.normalize(String.valueOf(c), java.text.Normalizer.Form.NFD);
        return d.length() > 1 && letter(d.charAt(0)) ? d.charAt(0) : 0;
    }

    /**
     * The text as search compares it: small letters, no accents, and one kind of quote mark, apostrophe and dash, so that
     * don't finds don\u2019t and cafe finds caf\u00e9. Every character stays one character, so places in it are places in the text.
     */
    public static String fold(String s) {
        char[] a = s.toCharArray();
        for (int i = 0; i < a.length; i++) {
            char c = a[i];
            if (c >= 0x80) {
                char p = 0;
                if (c >= 0xC0 && c < 0x250) p = PLAIN[c - 0xC0];
                else if (c >= 0x1E00 && c < 0x1F00) p = PLAIN2[c - 0x1E00];
                else switch (c) {
                    case '\u2018': case '\u2019': case '\u201a': case '\u201b': case '\u2032': case '\u02bc': case '\u00b4': case '\u2039': case '\u203a': p = '\''; break;
                    case '\u201c': case '\u201d': case '\u201e': case '\u201f': case '\u2033': case '\u00ab': case '\u00bb': p = '"'; break;
                    case '\u2010': case '\u2011': case '\u2012': case '\u2013': case '\u2014': case '\u2015': case '\u2212': p = '-'; break;
                    default:
                }
                if (p != 0) c = p;
            } else if (c == '`') c = '\'';
            a[i] = Character.toLowerCase(c);
        }
        return new String(a);
    }

    public static class Hit { public int section, start, len; public String before, match, after; }

    /** foldedText is {@link #fold} of the text. */
    public static List<Hit> find(String text, String foldedText, String q, int section, int max, int[] breaks) {
        List<Hit> out = new ArrayList<>();
        String nq = fold(normalize(q));
        if (nq.isEmpty()) return out;
        int pos = foldedText.indexOf(nq);
        while (pos >= 0 && out.size() < max) {
            Hit h = new Hit();
            h.section = section; h.start = pos; h.len = nq.length();
            int a = Math.max(0, pos - 48), b = Math.min(text.length(), pos + nq.length() + 70);
            while (a > 0 && a < pos && text.charAt(a) != ' ') a++;       // start on a word boundary
            int end = pos + nq.length();
            boolean newLine = breaks != null && Arrays.binarySearch(breaks, pos) >= 0, lineEnds = breaks != null && Arrays.binarySearch(breaks, end) >= 0;
            h.before = (a > 0 ? "…" : "") + quote(text, a, pos, breaks) + (newLine ? " " : "");
            h.match = text.substring(pos, end);
            h.after = (lineEnds ? " " : "") + quote(text, end, b, breaks) + (b < text.length() ? "…" : "");
            out.add(h);
            pos = foldedText.indexOf(nq, pos + Math.max(1, nq.length()));
        }
        return out;
    }
}
