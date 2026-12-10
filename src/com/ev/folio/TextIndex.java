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

    public static String ofHtml(String html) {
        Matcher bm = BODY.matcher(html);
        String s = bm.find() ? html.substring(bm.end()) : html;
        s = DROP.matcher(s).replaceAll("");
        s = TAG.matcher(s).replaceAll("");
        s = decode(s);
        return normalize(s);
    }

    static String decode(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = ENTITY.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String g = m.group(1), rep;
            if (g.startsWith("#x") || g.startsWith("#X")) rep = cp(Integer.parseInt(g.substring(2), 16));
            else if (g.startsWith("#")) rep = cp(Integer.parseInt(g.substring(1)));
            else rep = NAMED.containsKey(g) ? NAMED.get(g) : m.group();
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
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
    public static List<Hit> find(String text, String lowerText, String q, int section, int max) {
        List<Hit> out = new ArrayList<>();
        String nq = lower(normalize(q));
        if (nq.isEmpty()) return out;
        int pos = lowerText.indexOf(nq);
        while (pos >= 0 && out.size() < max) {
            Hit h = new Hit();
            h.section = section; h.start = pos; h.len = nq.length();
            int a = Math.max(0, pos - 48), b = Math.min(text.length(), pos + nq.length() + 70);
            while (a > 0 && a < pos && text.charAt(a) != ' ') a++;       // start on a word boundary
            h.before = (a > 0 ? "…" : "") + text.substring(a, pos);
            h.match = text.substring(pos, pos + nq.length());
            h.after = text.substring(pos + nq.length(), b) + (b < text.length() ? "…" : "");
            out.add(h);
            pos = lowerText.indexOf(nq, pos + Math.max(1, nq.length()));
        }
        return out;
    }
}
