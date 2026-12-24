package com.ev.folio;

import java.util.*;
import java.util.regex.*;

/**
 * The page numbers a PDF has printed on its own pages. A book of 420 pages starts with a cover and a preface, so its page 23
 * is the 33rd in the file, and "see page 150" would land ten pages off. The file may say them itself; few do, so a couple of
 * dozen pages are looked at and what stands at their top and foot is compared.
 */
final class PdfNumbers {
    /** What is printed on each page, or null where nothing is (known). Null as a whole when the numbers are the plain count. */
    final String[] printed;
    final int count;

    PdfNumbers(String[] printed, int count) {
        this.count = count;
        boolean any = false;
        if (printed != null) for (int i = 0; i < printed.length; i++) any |= printed[i] != null && !printed[i].equals(String.valueOf(i + 1));
        this.printed = any ? printed : null;
    }

    static PdfNumbers of(PdfInk ink) {
        int n = ink.pages();
        try {
            PdfNumbers own = new PdfNumbers(told(ink.doc, n), n);
            if (own.printed != null) return own;
        } catch (Exception e) { /* then from the pages */ }
        try { return new PdfNumbers(seen(ink, n), n); } catch (Exception e) { return new PdfNumbers(null, n); }
    }

    /** What is printed on a page where that isn't the plain count, else null. */
    String at(int page) { return printed == null || page < 0 || page >= printed.length ? null : printed[page]; }

    /** "Page 23 (33 of 420)", or "Page 33 of 420" where the two are the same. */
    String place(int page) {
        String p = at(page);
        return p == null || p.equals(String.valueOf(page + 1)) ? "Page " + (page + 1) + " of " + count : "Page " + p + " (" + (page + 1) + " of " + count + ")";
    }

    /** "Page 23", for lists. A page without a number, in a file where others have one, says which it is. */
    String name(int page) {
        String p = at(page);
        return p != null ? "Page " + p : printed == null ? "Page " + (page + 1) : "Page " + (page + 1) + " of " + count;
    }

    /** For a column of numbers: the printed one, or the count where there is none anywhere. */
    String brief(int page) { String p = at(page); return p != null ? p : printed == null ? String.valueOf(page + 1) : ""; }

    /** The page with this number on it, or the next one there is; without printed numbers, that many pages in; -1 for none. */
    int find(String typed) {
        String t = typed.trim();
        if (t.isEmpty()) return -1;
        if (printed != null) for (int i = 0; i < printed.length; i++) if (t.equalsIgnoreCase(printed[i])) return i;
        if (!t.matches("[0-9]{1,6}")) return -1;
        int k = Integer.parseInt(t);
        if (printed != null) {
            // an empty page that was left out of the file: the one after it
            for (int i = 0; i < printed.length && k > 0; i++) if (printed[i] != null && printed[i].matches("[0-9]{1,6}") && Integer.parseInt(printed[i]) >= k) return i;
            return -1;
        }
        return k >= 1 && k <= count ? k - 1 : -1;
    }

    /** Whether some pages are numbered with letters (vii), so that a number pad won't do. */
    boolean letters() { if (printed != null) for (String s : printed) if (s != null && !s.matches("[0-9]+")) return true; return false; }

    // ---------------- as the file says ----------------
    private static String[] told(PdfOutline doc, int n) throws Exception {
        Map<String, Object> root = PdfOutline.dict(doc.resolve(doc.trailer.get("Root")));
        TreeMap<Integer, Map<String, Object>> parts = new TreeMap<>();
        if (root != null) tree(doc, root.get("PageLabels"), parts, 0);
        if (parts.isEmpty()) return null;
        String[] out = new String[n];
        for (int i = 0; i < n; i++) {
            Map.Entry<Integer, Map<String, Object>> e = parts.floorEntry(i);
            if (e == null) continue;
            Object first = doc.resolve(e.getValue().get("St")), lead = doc.resolve(e.getValue().get("P"));
            int v = (first instanceof Number ? ((Number) first).intValue() : 1) + i - e.getKey();
            String s = PdfOutline.str(doc.resolve(e.getValue().get("S"))), num = s == null ? "" : count(s, v);
            String all = (lead instanceof PdfOutline.Str ? PdfOutline.text(((PdfOutline.Str) lead).b) : "") + num;
            out[i] = all.trim().isEmpty() || all.length() > 20 ? null : all.trim();
        }
        return out;
    }

