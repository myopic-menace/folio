package com.ev.folio;

import java.util.regex.*;

/**
 * Colours a book insists on. Folio's page colours win over a book's own ({@code * { color: inherit !important }}), except
 * where the book writes !important as well: its black text then stood on a dark page, where it can't be seen. The word is
 * taken off text and background colours as the page is shown; the file stays as it is. Pure Java (test/NT.java).
 */
final class BookCss {
    private BookCss() {}

    private static final Pattern COLOR = Pattern.compile("(?<![\\w-])((?:color|background|background-color)\\s*:[^;{}!<>]{1,400})!\\s*important", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMPORTANT = Pattern.compile("!\\s*important", Pattern.CASE_INSENSITIVE);
    /** The places in a page that hold styles: a style element, or a tag with a style attribute. */
    private static final Pattern STYLED = Pattern.compile("<style\\b[^>]*>.*?</style|<[a-z][^<>]*?\\sstyle\\s*=\\s*(?:\"[^\"<>]*\"|'[^'<>]*')", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    static String css(String s) {
        return IMPORTANT.matcher(s).find() ? COLOR.matcher(s).replaceAll("$1") : s;
    }

    static String html(String s) {
        if (!IMPORTANT.matcher(s).find()) return s;
        Matcher m = STYLED.matcher(s);
        StringBuilder out = new StringBuilder(s.length());
        int from = 0;
        while (m.find()) {
            out.append(s, from, m.start()).append(css(m.group()));
            from = m.end();
        }
        return out.append(s, from, s.length()).toString();
    }
}
