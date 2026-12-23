package com.ev.folio;

import java.util.*;

/** The plain-text side of searching and marking PDFs, kept apart from Android so it can be tested on its own. */
public final class PdfWords {
    /**
     * A PDF's words the way a person reads them: one line, single spaces, and a word cut in two at the end of a line
     * whole again. The phone's PDF code gives such a cut as a hyphen and a line break.
     */
    public static String flat(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '-' && i > 0 && Character.isLetter(s.charAt(i - 1))) {
                int j = i + 1;
                while (j < s.length() && (s.charAt(j) == '\r' || s.charAt(j) == '\n')) j++;
                if (j > i + 1 && j < s.length() && Character.isLowerCase(s.charAt(j))) { i = j - 1; continue; }
            }
            out.append(c < ' ' || c == '\u00a0' ? ' ' : c);
        }
        return TextIndex.normalize(out.toString());
    }

    /**
     * The ways to write what was typed: the phone's PDF search takes capitals and accents as the same letter, but not
     * the kinds of quote mark and dash, and books hardly ever use the ones on a keyboard. What was typed comes first.
     */
    public static List<String> variants(String q) {
        q = TextIndex.normalize(q).trim();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (q.isEmpty()) return new ArrayList<>();
        out.add(q);
        String plain = q.replaceAll("[\u2018\u2019\u201b\u02bc\u00b4`\u2032]", "'").replaceAll("[\u201c\u201d\u201f\u2033]", "\"").replaceAll("[\u2010\u2011\u2012\u2013\u2014\u2015\u2212]", "-");
        for (int quotes = 0; quotes < 2; quotes++) {
            String s = quotes == 0 ? plain : curl(plain);
            out.add(s);
            if (s.indexOf('-') >= 0) for (String dash : new String[]{"\u2010", "\u2011", "\u2013", "\u2014"}) out.add(s.replace("-", dash));
        }
        // a word in single quotes may open with the closing mark ('tis), so both are tried
        if (plain.indexOf('\'') >= 0) out.add(plain.replace('\'', '\u2019'));
        return new ArrayList<>(out);
    }

    /** Straight quote marks as printed ones: opening at the start of a word, closing elsewhere. */
    static String curl(String s) {
        StringBuilder sb = new StringBuilder(s);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean opens = (i == 0 || " (-[\u2014".indexOf(s.charAt(i - 1)) >= 0) && i + 1 < s.length() && s.charAt(i + 1) != ' ';
            if (c == '\'') sb.setCharAt(i, opens ? '\u2018' : '\u2019');
            else if (c == '"') sb.setCharAt(i, opens ? '\u201c' : '\u201d');
        }
        return sb.toString();
    }

    /** How many characters at the start of the text are the match for what was looked for. */
    public static int matchLength(String text, String query) {
        String t = TextIndex.fold(text), q = TextIndex.fold(TextIndex.normalize(query).trim());
        int i = 0, j = 0;
        while (i < t.length() && j < q.length()) {
            if (t.charAt(i) == q.charAt(j)) { i++; j++; }
            else if (q.charAt(j) == '-') j++;       // well-known, cut at its own hyphen and joined by flat()
            else if (t.charAt(i) == '-') i++;       // a cut word flat() left alone
            else break;
        }
        return j == q.length() ? i : Math.min(text.length(), q.length());
    }

    /** The words around a match for the list of results: the same length and look as in a book. */
    public static void quote(TextIndex.Hit h, String rawBefore, String rawFrom, String query) {
        String b = flat(rawBefore + "|"), r = flat(rawFrom);        // the mark keeps the space before the match
        b = b.substring(0, b.length() - 1);
        int n = matchLength(r, query);
        int a = Math.max(0, b.length() - 48);
        if (a > 0) while (a < b.length() && b.charAt(a) != ' ') a++;
        if (a >= b.length()) a = Math.max(0, b.length() - 48);
        h.len = n;
        h.before = (a > 0 ? "\u2026" : "") + b.substring(a);
        h.match = r.substring(0, n);
        h.after = r.length() > n + 70 ? r.substring(n, n + 70) + "\u2026" : r.substring(n);
    }

    /** The first words of a marked passage, short enough to be on one line: what it is found by again. */
    public static String firstPiece(String raw) {
        String s = raw.trim();
        int nl = s.length();
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < ' ') { nl = i; break; }
        // a cut word's hyphen isn't in the page's text as such
        if (nl < s.length() && nl > 1 && s.charAt(nl - 1) == '-') nl--;
        return s.substring(0, Math.min(nl, 60)).trim();
    }

    /**
     * Boxes (left, top, right, bottom, one after another) of one passage, evened out. They come drawn tight around the letters, so a
     * line without tall letters would get a thinner mark than the one above it.
     */
    public static float[] even(float[] r) {
        float tall = 0;
        for (int i = 0; i + 3 < r.length; i += 4) tall = Math.max(tall, r[i + 3] - r[i + 1]);
        float[] out = r.clone();
        for (int i = 0; i + 3 < r.length; i += 4) {
            float h = r[i + 3] - r[i + 1], room = h > tall * 0.4f ? tall - h : 0, pad = Math.max(h, room > 0 ? tall : h) * 0.1f;
            out[i] = r[i] - pad * 0.6f; out[i + 2] = r[i + 2] + pad * 0.6f;
            out[i + 1] = r[i + 1] - room * 0.55f - pad; out[i + 3] = r[i + 3] + room * 0.45f + pad;
        }
        return out;
    }
}
