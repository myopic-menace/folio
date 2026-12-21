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
    static final Pattern DROP = Pattern.compile("<!--.*?-->|<(script|style|noscript|title)\\b[^>]*>.*?</\\1\\s*>|<\\?.*?\\?>|<!\\[CDATA\\[|\\]\\]>|<svg class=\"noidx\"[^>]*>.*?</svg>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    static final Pattern TAG = Pattern.compile("<[^>]*>");
    static final Pattern ENTITY = Pattern.compile("&(#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]*);");
    static final Map<String, String> NAMED = new HashMap<>();
    static {
        String[] e = {"amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", " ", "shy", "­",
                "mdash", "—", "ndash", "–", "hellip", "…", "lsquo", "‘", "rsquo", "’", "ldquo", "“",
                "rdquo", "”", "sbquo", "‚", "bdquo", "„", "laquo", "«", "raquo", "»", "copy", "©",
                "reg", "®", "trade", "™", "deg", "°", "middot", "·", "bull", "•", "dagger", "†",
                "Dagger", "‡", "sect", "§", "para", "¶", "times", "×", "divide", "÷", "minus", "−",
                "frac12", "½", "frac14", "¼", "frac34", "¾", "eacute", "é", "egrave", "è", "ecirc", "ê",
                "aacute", "á", "agrave", "à", "acirc", "â", "auml", "ä", "ouml", "ö", "uuml", "ü",
                "Auml", "Ä", "Ouml", "Ö", "Uuml", "Ü", "szlig", "ß", "ccedil", "ç", "ntilde", "ñ",
                "iacute", "í", "oacute", "ó", "uacute", "ú", "aring", "å", "oslash", "ø", "aelig", "æ",
                "thinsp", " ", "ensp", " ", "emsp", " ", "zwnj", "‌", "zwj", "‍", "prime", "′",
                "Prime", "″", "pound", "£", "euro", "€", "cent", "¢", "yen", "¥", "iexcl", "¡", "iquest", "¿"};
        for (int i = 0; i < e.length; i += 2) NAMED.put(e[i], e[i + 1]);
    }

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

    /** Stands for the start or end of a block while looking for breaks; a private character no book uses for text. */
    static final String BREAK = "\uF8F7";
    static final Pattern BLOCK = Pattern.compile("</?(?:p|div|h[1-6]|li|ul|ol|dl|dt|dd|blockquote|section|article|aside|header|footer|nav|figure|figcaption|table|tr|td|th|hr|br|pre|center)\\b[^>]*>", Pattern.CASE_INSENSITIVE);

    static String strip(String html, String block) {
        Matcher bm = BODY.matcher(html);
        String s = bm.find() ? html.substring(bm.end()) : html;
        s = DROP.matcher(s).replaceAll("");
        if (!block.isEmpty()) s = BLOCK.matcher(s).replaceAll(block);
        s = TAG.matcher(s).replaceAll("");
        return decode(s);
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

    public static final class Hit { public int section, start, len; public String before, match, after; }

    /** All matches of q (case-insensitive, whitespace-normalized) in one section's text. */
    public static List<Hit> find(String text, String lowerText, String q, int section, int max) { return find(text, lowerText, q, section, max, null); }

    public static List<Hit> find(String text, String lowerText, String q, int section, int max, int[] breaks) {
        List<Hit> out = new ArrayList<>();
        String nq = lower(normalize(q));
        if (nq.isEmpty()) return out;
        int pos = lowerText.indexOf(nq);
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
            pos = lowerText.indexOf(nq, pos + Math.max(1, nq.length()));
        }
        return out;
    }
}