    private static void tree(PdfOutline doc, Object node, TreeMap<Integer, Map<String, Object>> out, int deep) throws Exception {
        Map<String, Object> d = PdfOutline.dict(doc.resolve(node));
        if (d == null || deep > 20 || out.size() > 50000) return;
        Object nums = doc.resolve(d.get("Nums")), kids = doc.resolve(d.get("Kids"));
        if (nums instanceof List) for (int i = 0; i + 1 < ((List<?>) nums).size(); i += 2) {
            Object k = doc.resolve(((List<?>) nums).get(i));
            Map<String, Object> v = PdfOutline.dict(doc.resolve(((List<?>) nums).get(i + 1)));
            if (k instanceof Number && v != null) out.put(((Number) k).intValue(), v);
        }
        if (kids instanceof List) for (Object k : (List<?>) kids) tree(doc, k, out, deep + 1);
    }

    private static String count(String style, int v) {
        if (v < 1) return "";
        switch (style) {
            case "r": return v < 4000 ? roman(v) : String.valueOf(v);
            case "R": return v < 4000 ? roman(v).toUpperCase(Locale.ROOT) : String.valueOf(v);
            case "a": case "A": {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i <= (v - 1) / 26 && i < 20; i++) sb.append((char) (style.charAt(0) + (v - 1) % 26));
                return sb.toString();
            }
            default: return String.valueOf(v);
        }
    }

    static String roman(int v) {
        StringBuilder sb = new StringBuilder();
        int[] n = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] s = {"m", "cm", "d", "cd", "c", "xc", "l", "xl", "x", "ix", "v", "iv", "i"};
        for (int i = 0; i < n.length; i++) while (v >= n[i]) { sb.append(s[i]); v -= n[i]; }
        return sb.toString();
    }

    // ---------------- as the pages show ----------------
    private static final int LOOK = 26;
    private static final Pattern ENDS = Pattern.compile("^[-\u2013\u2014| ]*([0-9]{1,4})(?![0-9.,/:])|(?<![0-9.,/:])([0-9]{1,4})[-\u2013\u2014| ]*$");
    private static final Pattern FRONT = Pattern.compile("^([ivxl]{1,7})(?![a-z])|(?<![a-z])([ivxl]{1,7})$");

    private static String[] seen(PdfInk ink, int n) throws Exception {
        if (n < 4) return null;
        int looks = Math.min(n, LOOK);
        int[] at = new int[looks];
        int[][] found = new int[looks][];
        int written = 0;
        for (int k = 0; k < looks; k++) {
            at[k] = n <= LOOK ? k : (int) ((k + 0.5) * n / LOOK);
            List<String> rows = rows(ink.page(at[k]));
            found[k] = numbers(rows, false);
            if (!rows.isEmpty()) written++;
        }
        // the longest run of numbers that go up as the pages do; where empty pages were left out they go up a little faster
        float[][] best = new float[looks][];
        int[][] fromPage = new int[looks][], fromWhich = new int[looks][];
        float most = 0;
        int endPage = -1, endWhich = -1;
        for (int k = 0; k < looks; k++) {
            best[k] = new float[found[k].length]; fromPage[k] = new int[found[k].length]; fromWhich[k] = new int[found[k].length];
            for (int a = 0; a < found[k].length; a++) {
                best[k][a] = 1; fromPage[k][a] = -1;
                for (int q = 0; q < k; q++) for (int b = 0; b < found[q].length; b++) {
                    int pages = at[k] - at[q], more = found[k][a] - found[q][b] - pages;
                    if (more < 0 || more > Math.max(2, pages / 3)) continue;
                    float v = best[q][b] + (more == 0 ? 1 : 0.7f);
                    if (v > best[k][a]) { best[k][a] = v; fromPage[k][a] = q; fromWhich[k][a] = b; }
                }
                if (best[k][a] > most) { most = best[k][a]; endPage = k; endWhich = a; }
            }
        }
        if (most < 2.4f || most < written * 0.4f) return null;
        ArrayList<int[]> run = new ArrayList<>();
        for (int k = endPage, a = endWhich; k >= 0; ) { run.add(0, new int[]{at[k], found[k][a]}); int q = fromPage[k][a]; a = q < 0 ? 0 : fromWhich[k][a]; k = q; }
        // the numbers of footnotes go up too, but hardly ever by one a page
        int steady = 0;
        for (int i = 1; i < run.size(); i++) if (run.get(i)[1] - run.get(i - 1)[1] == run.get(i)[0] - run.get(i - 1)[0]) steady++;
        if (steady * 2 < run.size() - 1) return null;
        int[] v = new int[n];
        int[] first = run.get(0), last = run.get(run.size() - 1);
        for (int p = first[0]; p >= 0; p--) v[p] = Math.max(0, first[1] - (first[0] - p));
        for (int p = last[0]; p < n; p++) v[p] = last[1] + p - last[0];
        for (int i = 1; i < run.size(); i++) between(ink, v, run.get(i - 1), run.get(i), 0);
        String[] out = new String[n];
        int front = 0;
        for (int p = 0; p < n; p++) if (v[p] > 0) out[p] = String.valueOf(v[p]); else if (front == p) front++;
        // the pages before: i, ii, iii
        Map<Integer, Integer> votes = new HashMap<>(), firsts = new HashMap<>();
        int by = 0, off = 0;
        for (int p = 0; p < front && p < 40; p++) for (int x : numbers(rows(ink.page(p)), true)) {
            int c = votes.containsKey(x - p) ? votes.get(x - p) + 1 : 1;
            votes.put(x - p, c);
            if (c == 1) firsts.put(x - p, p);
            if (c > by) { by = c; off = x - p; }
        }
        if (by >= 2) for (int p = firsts.get(off); p < front; p++) out[p] = roman(p + off);      // the cover before them stays without
        return out;
    }

    /** Fills in the pages between two known ones. Where the numbers jump in between, the page of the jump is looked for. */
    private static void between(PdfInk ink, int[] v, int[] a, int[] b, int deep) throws Exception {
        v[a[0]] = a[1]; v[b[0]] = b[1];
        int gap = b[0] - a[0];
        if (gap < 2) return;
        if (b[1] - a[1] == gap) { for (int p = a[0] + 1; p < b[0]; p++) v[p] = a[1] + p - a[0]; return; }
        int mid = a[0] + gap / 2;
        for (int k = 0; deep < 14 && k < 9; k++) {
            int p = mid + (k % 2 == 0 ? k / 2 : -(k + 1) / 2);
            if (p <= a[0] || p >= b[0]) continue;
            for (int x : numbers(rows(ink.page(p)), false)) if (x - a[1] >= p - a[0] && b[1] - x >= b[0] - p) {
                int[] m = {p, x};
                between(ink, v, a, m, deep + 1);
                between(ink, v, m, b, deep + 1);
                return;
            }
        }
        for (int p = a[0] + 1; p < b[0]; p++) v[p] = a[1] + p - a[0];
    }

    private static int[] numbers(List<String> rows, boolean front) {
        Set<Integer> l = new TreeSet<>();
        for (String r : rows) for (Matcher m = (front ? FRONT : ENDS).matcher(r); m.find(); ) {
            String s = m.group(1) != null ? m.group(1) : m.group(2);
            int x = front ? roman(s) : Integer.parseInt(s);
            if (x > 0) l.add(x);
        }
        int[] out = new int[l.size()];
        int k = 0;
        for (int x : l) out[k++] = x;
        return out;
    }

    private static int roman(String s) { for (int v = 1; v < 90; v++) if (roman(v).equals(s)) return v; return -1; }

    /** The first and the last rows of a page, each up to three: numbers of notes further in go up as well. */
    private static List<String> rows(PdfInk.Page p) {
        List<String> out = new ArrayList<>();
        List<PdfInk.Glyph> l = new ArrayList<>();
        for (PdfInk.Glyph g : p.glyphs) if (g.turn == 0 && !g.s.trim().isEmpty()) l.add(g);
        Collections.sort(l, new Comparator<PdfInk.Glyph>() { public int compare(PdfInk.Glyph a, PdfInk.Glyph b) { return Float.compare(a.y, b.y); } });
        for (int end = 0; end < 2; end++) {
            for (int n = 0, i = end == 0 ? 0 : l.size() - 1; n < 3 && i >= 0 && i < l.size(); n++) {
                PdfInk.Glyph a = l.get(i);
                if (end == 0 ? a.y > p.h * 0.2f : a.y < p.h * 0.8f) break;
                List<PdfInk.Glyph> row = new ArrayList<>();
                // a raised number belongs to the row it is in, and says nothing
                float big = a.size;
                for (int k = i; k >= 0 && k < l.size() && Math.abs(l.get(k).y - a.y) < big * 0.5f; k += end == 0 ? 1 : -1) { row.add(l.get(k)); big = Math.max(big, l.get(k).size); i = k; }
                i += end == 0 ? 1 : -1;
                for (Iterator<PdfInk.Glyph> q = row.iterator(); q.hasNext(); ) if (q.next().size < big * 0.8f) q.remove();
                Collections.sort(row, new Comparator<PdfInk.Glyph>() { public int compare(PdfInk.Glyph x, PdfInk.Glyph z) { return Float.compare(x.x0, z.x0); } });
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k < row.size(); k++) { if (k > 0 && row.get(k).x0 - row.get(k - 1).x1 > big * 0.2f) sb.append(' '); sb.append(row.get(k).s); }
                String s = sb.toString().trim().toLowerCase(Locale.ROOT);
                // a full line of text that begins or ends with a number is no header
                if (!s.isEmpty() && s.length() < 90) out.add(s);
            }
        }
        return out;
    }
}
