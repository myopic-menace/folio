package com.ev.folio;

import java.util.Arrays;
import java.util.regex.Pattern;

/** Tells the chapter headings of a plain text book from its sentences. Pure Java (test/NT.java). */
final class TextHead {
    private TextHead() {}

    /** Up to 399; the end makes sure there was a numeral at all. */
    static final String ROMAN = "c{0,3}(xc|xl|l?x{0,3})(ix|iv|v?i{0,3})(?<=[ivxlc])";
    static final String NUMBERS = "(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|(twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)([\\s-]+(one|two|three|four|five|six|seven|eight|nine))?|(a|one)\\s+hundred)";
    static final String ORDINALS = "first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth|eleventh|twelfth|last|final";
    /** Headings in a plain text book. */
    static final Pattern HEAD = Pattern.compile("^\\s*((chapter|book|part|letter|section)\\s+([0-9]+|" + ROMAN + "|" + NUMBERS + "|the\\s+(" + ORDINALS + ")|[a-z](?=\\s*([.:\\u2013\\u2014-]|$)))\\b.{0,60}|" + ROMAN + "\\.?|prologue|epilogue|preface|introduction)\\s*$", Pattern.CASE_INSENSITIVE);
    /** Up to 3.2.1, which took "Part of me wanted to leave." and "Did" for headings too. A long book is still cut into parts where it was then, because places and highlights count from there. */
    static final Pattern CUT = Pattern.compile("^\\s*((chapter|book|part|letter|section)\\s+([0-9]+|[ivxlcdm]+|[a-z]+)\\b.{0,60}|[ivxlcdm]{1,7}\\.?|prologue|epilogue|preface|introduction)\\s*$", Pattern.CASE_INSENSITIVE);

    // ---- books whose lines were cut at a fixed width (Project Gutenberg and most old text files) ----

    /** The rule up to 3.2.2. It took everything after line 399 for one line, so a long book kept its cut lines. Only counts where a long book is cut into parts, which must stay where it was. */
    static boolean oldWrapped(String text) {
        int lines = 0, len = 0;
        for (String l : text.split("\n", 400)) if (!l.trim().isEmpty()) { lines++; len += l.length(); }
        return lines > 20 && len / Math.max(1, lines) > 45 && len / Math.max(1, lines) < 82;
    }

    /** The width the lines were cut at, or 0 when the line breaks are the writer's own. */
    static int width(String text) {
        int[] lens = new int[6000], next = new int[6000];
        int n = 0, from = 0;
        String was = null;
        while (from <= text.length() && n < lens.length) {
            int nl = text.indexOf('\n', from);
            String l = trimEnd(text.substring(from, nl < 0 ? text.length() : nl));
            if (was != null && !was.isEmpty() && !l.isEmpty()) { lens[n] = was.length(); next[n++] = firstWord(l); }
            was = l;
            if (nl < 0) break;
            from = nl + 1;
        }
        if (n < 16) return 0;
        int[] s = Arrays.copyOf(lens, n);
        Arrays.sort(s);
        int w = s[(int) (n * 0.95)];
        if (w < 40 || w > 120) return 0;
        int full = 0;
        for (int i = 0; i < n; i++) if (full(lens[i], next[i], w)) full++;
        return full >= n * 0.55 ? w : 0;
    }

    /** A line is full when the next word would not have fitted on it (give or take a few letters: some files were cut by hand). */
    private static boolean full(int len, int nextWord, int width) { return len + 1 + nextWord > width - 4; }

    private static int firstWord(String l) {
        int a = indent(l), b = a;
        while (b < l.length() && l.charAt(b) > ' ') b++;
        return b - a;
    }

    private static int indent(String l) { int a = 0; while (a < l.length() && l.charAt(a) <= ' ') a++; return a; }

    private static String trimEnd(String l) { int e = l.length(); while (e > 0 && l.charAt(e - 1) <= ' ') e--; return l.substring(0, e); }

    /** A paragraph with its cut lines joined. Verse, lists and addresses keep their lines, and so does a line that starts further in than the one before. */
    static String flow(String para, int width) {
        if (width <= 0 || para.indexOf('\n') < 0) return para;
        String[] l = para.split("\n");
        int full = 0;
        for (int i = 0; i < l.length; i++) l[i] = trimEnd(l[i]);
        for (int i = 0; i + 1 < l.length; i++) if (full(l[i].length(), firstWord(l[i + 1]), width)) full++;
        boolean join = full * 2 >= l.length - 1;
        StringBuilder sb = new StringBuilder(para.length());
        for (int i = 0; i < l.length; i++) {
            if (i > 0) sb.append(join && (i == 1 || indent(l[i]) < indent(l[i - 1]) + 2) ? ' ' : '\n');
            sb.append(l[i].trim());
        }
        return sb.toString();
    }
}
