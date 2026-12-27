package com.ev.folio;

import java.io.*;
import java.util.*;
import java.util.regex.*;

/**
 * A PDF's words as text that flows: paragraphs, headings, lists and notes, so that they can be read in any letter size. A PDF
 * only says where each letter is printed, so all of that is worked out from the places, sizes and fonts. What doesn't
 * come out as plain sentences (tables, formulas, drawings) stays a picture of that part of the page: exactly as printed
 * is better than nearly right. Every line remembers where it was, so places and highlights are the same in both views.
 */
final class PdfFlow {
    /** Raised when the text comes out differently: what was kept is then made again. */
    static final int VERSION = 2;

    interface Progress { /** 0 to 1; false stops the work. */ boolean at(float f); }
    static final class Stopped extends IOException { Stopped() { super("stopped"); } }

    /** A line of the PDF in a section's text: from which letter, how many, and where each of them stands on the page (one more place than letters). */
    static final class Piece { int off, page; float y0, y1; float[] xs; int len() { return xs.length - 1; } }
    static final class Section { String html; int length; final List<Piece> pieces = new ArrayList<>(); }
    static final class Toc { String title, frag; int depth, sec; }

    final List<Section> sections = new ArrayList<>();
    final List<Toc> toc = new ArrayList<>();
    float[] w, h;
    /** Where each page begins: the section and the letter in it. */
    int[] pageSec, pageOff;
    /** The numbers printed on the pages, where they aren't simply 1, 2, 3; null for a page without. */
    String[] labels;
    /** Pages with words, and pages that are only a picture. */
    int withWords, asPicture;
    /** Paragraphs start with a step in, as in a novel, rather than with a space above. */
    boolean indented;
    /** Paragraphs are set apart by space, so a line that merely ends early ends nothing. */
    private boolean spaced;

    /** There are words enough for it to be worth reading this way. */
    boolean worth() { return withWords > 0 && withWords * 2 >= asPicture; }

    // ---------------- the pieces of a page ----------------
    static final byte BOLD = 1, ITALIC = 2, SUP = 4, SUB = 8, MONO = 16;

    private static class Item { int page; float x0, y0, x1, y1, left, right; int sec = -1; boolean gone; List<String> ids; }

    private static final class Pic extends Item { boolean photo, table; float of; }

    private static final class Line extends Item {
        String text;
        float[] xs;
        byte[] style;
        float y, size;
        boolean bold, italic, mono, math, aside;
        /** A line of a contents page: a name, dots or a wide space, and a page number. */
        boolean entry;
        /** Whether it has more than one part with a wide space between: a row of a table, or an entry of a contents page. */
        int parts = 1;
        float[] starts;
    }

    /** Lines under each other that belong together: a column, or what stands between two pictures. */
    private static final class Region { /** The lines end under each other but don't begin so. */ boolean rightSet; int page; float left, right; final List<Item> items = new ArrayList<>(); }

    /** A row of letters without a wide space in it, or a picture. */
    private static final class Seg {
        float x0, y0, x1, y1, y, size;
        List<PdfInk.Glyph> g;
        Pic pic;
        int chars() { return g == null ? 0 : g.size(); }
    }

    private static final int P = 0, HEAD = 1, LIST = 2, CODE = 3, PIC = 4, NOTE = 5, LINES = 6;

    private static final class Block {
        int kind, level;
        final List<Item> lines = new ArrayList<>();
        float left, right, size;
        boolean stepIn, center, inset;
        String note;
        Line last() { Item i = lines.get(lines.size() - 1); return i instanceof Line ? (Line) i : null; }
        Line first() { return lines.get(0) instanceof Line ? (Line) lines.get(0) : null; }
        String text() { StringBuilder sb = new StringBuilder(); for (Item i : lines) if (i instanceof Line) { if (sb.length() > 0) sb.append(' '); sb.append(((Line) i).text); } return sb.toString(); }
    }

    private final PdfInk ink;
    private final List<List<Region>> pages = new ArrayList<>();
    private float body = 10, lead = 1.2f;
    /** How far down the short line above a page's notes is; 0 for none. */
    private float[] above;
    private boolean cuts;
    private final Map<String, Integer> words = new HashMap<>();

    private PdfFlow(PdfInk ink) { this.ink = ink; }

    static PdfFlow make(PdfInk ink, Progress p) throws IOException {
        PdfFlow f = new PdfFlow(ink);
        f.all(p);
        return f;
    }

    private void all(Progress p) throws IOException {
        int n = ink.pages();
        w = new float[n]; h = new float[n];
        pageSec = new int[n]; pageOff = new int[n];
        labels = new String[n];
        above = new float[n];
        for (int i = 0; i < n; i++) {
            if (p != null && !p.at(0.9f * i / n)) throw new Stopped();
            PdfInk.Page g = ink.page(i);
            w[i] = g.w; h[i] = g.h;
            pages.add(split(g, i));
        }
        typed();
        measure();
        margins();
        List<Block> blocks = blocks();
        headings(blocks);
        contents(blocks);
        cut(blocks);
        if (p != null && !p.at(0.95f)) throw new Stopped();
        write(blocks);
        pages.clear();
        PdfNumbers k = PdfNumbers.of(ink);
        labels = k.printed != null ? k.printed : new String[n];
    }

    // ---------------- 1. a page into columns and lines ----------------
    private List<Region> split(PdfInk.Page p, int page) {
        List<PdfInk.Glyph> up = new ArrayList<>();
        int lost = 0, turned = 0, seen = 0, ghost = 0, odd = 0;
        for (PdfInk.Glyph g : p.glyphs) {
            if (g.turn != 0) { turned++; continue; }
            up.add(g);
            if (g.s.indexOf(PdfFont.LOST) >= 0) lost++;
            if (g.s.length() == 1 && g.s.charAt(0) > 0xa0 && g.s.charAt(0) < 0x100) odd++;
            if (g.ghost) ghost++; else seen++;
        }
        // words laid over a scan by a reading machine aren't seen on the page, but they are its words
        if (ghost > seen * 3) { for (Iterator<PdfInk.Glyph> i = up.iterator(); i.hasNext(); ) if (!i.next().ghost) i.remove(); }
        else if (ghost > 0) for (Iterator<PdfInk.Glyph> i = up.iterator(); i.hasNext(); ) if (i.next().ghost) i.remove();
        twice(up);
        bullets(p, up);
        List<Region> out = new ArrayList<>();
        List<Pic> pics = drawings(p, up, page, ghost > seen * 3);
        float art = 0;
        for (Pic q : pics) art += (q.x1 - q.x0) * (q.y1 - q.y0) / Math.max(1, p.w * p.h);
        boolean cover = art > 0.45f && up.size() < 260 || art > 0.8f && up.size() < 700;
        if (up.isEmpty() && turned == 0 && pics.isEmpty()) return out;
        if (odd > up.size() * 0.4f) lost = up.size();        // Chinese, say, in a font that only pretends to be Latin
        if (cover || lost > up.size() * 0.12f || turned > up.size() || up.isEmpty()) {
            asPicture++;
            Region r = new Region();
            r.page = page; r.right = p.w;
            Pic all = new Pic();
            all.page = page; all.x1 = p.w; all.y1 = p.h; all.photo = art > 0.3f; all.of = 1;
            r.items.add(all);
            out.add(r);
            return out;
        }
        withWords++;
        for (PdfInk.Shape s : p.shapes) if (!s.image && s.h() < 2.5f && s.w() > 40 && s.w() < p.w * 0.45f && s.y0 > p.h * 0.3f && s.y0 > above[page]) {
            boolean clear = true;
            for (PdfInk.Glyph g : up) if (g.y > s.y0 - 1 && g.y - g.size * 0.6f < s.y0 && g.x0 < s.x1 && g.x1 > s.x0 || g.y <= s.y0 && s.y0 - g.y < g.size * 0.35f && g.x0 < s.x1 && g.x1 > s.x0) { clear = false; break; }
            if (clear) above[page] = s.y0;
        }
        List<Seg> segs = segments(up);
        rules(p, segs, pics, page);
        for (Pic q : pics) {
            // the words in a drawing are part of it
            for (Iterator<Seg> i = segs.iterator(); i.hasNext(); ) {
                Seg s = i.next();
                float cx = (s.x0 + s.x1) / 2, cy = (s.y0 + s.y1) / 2;
                if (s.pic == null && cx > q.x0 && cx < q.x1 && cy > q.y0 && cy < q.y1) { i.remove(); q.x0 = Math.min(q.x0, s.x0); q.x1 = Math.max(q.x1, s.x1); q.y0 = Math.min(q.y0, s.y0); q.y1 = Math.max(q.y1, s.y1); }
            }
        }
        for (Pic q : pics) { Seg s = new Seg(); s.pic = q; s.x0 = q.x0; s.x1 = q.x1; s.y0 = q.y0; s.y1 = q.y1; segs.add(s); }
        List<List<Seg>> parts = new ArrayList<>();
        order(segs, 0, parts, p);
        for (List<Seg> part : parts) {
            Region r = new Region();
            r.page = page;
            lines(part, r, page);
            if (r.items.isEmpty()) continue;
            r.left = 1e9f; r.right = -1e9f;
            for (Item i : r.items) { r.left = Math.min(r.left, i.x0); r.right = Math.max(r.right, i.x1); }
            out.add(r);
        }
        return out;
    }

    /** A title with a shadow is printed twice, a little apart: once is enough. */
    private static void twice(List<PdfInk.Glyph> up) {
        Map<String, List<PdfInk.Glyph>> seen = new HashMap<>();
        for (int i = 0; i < up.size(); ) {
            int e = i + 1;
            StringBuilder sb = new StringBuilder(up.get(i).s);
            while (e < up.size() && Math.abs(up.get(e).y - up.get(i).y) < 0.5f && up.get(e).size == up.get(i).size && up.get(e).x0 >= up.get(e - 1).x0) sb.append(up.get(e++).s);
            if (e - i >= 3) {
                PdfInk.Glyph a = up.get(i);
                List<PdfInk.Glyph> l = seen.get(sb.toString());
                boolean again = false;
                if (l != null) for (PdfInk.Glyph b : l) again |= Math.abs(b.x0 - a.x0) < a.size * 0.6f && Math.abs(b.y - a.y) < a.size * 0.6f && Math.abs(b.size - a.size) < a.size * 0.1f;
                if (again) { up.subList(i, e).clear(); continue; }
                if (l == null) seen.put(sb.toString(), l = new ArrayList<>());
                l.add(a);
            }
            i = e;
        }
    }

    /** The dots of a list are often drawn, not written: they become letters again. */
    private static void bullets(PdfInk.Page p, List<PdfInk.Glyph> up) {
        List<PdfInk.Shape> dots = new ArrayList<>();
        for (PdfInk.Shape s : p.shapes) if (!s.image && s.w() > 1.5f && s.w() < 9 && Math.abs(s.w() - s.h()) < 0.8f && s.parts <= 20) dots.add(s);
        if (dots.isEmpty() || dots.size() > 200) return;
        List<PdfInk.Glyph> add = new ArrayList<>();
        for (PdfInk.Shape s : dots) {
            PdfInk.Glyph near = null;
            boolean alone = true;
            float mid = (s.y0 + s.y1) / 2;
            for (PdfInk.Glyph g : up) {
                if (mid > g.y || mid < g.y - g.size * 0.6f) continue;
                if (g.x1 < s.x0 && g.x1 > s.x0 - g.size * 3) alone = false;
                if (g.x0 > s.x1 - 0.5f && g.x0 - s.x1 < g.size * 2.6f && s.w() < g.size * 0.62f && s.w() > g.size * 0.14f && (near == null || g.x0 < near.x0)) near = g;
            }
            if (near == null || !alone) continue;
            PdfInk.Glyph b = new PdfInk.Glyph();
            b.s = s.stroke ? "\u25e6" : "\u2022"; b.x0 = s.x0; b.x1 = s.x1; b.y = near.y; b.size = near.size; b.font = near.font;
            near.space = true;
            add.add(b);
            p.shapes.remove(s);
        }
        up.addAll(add);
    }

    /** Pictures, and drawings made of lines and curves, as the boxes they fill. */
    private List<Pic> drawings(PdfInk.Page p, List<PdfInk.Glyph> text, int page, boolean scan) {
        List<Pic> out = new ArrayList<>();
        int cell = 6, cw = (int) (p.w / cell) + 2, ch = (int) (p.h / cell) + 2;
        if (cw < 3 || ch < 3 || (long) cw * ch > 4000000) return out;
        int[] grid = new int[cw * ch];
        List<PdfInk.Shape> plain = new ArrayList<>(), art = new ArrayList<>();
        for (PdfInk.Shape s : p.shapes) {
            boolean page80 = s.w() * s.h() > p.w * p.h * 0.8f;
            if (page80 && (text.size() > 150 || !s.image)) continue;                 // the paper itself
            if (scan && s.image) continue;                                           // the scan the words were read from
            if (s.w() < 2.5f || s.h() < 2.5f || !s.image && s.curves == 0 && s.parts <= 4) { plain.add(s); continue; }
            art.add(s);
            int x1 = Math.min(cw - 1, (int) (s.x1 / cell)), y1 = Math.min(ch - 1, (int) (s.y1 / cell));
            for (int y = Math.max(0, (int) (s.y0 / cell)); y <= y1; y++) for (int x = Math.max(0, (int) (s.x0 / cell)); x <= x1; x++) grid[y * cw + x] = -1;
        }
        // what touches is one drawing
        int n = 0;
        int[] stack = new int[cw * ch];
        for (int at = 0; at < grid.length; at++) {
            if (grid[at] != -1) continue;
            n++;
            int top = 0;
            stack[top++] = at; grid[at] = n;
            while (top > 0) {
                int c = stack[--top], x = c % cw, y = c / cw;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int u = x + dx, v = y + dy;
                    if (u >= 0 && v >= 0 && u < cw && v < ch && grid[v * cw + u] == -1) { grid[v * cw + u] = n; stack[top++] = v * cw + u; }
                }
            }
        }
        if (n == 0) return out;
        float[][] box = new float[n][];
        int[] count = new int[n], images = new int[n];
        for (PdfInk.Shape s : art) {
            int k = grid[Math.min(ch - 1, Math.max(0, (int) (s.y0 / cell))) * cw + Math.min(cw - 1, Math.max(0, (int) (s.x0 / cell)))] - 1;
            if (k < 0) continue;
            if (box[k] == null) box[k] = new float[]{s.x0, s.y0, s.x1, s.y1};
            else { box[k][0] = Math.min(box[k][0], s.x0); box[k][1] = Math.min(box[k][1], s.y0); box[k][2] = Math.max(box[k][2], s.x1); box[k][3] = Math.max(box[k][3], s.y1); }
            count[k]++;
            if (s.image) images[k]++;
        }
        // the lines and boxes that touch a drawing are part of it (the axes of a chart), also from one to the next
        for (int k = 0; k < n; k++) {
            if (box[k] == null || box[k][2] - box[k][0] < 20 && box[k][3] - box[k][1] < 20) { box[k] = null; continue; }
            if (images[k] > 0 && count[k] == images[k]) continue;
            for (int pass = 0; pass < 3; pass++) for (PdfInk.Shape s : plain)
                if (s.x1 >= box[k][0] - 2 && s.x0 <= box[k][2] + 2 && s.y1 >= box[k][1] - 2 && s.y0 <= box[k][3] + 2 && s.w() < p.w * 0.9f) { box[k][0] = Math.min(box[k][0], s.x0); box[k][1] = Math.min(box[k][1], s.y0); box[k][2] = Math.max(box[k][2], s.x1); box[k][3] = Math.max(box[k][3], s.y1); }
        }
        for (boolean again = true; again; ) {
            again = false;
            for (int a = 0; a < n; a++) for (int b = a + 1; b < n; b++) {
                if (box[a] == null || box[b] == null || box[a][0] > box[b][2] + 4 || box[b][0] > box[a][2] + 4 || box[a][1] > box[b][3] + 4 || box[b][1] > box[a][3] + 4) continue;
                box[a] = new float[]{Math.min(box[a][0], box[b][0]), Math.min(box[a][1], box[b][1]), Math.max(box[a][2], box[b][2]), Math.max(box[a][3], box[b][3])};
                count[a] += count[b]; images[a] += images[b];
                box[b] = null;
                again = true;
            }
        }
        for (int k = 0; k < n; k++) {
            float[] b = box[k];
            if (b == null) continue;
            int in = 0;
            float letters = 0;
            for (PdfInk.Glyph g : text) { float cx = (g.x0 + g.x1) / 2, cy = g.y - g.size * 0.3f; if (cx > b[0] && cx < b[2] && cy > b[1] && cy < b[3]) { in++; letters += g.size * g.size * 0.6f; } }
            float full = letters / Math.max(1, (b[2] - b[0]) * (b[3] - b[1]));
            // a frame around paragraphs, or a picture they are printed on, is no picture itself
            if (in > 80 && full > 0.22f && count[k] < 12 || in > 500 && full > 0.15f) continue;
            // an ornament between two parts, or a line drawn as a curve
            if (images[k] == 0 && (b[3] - b[1] < 9 || b[2] - b[0] < 9)) continue;
            Pic q = new Pic();
            q.page = page; q.x0 = Math.max(0, b[0] - 1); q.y0 = Math.max(0, b[1] - 1); q.x1 = Math.min(p.w, b[2] + 1); q.y1 = Math.min(p.h, b[3] + 1);
            q.photo = images[k] > 0;
            out.add(q);
        }
        return out;
    }

    /** Tables that have lines: a grid, or a few level lines of one width with rows of several parts between them. */
    private void rules(PdfInk.Page p, List<Seg> segs, List<Pic> pics, int page) {
        List<PdfInk.Shape> level = new ArrayList<>(), up = new ArrayList<>();
        for (PdfInk.Shape s : p.shapes) {
            if (s.image || s.curves > 0) continue;
            if (s.h() < 2.5f && s.w() > 14) level.add(s);
            else if (s.w() < 2.5f && s.h() > 6) up.add(s);
            else if (s.w() > 14 && s.h() >= 2.5f && s.w() * s.h() < p.w * p.h * 0.6f) { level.add(s); if (s.stroke) up.add(s); }
            if (level.size() > 4000 || up.size() > 4000) return;
        }
        // the lines that touch or stand under each other with the same ends
        Collections.sort(level, new Comparator<PdfInk.Shape>() { public int compare(PdfInk.Shape a, PdfInk.Shape b) { return Float.compare(a.y0, b.y0); } });
        List<float[]> boxes = new ArrayList<>();     // x0, y0, x1, y1, lines, uprights, where the last line was
        for (PdfInk.Shape s : level) {
            float[] in = null;
            for (float[] b : boxes) {
                boolean same = Math.abs(b[0] - s.x0) < 6 && Math.abs(b[2] - s.x1) < 6, inside = s.x0 >= b[0] - 3 && s.x1 <= b[2] + 3;
                boolean touch = s.x0 <= b[2] + 3 && s.x1 >= b[0] - 3 && s.y0 <= b[3] + 3;
                if (touch || inside && s.y0 - b[3] < 60 || same && s.y0 - b[3] < 420) { in = b; break; }
            }
            if (in == null) boxes.add(new float[]{s.x0, s.y0, s.x1, s.y1, 1, 0});
            else {
                if (s.y0 - in[3] > 2 || s.w() > (in[2] - in[0]) * 0.8f) in[4]++;
                in[0] = Math.min(in[0], s.x0); in[2] = Math.max(in[2], s.x1); in[3] = Math.max(in[3], s.y1);
            }
        }
        for (PdfInk.Shape s : up) for (float[] b : boxes) if (s.x0 >= b[0] - 3 && s.x1 <= b[2] + 3 && s.y0 <= b[3] + 3 && s.y1 >= b[1] - 3) { b[5]++; b[1] = Math.min(b[1], s.y0); b[3] = Math.max(b[3], s.y1); break; }
        for (float[] b : boxes) {
            if (b[4] < 2 || b[3] - b[1] < 12 || b[2] - b[0] < 50) continue;
            List<Seg> in = new ArrayList<>();
            for (Seg s : segs) if ((s.x0 + s.x1) / 2 > b[0] - 2 && (s.x0 + s.x1) / 2 < b[2] + 2 && (s.y0 + s.y1) / 2 > b[1] && (s.y0 + s.y1) / 2 < b[3]) in.add(s);
            if (in.isEmpty()) continue;
            int rows = 0, several = 0;
            for (List<Seg> r : rows(in)) { rows++; if (r.size() > 1) several++; }
            float longest = 0;
            for (Seg s : in) longest = Math.max(longest, s.x1 - s.x0);
            // two columns of a page between two lines are no table
            boolean prose = rows > 14 && several > rows * 0.6f && longest > 150 && b[5] == 0 && b[4] < 4;
            if (several < 2 || several < rows * 0.34f && b[5] < 3 || prose) continue;
            Pic q = new Pic();
            q.page = page; q.table = true;
            q.x0 = b[0] - 2; q.y0 = b[1] - 2; q.x1 = b[2] + 2; q.y1 = b[3] + 2;
            for (Seg s : in) { q.x0 = Math.min(q.x0, s.x0 - 1); q.x1 = Math.max(q.x1, s.x1 + 1); q.y0 = Math.min(q.y0, s.y0); q.y1 = Math.max(q.y1, s.y1); }
            q.x0 = Math.max(0, q.x0); q.y0 = Math.max(0, q.y0); q.x1 = Math.min(p.w, q.x1); q.y1 = Math.min(p.h, q.y1);
            segs.removeAll(in);
            boolean covered = false;
            for (Iterator<Pic> i = pics.iterator(); i.hasNext(); ) {
                Pic o = i.next();
                if (o.x0 > q.x1 || o.x1 < q.x0 || o.y0 > q.y1 || o.y1 < q.y0) continue;
                q.x0 = Math.min(q.x0, o.x0); q.x1 = Math.max(q.x1, o.x1); q.y0 = Math.min(q.y0, o.y0); q.y1 = Math.max(q.y1, o.y1);
                q.photo |= o.photo;
                i.remove();
            }
            if (!covered) pics.add(q);
        }
    }

    /** Letters into rows without a wide space. */
    private static List<Seg> segments(List<PdfInk.Glyph> all) {
        List<PdfInk.Glyph> g = new ArrayList<>(all);
        Collections.sort(g, new Comparator<PdfInk.Glyph>() { public int compare(PdfInk.Glyph a, PdfInk.Glyph b) { return Float.compare(a.y, b.y); } });
        List<Seg> out = new ArrayList<>();
        for (int i = 0; i < g.size(); ) {
            int k = i + 1;
            while (k < g.size() && g.get(k).y - g.get(k - 1).y < 0.6f && g.get(k).y - g.get(i).y < Math.max(1, g.get(i).size * 0.15f)) k++;
            List<PdfInk.Glyph> row = new ArrayList<>(g.subList(i, k));
            Collections.sort(row, ACROSS);
            Seg s = null;
            for (PdfInk.Glyph c : row) {
                float gap = s == null ? 0 : c.x0 - s.x1, em = s == null ? 0 : Math.max(c.size, s.size);
                if (s == null || gap > em * 0.95f || Math.max(c.size, s.size) > Math.min(c.size, s.size) * 1.9f && gap > em * 0.2f) {
                    s = new Seg();
                    s.g = new ArrayList<>();
                    s.x0 = c.x0; s.x1 = c.x1; s.y = c.y; s.size = c.size;
                    out.add(s);
                }
                s.g.add(c);
                s.x1 = Math.max(s.x1, c.x1);
                if (c.size > s.size) s.size = c.size;
            }
            i = k;
        }
        for (Seg s : out) { s.y0 = s.y - s.size * 0.74f; s.y1 = s.y + s.size * 0.21f; }
        return out;
    }

    private static final Comparator<PdfInk.Glyph> ACROSS = new Comparator<PdfInk.Glyph>() { public int compare(PdfInk.Glyph a, PdfInk.Glyph b) { return Float.compare(a.x0, b.x0); } };
    private static final Comparator<Seg> DOWN = new Comparator<Seg>() { public int compare(Seg a, Seg b) { return Float.compare(a.y0, b.y0); } };

    /** What stands on one line. */
    private static List<List<Seg>> rows(List<Seg> segs) {
        List<Seg> l = new ArrayList<>(segs);
        Collections.sort(l, new Comparator<Seg>() { public int compare(Seg a, Seg b) { return Float.compare(a.y, b.y); } });
        List<List<Seg>> out = new ArrayList<>();
        // the large letters make the rows, then the small ones (raised numbers) join them
        List<Seg> small = new ArrayList<>();
        float usual = usual(l);
        for (Seg s : l) {
            if (s.size < usual * 0.8f) { small.add(s); continue; }
            List<Seg> r = out.isEmpty() ? null : out.get(out.size() - 1);
            if (r != null && s.y - r.get(0).y < Math.min(s.size, r.get(0).size) * 0.4f) r.add(s);
            else { r = new ArrayList<>(); r.add(s); out.add(r); }
        }
        // a few raised letters may be as large as other text here, but not as the line they stand on
        for (Iterator<List<Seg>> i = out.iterator(); i.hasNext(); ) {
            List<Seg> r = i.next();
            boolean all = true;
            for (Seg s : r) {
                boolean on = false;
                if (s.chars() <= 6) for (List<Seg> o : out) for (Seg b : o) on |= o != r && s.size < b.size * 0.86f && b.chars() > 1 && s.y > b.y - b.size * 0.62f && s.y < b.y + b.size * 0.35f && s.x0 < b.x1 + b.size * 0.5f && s.x1 > b.x0 - b.size * 0.5f;
                all &= on;
            }
            if (all) { small.addAll(r); i.remove(); }
        }
        int big = out.size();
        for (Seg s : small) {
            List<Seg> best = null;
            float near = 1e9f;
            for (int i = 0; i < out.size(); i++) {
                Seg b = out.get(i).get(0);
                boolean like = i >= big;
                float d = s.y - b.y;
                for (Seg o : out.get(i)) if (!like && s.x0 < o.x1 + o.size * 0.5f && s.x1 > o.x0 - o.size * 0.5f) b = o;
                if (like ? Math.abs(d) < s.size * 0.4f : d < b.size * 0.35f && d > -b.size * 0.62f && besides(out.get(i), s)) if (Math.abs(d) < near) { near = Math.abs(d); best = out.get(i); }
            }
            if (best == null) { best = new ArrayList<>(); out.add(best); }
            best.add(s);
        }
        for (List<Seg> r : out) Collections.sort(r, new Comparator<Seg>() { public int compare(Seg a, Seg b) { return Float.compare(a.x0, b.x0); } });
        Collections.sort(out, new Comparator<List<Seg>>() { public int compare(List<Seg> a, List<Seg> b) { return Float.compare(main(a).y, main(b).y); } });
        return out;
    }

    /** Close to something on that row: a raised number follows its word, a small caption beside a line doesn't. */
    private static boolean besides(List<Seg> row, Seg s) {
        for (Seg r : row) if (s.x0 < r.x1 + r.size * 0.8f && s.x1 > r.x0 - r.size * 0.8f) return true;
        return false;
    }

    private static Seg main(List<Seg> row) { Seg b = row.get(0); for (Seg s : row) if (s.chars() * s.size > b.chars() * b.size) b = s; return b; }

    private static float usual(List<Seg> l) {
        Map<Integer, Integer> n = new HashMap<>();
        int best = 0, of = 0;
        for (Seg s : l) { int k = Math.round(s.size * 2), c = s.chars() + (n.containsKey(k) ? n.get(k) : 0); n.put(k, c); if (c > of) { of = c; best = k; } }
        return best / 2f;
    }

    /**
     * Cuts a page into parts in the order they are read. Rows that leave the same strip free are columns; a row that crosses
     * it (a title, a wide picture) ends them.
     */
    private void order(List<Seg> in, int depth, List<List<Seg>> out, PdfInk.Page p) {
        if (in.isEmpty()) return;
        if (depth > 6 || in.size() < 2) { out.add(in); return; }
        List<Seg> l = new ArrayList<>(in);
        Collections.sort(l, DOWN);
        List<List<Seg>> bands = new ArrayList<>();
        float end = -1e9f;
        for (Seg s : l) {
            if (s.y0 > end - 0.5f || bands.isEmpty()) bands.add(new ArrayList<Seg>());
            bands.get(bands.size() - 1).add(s);
            end = Math.max(end, s.y1);
        }
        float free = Math.max(7, usual(l) * 0.95f);
        List<Seg> part = new ArrayList<>();
        List<float[]> taken = new ArrayList<>();
        List<List<Seg>> partBands = new ArrayList<>();
        boolean cols = false;
        List<List<Seg>> done = new ArrayList<>();
        List<Boolean> doneCols = new ArrayList<>();
        for (List<Seg> b : bands) {
            List<float[]> t = new ArrayList<>(taken);
            for (Seg s : b) t = with(t, s.x0, s.x1);
            boolean both = gaps(t, free).size() > 0, alone = gaps(with(new ArrayList<float[]>(), b), free).size() > 0;
            if (!part.isEmpty() && !both && (cols || alone)) {
                List<Seg> next = new ArrayList<>();
                t = with(new ArrayList<float[]>(), b);
                both = alone;
                // lines above that stand in one of the columns belong to it: the other begins lower, with a heading, say
                boolean loose = !cols || columns(part, free, p) == null;
                while (loose && partBands.size() > 0) {
                    List<Seg> up = partBands.get(partBands.size() - 1);
                    List<float[]> u = t;
                    for (Seg s : up) u = with(u, s.x0, s.x1);
                    if (gaps(u, free).size() == 0) break;
                    t = u;
                    next.addAll(0, up);
                    partBands.remove(partBands.size() - 1);
                }
                if (!partBands.isEmpty()) { List<Seg> before = new ArrayList<>(); for (List<Seg> x : partBands) before.addAll(x); done.add(before); doneCols.add(cols && !loose); }
                partBands.clear();
                if (!next.isEmpty()) partBands.add(next);
                part = next;
            }
            partBands.add(b);
            part.addAll(b);
            taken = t;
            cols = both;
        }
        done.add(part); doneCols.add(cols);
        List<Seg> run = new ArrayList<>();
        for (int i = 0; i < done.size(); i++) {
            List<List<Seg>> c = doneCols.get(i) ? columns(done.get(i), free, p) : null;
            if (c == null) { run.addAll(done.get(i)); continue; }
            if (!run.isEmpty()) { out.add(run); run = new ArrayList<>(); }
            for (List<Seg> x : c) order(x, depth + 1, out, p);
        }
        if (!run.isEmpty()) out.add(run);
    }

    private static List<float[]> with(List<float[]> t, List<Seg> l) { for (Seg s : l) t = with(t, s.x0, s.x1); return t; }

    /** Adds a stretch to a list of stretches that don't touch. */
    private static List<float[]> with(List<float[]> t, float a, float b) {
        List<float[]> r = new ArrayList<>(t.size() + 1);
        boolean put = false;
        for (float[] x : t) {
            if (x[1] < a) r.add(x);
            else if (x[0] > b) { if (!put) { r.add(new float[]{a, b}); put = true; } r.add(x); }
            else { a = Math.min(a, x[0]); b = Math.max(b, x[1]); }
        }
        if (!put) r.add(new float[]{a, b});
        return r;
    }

    private static List<float[]> gaps(List<float[]> t, float least) {
        List<float[]> r = new ArrayList<>();
        for (int i = 1; i < t.size(); i++) if (t.get(i)[0] - t.get(i - 1)[1] >= least) r.add(new float[]{t.get(i - 1)[1], t.get(i)[0]});
        return r;
    }

    /** The columns of a part, or null when what stands side by side isn't running text (a table, a list with its numbers). */
    private List<List<Seg>> columns(List<Seg> in, float free, PdfInk.Page p) {
        List<float[]> t = with(new ArrayList<float[]>(), in);
        float x0 = t.get(0)[0], x1 = t.get(t.size() - 1)[1];
        List<float[]> cuts = new ArrayList<>();
        for (float[] g : gaps(t, free)) cuts.add(g);
        while (!cuts.isEmpty()) {
            List<List<Seg>> parts = new ArrayList<>();
            for (int i = 0; i <= cuts.size(); i++) parts.add(new ArrayList<Seg>());
            for (Seg s : in) { int k = 0; while (k < cuts.size() && s.x0 >= cuts.get(k)[1] - 0.1f) k++; parts.get(k).add(s); }
            int weak = -1;
            for (int i = 0; i < parts.size() && weak < 0; i++) if (!running(parts.get(i), x1 - x0, p)) weak = i;
            if (weak < 0) return level(parts) ? null : parts;
            // the narrow one belongs to a neighbour: its side with the smaller gap goes
            if (cuts.size() == 1) return null;
            int drop = weak == 0 ? 0 : weak == cuts.size() ? weak - 1 : cuts.get(weak - 1)[1] - cuts.get(weak - 1)[0] < cuts.get(weak)[1] - cuts.get(weak)[0] ? weak - 1 : weak;
            cuts.remove(drop);
        }
        return null;
    }

    /** Does this look like a column of sentences (or hold a picture)? */
    private static boolean running(List<Seg> l, float whole, PdfInk.Page p) {
        float a = 1e9f, b = -1e9f, sum = 0;
        int chars = 0;
        boolean pic = false;
        List<Seg> text = new ArrayList<>();
        for (Seg s : l) { a = Math.min(a, s.x0); b = Math.max(b, s.x1); if (s.pic != null) pic |= s.x1 - s.x0 > 40; else text.add(s); chars += s.chars(); }
        if (pic) return true;
        List<List<Seg>> rows = rows(text);
        for (List<Seg> r : rows) for (Seg s : r) sum += s.x1 - s.x0;
        float wide = b - a;
        return rows.size() >= 3 && wide > p.w * 0.13f && chars / (float) rows.size() >= 11 && sum / rows.size() > wide * 0.5f;
    }

    /** Parts whose rows begin at the same heights again and again, with space between: the cells of a table. */
    private static boolean level(List<List<Seg>> parts) {
        List<List<Float>> starts = new ArrayList<>();
        for (List<Seg> l : parts) {
            List<Float> s = new ArrayList<>();
            float was = -1e9f, size = usual(l);
            int n = 0;
            for (List<Seg> r : rows(l)) { Seg m = main(r); if (m.pic != null) return false; if (m.y - was > size * 1.65f) s.add(m.y); was = m.y; n++; }
            if (s.size() < 3 || n > s.size() * 5) return false;
            starts.add(s);
        }
        int same = 0, of = 0;
        for (int i = 1; i < starts.size(); i++) for (float y : starts.get(i)) { of++; for (float v : starts.get(0)) if (Math.abs(v - y) < 2.5f) { same++; break; } }
        return same >= 3 && same > of * 0.7f;
    }

    static final Pattern LABEL = Pattern.compile("(?:[\u2022\u2023\u25aa\u25e6\u25cf\u25a0\u25a1\u25c6\u2756\u27a2\u2713\u2751\u25fb\u2013\u2014*\u00b7\u25cb-]|\\(?[0-9]{1,3}(?:\\.[0-9]{1,3}){0,4}[.)]?|\\(?[a-zA-Z][.)]|\\(?[ivxIVX]{1,5}[.)]|\\[[0-9A-Za-z+]{1,8}\\])");
    static final Pattern BULLET = Pattern.compile("^(?:[\u2022\u2023\u25aa\u25e6\u25cf\u25a0\u25a1\u25c6\u2756\u27a2\u2713\u2751\u25fb\u2013\u2014*\u00b7\u25cb-]|\\(?[0-9]{1,3}[.)]|\\(?[a-zA-Z][.)]|\\(?[ivx]{1,5}[.)]|\\[[0-9A-Za-z+]{1,8}\\]) (?=\\S)");

    /** Rows of a part into lines; rows that are a table without lines, and formulas, into pictures. */
    private void lines(List<Seg> in, Region r, int page) {
        List<Seg> text = new ArrayList<>();
        List<Item> out = new ArrayList<>();
        for (Seg s : in) if (s.pic != null) out.add(s.pic); else text.add(s);
        dropCap(text);
        List<List<Seg>> rows = rows(text);
        float left = 1e9f, right = -1e9f;
        for (Seg s : text) { left = Math.min(left, s.x0); right = Math.max(right, s.x1); }
        List<Line> made = new ArrayList<>();
        for (List<Seg> row : rows) {
            List<PdfInk.Glyph> g = new ArrayList<>();
            for (Seg s : row) g.addAll(s.g);
            Line n = line(g, page);
            if (n == null) continue;
            // how many parts it has once numbers in front, page numbers behind and stretched lines are left out
            List<float[]> cells = new ArrayList<>();
            for (Seg s : row) cells = with(cells, s.x0 - s.size * 0.05f, s.x1 + s.size * 0.05f);
            for (int i = cells.size() - 1; i > 0; i--) {
                float gap = cells.get(i)[0] - cells.get(i - 1)[1];
                if (gap < n.size * 1.0f || gap < n.size * 1.7f && n.x1 > right - n.size * 0.5f && n.x0 < left + n.size * 2) { cells.get(i - 1)[1] = cells.get(i)[1]; cells.remove(i); }
            }
            n.parts = cells.size();
            if (n.parts > 1) {
                String first = part(n, cells.get(0)), last = part(n, cells.get(cells.size() - 1));
                if (LABEL.matcher(first).matches()) n.parts--;
                if (n.parts == 2 && (last.matches("[0-9]{1,4}|[ivxlc]{1,7}") && n.text.matches(".*[A-Za-z]{3}.*")) || n.text.contains(". . . .") || n.text.contains(".....")) n.parts = 1;
            }
            if (n.text.contains(" \u2026 ") || cells.size() > 1 && n.text.matches(".*\\p{L}{3}.* ([0-9]{1,4}|[ivxlc]{1,7})") && part(n, cells.get(cells.size() - 1)).matches("[0-9]{1,4}|[ivxlc]{1,7}")) { n.entry = true; n.parts = 1; }
            if (n.mono) n.parts = 1;
            n.starts = new float[cells.size() * 2];
            for (int i = 0; i < cells.size(); i++) { n.starts[2 * i] = cells.get(i)[0]; n.starts[2 * i + 1] = cells.get(i)[1]; }
            made.add(n);
        }
        // three rows or more with their parts under each other
        for (int i = 0; i < made.size(); ) {
            int k = i, rowsOf = 0, one = 0, last = i;
            while (k < made.size()) {
                Line n = made.get(k);
                if (k > i && n.y - made.get(k - 1).y > n.size * 3.2f) break;
                if (n.parts > 1) { rowsOf++; one = 0; last = k; }
                else if (rowsOf == 0 || ++one > 2 || n.x1 - n.x0 > (right - left) * 0.75f) break;
                k++;
            }
            if (rowsOf >= 3 && under(made.subList(i, last + 1))) {
                out.add(picture(made.subList(i, last + 1), page, true));
                i = last + 1;
                continue;
            }
            Line n = made.get(i);
            if (n.math) {
                // a formula: with the rows above and below that reach into it (limits, fractions)
                int a = i, b = i + 1;
                while (b < made.size() && (made.get(b).math || small(made.get(b), n)) && made.get(b).y0 < made.get(b - 1).y1 + n.size * 0.45f) b++;
                Item was = out.isEmpty() ? null : out.get(out.size() - 1);
                List<Line> f = new ArrayList<>(made.subList(a, b));
                while (was instanceof Line && small((Line) was, n) && ((Line) was).y1 > n.y0 - n.size * 0.3f) { f.add(0, (Line) was); out.remove(out.size() - 1); was = out.isEmpty() ? null : out.get(out.size() - 1); }
                out.add(picture(f, page, false));
                i = b;
                continue;
            }
            out.add(n);
            i++;
        }
        Collections.sort(out, new Comparator<Item>() { public int compare(Item a, Item b) { return Float.compare(a instanceof Pic && b instanceof Line ? a.y0 + 2 : a.y0, a instanceof Line && b instanceof Pic ? b.y0 + 2 : b.y0); } });
        for (Item i : out) { if (i instanceof Pic) ((Pic) i).of = Math.min(1, (i.x1 - i.x0) / Math.max(1, Math.max(right, i.x1) - Math.min(left, i.x0))); r.items.add(i); }
    }

    private static boolean small(Line l, Line than) { return l.text.length() < 24 && (l.size < than.size * 0.85f || l.text.length() < 8) && !l.text.matches(".*[a-z]{4}.*"); }

    private static String part(Line n, float[] cell) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.text.length(); i++) if ((n.xs[i] + n.xs[i + 1]) / 2 >= cell[0] - 0.5f && (n.xs[i] + n.xs[i + 1]) / 2 <= cell[1] + 0.5f) sb.append(n.text.charAt(i));
        return sb.toString().trim();
    }

    /** Do the parts of these rows begin (or end) under each other? */
    private static boolean under(List<Line> l) {
        int same = 0, of = 0;
        for (Line a : l) {
            if (a.parts < 2) continue;
            for (int i = 2; i < a.starts.length; i += 2) {
                of++;
                int n = 0;
                for (Line b : l) if (b != a && b.parts > 1) for (int k = 2; k < b.starts.length; k += 2) if (Math.abs(b.starts[k] - a.starts[i]) < 2.5f || Math.abs(b.starts[k + 1] - a.starts[i + 1]) < 2.5f || Math.abs(b.starts[k] + b.starts[k + 1] - a.starts[i] - a.starts[i + 1]) < 5) { n++; break; }
                if (n > 0) same++;
            }
        }
        return of > 0 && same >= of * 0.6f;
    }

    private Pic picture(List<Line> l, int page, boolean table) {
        Pic q = new Pic();
        q.page = page; q.table = table;
        q.x0 = q.y0 = 1e9f; q.x1 = q.y1 = -1e9f;
        for (Line n : l) { q.x0 = Math.min(q.x0, n.x0 - 2); q.y0 = Math.min(q.y0, n.y0 - 1); q.x1 = Math.max(q.x1, n.x1 + 2); q.y1 = Math.max(q.y1, n.y1 + 1); }
        q.x0 = Math.max(0, q.x0); q.y0 = Math.max(0, q.y0); q.x1 = Math.min(w[page], q.x1); q.y1 = Math.min(h[page], q.y1);
        return q;
    }

    /** A large first letter over two or three lines goes with the first of them. */
    private static void dropCap(List<Seg> l) {
        float usual = usual(l);
        for (Seg s : l) {
            if (s.chars() > 2 || s.size < usual * 1.7f || !Character.isLetter(s.g.get(0).s.charAt(0))) continue;
            Seg top = null;
            int beside = 0;
            for (Seg o : l) if (o != s && o.size < s.size * 0.7f && o.x0 > s.x0 && o.x0 < s.x1 + usual * 2.5f && o.y > s.y - s.size * 0.8f && o.y < s.y + usual * 0.4f) { beside++; if (top == null || o.y < top.y) top = o; }
            if (top == null || beside < 2) continue;
            PdfInk.Glyph c = s.g.get(0);
            s.y = top.y; s.size = top.size; s.y0 = top.y0; s.y1 = top.y1;
            for (PdfInk.Glyph g : s.g) { g.y = top.y; g.size = top.size; }
            if (!top.g.isEmpty()) { PdfInk.Glyph n = top.g.get(0); n.space = c.s.matches("[AIO]") && n.s.matches("[a-z]") && n.x0 - s.x1 > usual * 0.45f; c.x1 = Math.min(Math.max(c.x1, n.x0 - (n.space ? usual * 0.2f : 0)), n.x0); }
        }
    }

    private static final String ACCENTS = "\u00b4\u0060\u02c6\u02dc\u00a8\u02c7\u02d8\u02d9\u02da\u00b8\u02db\u02dd\u00af", MARKS = "\u0301\u0300\u0302\u0303\u0308\u030c\u0306\u0307\u030a\u0327\u0328\u030b\u0304";

    /** Letters on one line into words. */
    private static Line line(List<PdfInk.Glyph> g, int page) {
        Collections.sort(g, ACROSS);
        // printed twice, a hair apart, to look bold
        for (int i = g.size() - 1; i > 0; i--) for (int k = i - 1; k >= 0 && k >= i - 3; k--) {
            PdfInk.Glyph a = g.get(k), b = g.get(i);
            if (a.s.equals(b.s) && Math.abs(a.x0 - b.x0) < a.size * 0.13f && Math.abs(a.y - b.y) < a.size * 0.12f && b.x1 - b.x0 > a.size * 0.15f) { a.space |= b.space; g.remove(i); break; }
        }
        if (g.isEmpty()) return null;
        // the size most of it has, and its height
        Map<Integer, Integer> sizes = new HashMap<>();
        int most = 0;
        float size = g.get(0).size, y = g.get(0).y;
        for (PdfInk.Glyph c : g) { int k = Math.round(c.size * 4), n = 1 + (sizes.containsKey(k) ? sizes.get(k) : 0); sizes.put(k, n); if (n > most) { most = n; size = c.size; y = c.y; } }
        Line n = new Line();
        n.page = page; n.size = size; n.y = y;
        // spaces: written ones, and gaps; letters set apart on purpose (T I T L E) stay one word
        float[] gaps = new float[g.size()];
        int far = 0, real = 0;
        List<Float> all = new ArrayList<>();
        for (int i = 1; i < g.size(); i++) { gaps[i] = (g.get(i).x0 - g.get(i - 1).x1) / Math.max(1, Math.min(g.get(i).size, g.get(i - 1).size)); all.add(gaps[i]); if (g.get(i).space) real++; if (gaps[i] > 0.1f) far++; }
        float enough = real > 0 ? 0.24f : 0.15f;
        boolean apart = all.size() >= 4 && far > all.size() * 0.75f;
        if (apart) { Collections.sort(all); enough = all.get(all.size() / 2) * 1.5f + 0.08f; }
        float narrow = real == 0 ? 0.09f : 0.13f;
        if (real > 1 && !apart) {
            // a space left out between two of the pieces a line is written in: the gap there is as wide as the line's other spaces
            List<Float> wide = new ArrayList<>(), close = new ArrayList<>();
            for (int i = 1; i < g.size(); i++) (g.get(i).space ? wide : close).add(gaps[i]);
            Collections.sort(wide); Collections.sort(close);
            if (close.size() > wide.size() && Math.abs(close.get(close.size() / 2)) < 0.03f && close.get(close.size() * 9 / 10) < 0.05f) {
                enough = Math.max(0.13f, Math.min(enough, wide.get(wide.size() / 2) * 0.8f));
                narrow = 0.1f;
            }
        }
        StringBuilder sb = new StringBuilder();
        float[] xs = new float[g.size() * 4 + 8];
        byte[] st = new byte[g.size() * 4 + 8];
        int bold = 0, italic = 0, mono = 0, math = 0, aside = 0, letters = 0;
        float x0 = 1e9f, x1 = -1e9f, y0 = 1e9f, y1 = -1e9f, end = 0;
        boolean big = false;
        for (int i = 0; i < g.size(); i++) {
            PdfInk.Glyph c = g.get(i);
            String s = c.s;
            if (s.length() == 1 && s.charAt(0) >= '\ufb00' && s.charAt(0) <= '\ufb06') s = new String[]{"ff", "fi", "fl", "ffi", "ffl", "st", "st"}[s.charAt(0) - '\ufb00'];
            if (s.equals("\u00a9") && i + 1 < g.size() && g.get(i + 1).s.matches("[cC]") && g.get(i + 1).x0 < c.x1 - 1) { g.remove(i + 1); gaps = Arrays.copyOf(gaps, gaps.length); System.arraycopy(gaps, i + 2, gaps, i + 1, gaps.length - i - 2); }
            if (s.length() == 1 && ACCENTS.indexOf(s.charAt(0)) >= 0 && g.size() > 1) {
                // an accent printed over its letter
                int k = ACCENTS.indexOf(s.charAt(0));
                PdfInk.Glyph on = i + 1 < g.size() && g.get(i + 1).x0 < c.x1 - (c.x1 - c.x0) * 0.4f ? g.get(i + 1) : i > 0 && g.get(i - 1).x1 > c.x0 + (c.x1 - c.x0) * 0.5f ? g.get(i - 1) : null;
                if (on != null && on.s.length() == 1 && Character.isLetter(on.s.charAt(0))) {
                    String both = java.text.Normalizer.normalize((on.s.equals("\u0131") ? "i" : on.s) + MARKS.charAt(k), java.text.Normalizer.Form.NFC);
                    if (both.length() == 1) {
                        if (on == g.get(Math.min(i + 1, g.size() - 1))) { on.s = both; on.space |= c.space; if (i + 1 < g.size()) gaps[i + 1] = Math.max(0, gaps[i]); }
                        else if (sb.length() > 0) sb.setCharAt(sb.length() - 1, both.charAt(0));
                        continue;
                    }
                }
            }
            if (sb.length() + s.length() + 2 >= xs.length) { xs = Arrays.copyOf(xs, xs.length * 2 + s.length()); st = Arrays.copyOf(st, st.length * 2 + s.length()); }
            boolean space = sb.length() > 0 && (apart ? gaps[i] > enough : c.space && gaps[i] > -0.2f || gaps[i] > enough || gaps[i] > narrow && tight(sb, s));
            // where a word may be cut, inside a line: nothing to see there, and the page doesn't count it
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\u00ad') sb.setLength(sb.length() - 1);
            byte f = 0;
            if (c.font.bold) f |= BOLD;
            if (c.font.italic) f |= ITALIC;
            if (c.font.mono) f |= MONO;
            if (c.size < size * 0.86f && y - c.y > size * 0.14f) f |= SUP;
            else if (c.size < size * 0.86f && c.y - y > size * 0.07f) f |= SUB;
            if (space && sb.charAt(sb.length() - 1) != ' ') { xs[sb.length()] = end; st[sb.length()] = (byte) (f & st[sb.length() - 1]); sb.append(' '); }
            for (int k = 0; k < s.length(); k++) {
                char u = s.charAt(k);
                if (TextIndex.ws(u)) u = ' ';
                if (u == ' ' && (sb.length() == 0 || sb.charAt(sb.length() - 1) == ' ') || u < ' ') continue;
                xs[sb.length()] = c.x0 + (c.x1 - c.x0) * k / s.length();
                st[sb.length()] = f;
                sb.append(u);
            }
            end = c.x1;
            letters++;
            if (c.font.bold) bold++;
            if (c.font.italic) italic++;
            if (c.font.mono) mono++;
            if (c.font.math || s.length() == 1 && (s.charAt(0) >= '\u2200' && s.charAt(0) < '\u2300' || "=+<>\u00b1\u00d7".indexOf(s.charAt(0)) >= 0)) math++;
            if (c.font.name.contains("CMEX") || c.font.name.contains("Math") && c.size > size * 1.4f) big = true;
            if (c.aside) aside++;
            x0 = Math.min(x0, c.x0); x1 = Math.max(x1, c.x1);
            y0 = Math.min(y0, c.y - c.size * 0.76f); y1 = Math.max(y1, c.y + c.size * 0.23f);
        }
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ') sb.setLength(sb.length() - 1);
        if (sb.length() == 0) return null;
        n.text = sb.toString();
        n.xs = Arrays.copyOf(xs, sb.length() + 1);
        n.xs[sb.length()] = end;
        n.style = Arrays.copyOf(st, sb.length());
        n.x0 = x0; n.x1 = x1; n.y0 = y0; n.y1 = y1;
        n.bold = bold > letters * 0.85f; n.italic = italic > letters * 0.85f; n.mono = mono > letters * 0.8f && letters > 1;
        n.aside = aside > letters * 0.8f;
        int plain = 0;
        for (String word : n.text.split(" ")) if (word.matches("[(\u201c\"]?[A-Za-z][a-z]{2,}[.,;:)\u201d\"]*")) plain += word.length();
        n.math = letters > 2 && !n.mono && plain < letters * 0.45f && (math > letters * 0.3f && math > 2 || big);
        dots(n);
        rtl(n);
        return n;
    }

    private static final Pattern DOTS = Pattern.compile(" ?(?:[._\u00b7\u2024] ?){5,}");

    /** The row of dots that leads to a page number becomes one sign: on a phone it would fill lines of its own. */
    private static void dots(Line n) {
        Matcher m = DOTS.matcher(n.text);
        if (!m.find() || m.start() == 0 || m.end() == n.text.length()) return;
        int a = m.start(), e = m.end();
        n.text = n.text.substring(0, a) + " \u2026 " + n.text.substring(e);
        float[] xs = new float[n.text.length() + 1];
        byte[] st = new byte[n.text.length()];
        System.arraycopy(n.xs, 0, xs, 0, a + 1);
        xs[a + 1] = n.xs[a]; xs[a + 2] = n.xs[e];
        System.arraycopy(n.xs, e, xs, a + 3, n.xs.length - e);
        System.arraycopy(n.style, 0, st, 0, a);
        System.arraycopy(n.style, e, st, a + 3, n.style.length - e);
        n.xs = xs; n.style = st;
    }

    /** After a comma or a full stop a narrow gap is a space too: tightly set books have hardly any there. */
    private static boolean tight(StringBuilder sb, String next) {
        char a = sb.charAt(sb.length() - 1), b = next.isEmpty() ? ' ' : next.charAt(0);
        if ((a == ',' || a == ':') && Character.isDigit(b) && sb.length() > 1 && Character.isDigit(sb.charAt(sb.length() - 2))) return false;
        if (",;:!?".indexOf(a) >= 0) return Character.isLetterOrDigit(b) || b == '\u201c' || b == '\u2018';
        if (a == '\u201d') return Character.isLetterOrDigit(b);
        return a == '.' && sb.length() > 2 && Character.isLowerCase(sb.charAt(sb.length() - 2)) && (Character.isUpperCase(b) || b == '\u201c');
    }

    /** Hebrew and Arabic stand on the page from right to left: the text is turned round, the numbers in it aren't. */
    private static void rtl(Line n) {
        int k = 0, len = n.text.length();
        for (int i = 0; i < len; i++) { char c = n.text.charAt(i); if (c >= 0x590 && c < 0x8ff || c >= 0xfb1d && c < 0xfeff) k++; }
        if (k * 2 < len) return;
        char[] c = n.text.toCharArray();
        turn(c, 0, len);
        for (int i = 0; i < len; ) {
            int e = i;
            while (e < len && (c[e] < 0x590 && c[e] != ' ' && Character.isLetterOrDigit(c[e]) || e > i && e + 1 < len && ".,:/-".indexOf(c[e]) >= 0 && Character.isDigit(c[e + 1]))) e++;
            if (e > i) turn(c, i, e);
            i = e + 1;
        }
        n.text = new String(c);
        Arrays.fill(n.style, (byte) 0);
    }

    private static void turn(char[] c, int a, int b) { for (b--; a < b; a++, b--) { char t = c[a]; c[a] = c[b]; c[b] = t; } }

    // ---------------- 2. what the whole PDF has in common ----------------
    private void measure() {
        Map<Integer, Integer> sizes = new HashMap<>(), leads = new HashMap<>();
        int best = 0;
        for (List<Region> p : pages) for (Region r : p) for (Item i : r.items) if (i instanceof Line) {
            Line l = (Line) i;
            int k = Math.round(l.size * 2), n = l.text.length() + (sizes.containsKey(k) ? sizes.get(k) : 0);
            sizes.put(k, n);
            if (n > best) { best = n; body = k / 2f; }
        }
        best = 0;
        for (List<Region> p : pages) for (Region r : p) {
            Line was = null;
            for (Item i : r.items) {
                Line l = i instanceof Line ? (Line) i : null;
                if (l != null && was != null && Math.abs(l.size - body) < 0.6f && Math.abs(was.size - body) < 0.6f && l.y > was.y) {
                    int k = Math.round((l.y - was.y) / body * 20), n = 1 + (leads.containsKey(k) ? leads.get(k) : 0);
                    leads.put(k, n);
                    if (n > best && k < 50) { best = n; lead = k / 20f; }
                }
                was = l;
                if (l == null) continue;
                String[] t = l.text.split("[^\\p{L}\\p{M}\u2019'-]+");
                for (int x = 0; x < t.length; x++) if (t[x].length() > 3 && x > 0 && !(x == t.length - 1 && t[x].endsWith("-"))) { String key = t[x].toLowerCase(Locale.ROOT); words.put(key, 1 + (words.containsKey(key) ? words.get(key) : 0)); }
            }
        }
        lead = Math.max(1, Math.min(2.4f, lead));
        // does this PDF cut words at the end of a line at all?
        for (List<Region> p : pages) for (Region r : p) for (int i = 1; i < r.items.size(); i++) {
            if (!(r.items.get(i) instanceof Line) || !(r.items.get(i - 1) instanceof Line)) continue;
            String a = ((Line) r.items.get(i - 1)).text, b = ((Line) r.items.get(i)).text;
            if (!a.matches("(?s).*\\p{L}[-\u2010]") || !Character.isLowerCase(b.charAt(0))) continue;
            String x = a.substring(a.lastIndexOf(' ') + 1, a.length() - 1).toLowerCase(Locale.ROOT), y = b.split("[^\\p{L}]", 2)[0].toLowerCase(Locale.ROOT);
            if (words.containsKey(x + y) || !words.containsKey(x) && x.length() < 4 && x.matches("[a-z]+")) cuts = true;
        }
    }

    /** Letters of equal width are program code, or a typewriter's plain words: those read as any other text. */
    private void typed() {
        List<List<Line>> prose = new ArrayList<>();
        int code = 0, all = 0, equal = 0;
        for (List<Region> p : pages) for (Region r : p) {
            List<Line> run = new ArrayList<>();
            for (int i = 0; i <= r.items.size(); i++) {
                Line l = i < r.items.size() && r.items.get(i) instanceof Line ? (Line) r.items.get(i) : null;
                if (l != null) { all += l.text.length(); if (l.mono) equal += l.text.length(); }
                if (l != null && l.mono) { run.add(l); continue; }
                if (run.isEmpty()) continue;
                int signs = 0, len = 0;
                for (Line x : run) for (char c : x.text.toCharArray()) { len++; if ("{}[]();=<>_|\\$#+&%".indexOf(c) >= 0) signs++; }
                if (signs < len * 0.03f + 1) prose.add(run); else code++;
                run = new ArrayList<>();
            }
        }
        boolean every = equal > all * 0.6f && prose.size() > code;
        for (List<Line> l : prose) for (Line x : l) { x.mono = false; for (int i = 0; i < x.style.length; i++) x.style[i] &= ~MONO; }
        if (every || prose.size() > 2 && prose.size() > code) for (List<Region> p : pages) for (Region r : p) for (Item i : r.items) if (i instanceof Line && !((Line) i).mono) { byte[] st = ((Line) i).style; for (int k = 0; k < st.length; k++) st[k] &= ~MONO; }
        // the pages of a contents list, told apart only now
        for (List<Line> l : prose) for (Line x : l) if (x.starts != null && x.starts.length == 4 && x.text.matches(".*\\p{L}{3}.* ([0-9]{1,4}|[ivxlc]{1,7})")) x.entry = true;
    }

    private static final class Edge { Line l; Region r; boolean top; String key; int row; float gap; }

    private static String key(String s) {
        s = s.toLowerCase(Locale.ROOT).replaceAll("[0-9]+", "#").replaceAll("\\s+", " ").trim();
        s = s.replaceAll("(^|[^\\p{L}])[ivxlc]{1,7}(?=$|[^\\p{L}])", "$1#");
        return s;
    }

    /** "Day 12", "Recipe 4: Pie": the usual words for a part that has a number, in a few languages. */
    private static final Pattern PART = Pattern.compile("(?iu)(chapter|part|book|day|week|month|lesson|unit|recipe|exercise|section|step|letter|poem|psalm|song|story|question|problem|session|scene|act|canto|sonnet"
            + "|kapitel|teil|tag|woche|lektion|rezept|\u00fcbung|brief|chapitre|partie|jour|semaine|le\u00e7on|recette|exercice|lettre|cap\u00edtulo|parte|d\u00eda|semana|lecci\u00f3n|receta|carta|capitolo|giorno|settimana|lezione|ricetta)"
            + " ([0-9]{1,4}|[ivxlc]{1,7})([.:\u2013\u2014 -].*)?");
    private static final Pattern FOOTNOTE = Pattern.compile("([*\u2020\u2021\u00a7]+ ?|[0-9]{1,3}[.)] ?|[0-9]{1,3} )[\\p{L}\u201c\u2018\"'(].*\\p{L}.*");

    /**
     * Words of the book, though they stand where a running title may: large letters, the name of a numbered part, or a note at
     * the foot. Such a line goes only when a page nearby says the very same.
     */
    private boolean told(Edge e, int p) {
        String s = e.l.text.trim();
        if (e.l.size > body * 1.15f && s.matches(".*\\p{L}{2}.*")) return true;
        if (e.top) return PART.matcher(s).matches();
        return FOOTNOTE.matcher(s).matches() && !(labels[p] != null && s.startsWith(labels[p] + " ")) && !s.startsWith((p + 1) + " ");
    }

    /** Two lines that differ in their numbers: does one of those go up with the pages, as a page number does? */
    private static boolean counts(String a, String b, int pages) {
        List<Integer> x = numbersIn(a), y = numbersIn(b);
        for (int i = 0; i < Math.min(x.size(), y.size()); i++) { int d = y.get(i) - x.get(i); if (d == pages || d == pages * 2) return true; }
        return false;
    }

    private static List<Integer> numbersIn(String s) {
        List<Integer> l = new ArrayList<>();
        for (String t : s.toLowerCase(Locale.ROOT).split("[^\\p{L}0-9]+")) {
            if (t.matches("[0-9]{1,6}")) l.add(Integer.parseInt(t));
            else if (t.matches("[ivxlc]{1,7}")) l.add(roman(t));
        }
        return l;
    }

    /** Takes out the lines that belong to the paper: titles and numbers at the top and bottom of every page. */
    private void margins() {
        int n = pages.size();
        List<List<Edge>> edges = new ArrayList<>();
        for (int p = 0; p < n; p++) {
            List<Edge> e = new ArrayList<>(), all = new ArrayList<>();
            for (Region r : pages.get(p)) for (Item i : r.items) if (i instanceof Line) { Edge x = new Edge(); x.l = (Line) i; x.r = r; all.add(x); }
            Collections.sort(all, new Comparator<Edge>() { public int compare(Edge a, Edge b) { return Float.compare(a.l.y, b.l.y); } });
            for (int side = 0; side < 2; side++) {
                int row = 0;
                float was = -1;
                for (int k = 0; k < all.size() && row <= 3; k++) {
                    Edge x = all.get(side == 0 ? k : all.size() - 1 - k);
                    if (was >= 0 && Math.abs(x.l.y - was) > 3) row++;
                    was = x.l.y;
                    if (row > 2 || side == 0 && x.l.y > h[p] * 0.2f || side == 1 && x.l.y < h[p] * 0.8f) break;
                    Edge y = new Edge();
                    y.l = x.l; y.r = x.r; y.top = side == 0; y.row = row; y.key = key(x.l.text);
                    // how much space there is towards the text
                    y.gap = 1e9f;
                    for (Edge o : all) if (side == 0 ? o.l.y > x.l.y + 3 : o.l.y < x.l.y - 3) y.gap = Math.min(y.gap, Math.abs(o.l.y - x.l.y));
                    e.add(y);
                }
            }
            edges.add(e);
        }
        numbers(edges);
        for (int p = 0; p < n; p++) for (Edge e : edges.get(p)) {
            if (e.l.gone) continue;
            boolean out = e.l.aside, told = told(e, p);
            int like = 0, spot = 0, near = 0;
            for (int q = Math.max(0, p - 6); q <= Math.min(n - 1, p + 6) && !out; q++) {
                if (q == p) continue;
                near++;
                boolean a = false, b = false;
                for (Edge o : edges.get(q)) {
                    if (o.top != e.top) continue;
                    float dy = e.top ? o.l.y - e.l.y : (h[q] - o.l.y) - (h[p] - e.l.y);
                    if (Math.abs(dy) < 5 && o.key.equals(e.key) && (o.l.text.equalsIgnoreCase(e.l.text) || !told && counts(e.l.text, o.l.text, q - p))) a = true;
                    if (Math.abs(dy) < 2.5f && Math.abs(o.l.size - e.l.size) < 0.6f && o.row == e.row) b = true;
                }
                if (a) like++;
                if (b) spot++;
            }
            if (like >= 2 || like == 1 && near <= 3) out = true;
            // the chapter's name changes, but it stands apart in a place that every page keeps for it
            boolean odd = Math.abs(e.l.size - body) > 0.7f || e.l.italic || e.l.bold || e.l.text.equals(e.l.text.toUpperCase(Locale.ROOT)) || e.l.text.matches("^[0-9]{1,4} .*|.* [0-9]{1,4}$");
            if (!out && !told && e.row == 0 && spot >= Math.max(2, near * 0.3f) && odd && e.gap > e.l.size * Math.max(1.5f, lead * 1.15f) && e.l.text.length() < 110) out = true;
            if (!out && e.key.matches("[-\u2013\u2014\u00b7| ]*(page |p\\. ?|seite )?#( ?(of|/|von) ?#)?[-\u2013\u2014\u00b7| ]*") && e.row == 0 && (labels[p] != null && e.l.text.contains(labels[p]) || e.l.text.contains(String.valueOf(p + 1)))) out = true;
            if (!out && !told && e.row == 0 && labels[p] != null && e.l.text.length() < 90 && (e.l.text.endsWith(" " + labels[p]) || e.l.text.startsWith(labels[p] + " ")) && (odd && !e.l.text.matches("^[0-9]+ .*") || Math.abs(e.l.size - body) > 0.7f || e.gap > e.l.size * lead * 1.5f)) out = true;
            if (out) e.l.gone = true;
        }
        for (List<Region> p : pages) for (Iterator<Region> i = p.iterator(); i.hasNext(); ) {
            Region r = i.next();
            for (Iterator<Item> k = r.items.iterator(); k.hasNext(); ) if (k.next().gone) k.remove();
            if (r.items.isEmpty()) { i.remove(); continue; }
            r.left = 1e9f; r.right = -1e9f;
            for (Item k : r.items) if (k instanceof Line) { r.left = Math.min(r.left, k.x0); r.right = Math.max(r.right, k.x1); }
            if (r.right < r.left) { r.left = r.items.get(0).x0; r.right = r.items.get(0).x1; }
            // where most lines end is the edge, not where one of them sticks out
            float edge = r.right;
            int most = 0, lines = text(r);
            for (Item a : r.items) { int same = 0; if (a instanceof Line) for (Item b : r.items) if (b instanceof Line && Math.abs(a.x1 - b.x1) < 1.2f) same++; if (same > most) { most = same; edge = a.x1; } }
            if (lines >= 6 && most > lines * 0.4f) r.right = edge + 0.5f;
            int ends = most;
            most = 0;
            for (Item a : r.items) { int same = 0; if (a instanceof Line) for (Item b : r.items) if (b instanceof Line && Math.abs(a.x0 - b.x0) < 1.2f) same++; if (same > most) { most = same; edge = a.x0; } }
            r.rightSet = lines >= 6 && ends > lines * 0.6f && most < lines * 0.3f;
            if (lines >= 6 && most > lines * 0.6f && edge - r.left > 3) {
                // unless what stands further out are the first lines or signs of a list
                int out = 0;
                for (Item a : r.items) if (a instanceof Line && a.x0 < edge - 3) out++;
                if (out <= 3) r.left = edge;
            }
        }
        // a short part has no edge of its own: it takes that of a longer one in the same place nearby
        for (int p = 0; p < n; p++) for (Region r : pages.get(p)) {
            if (text(r) >= 5) continue;
            for (int q = Math.max(0, p - 3); q <= Math.min(n - 1, p + 3); q++) for (Region o : pages.get(q))
                if (o != r && text(o) >= 5 && r.left >= o.left - 3 && r.right <= o.right + 3 && r.left < o.left + (o.right - o.left) * 0.4f) { r.left = Math.min(r.left, o.left); r.right = Math.max(r.right, o.right); }
        }
    }

    private static int text(Region r) { int n = 0; for (Item i : r.items) if (i instanceof Line) n++; return n; }

    /** The numbers printed on the pages: those that go up by one from page to page. */
    private void numbers(List<List<Edge>> edges) {
        Map<Integer, Integer> votes = new HashMap<>();
        int n = pages.size();
        for (int p = 0; p < n; p++) { Set<Integer> s = new HashSet<>(); for (Edge e : edges.get(p)) for (int v : ends(e.l.text, false)) s.add(v - p); for (int v : s) votes.put(v, 1 + (votes.containsKey(v) ? votes.get(v) : 0)); }
        int best = 0, by = 0;
        for (Map.Entry<Integer, Integer> v : votes.entrySet()) if (v.getValue() > by) { by = v.getValue(); best = v.getKey(); }
        if (by < 3 || by < n * 0.25f) return;
        for (int p = 0; p < n; p++) for (Edge e : edges.get(p)) if (labels[p] == null && ends(e.l.text, false).contains(p + best)) labels[p] = String.valueOf(p + best);
        int first = 0;
        while (first < n && labels[first] == null) first++;
        for (int p = first; p < n; p++) if (labels[p] == null) labels[p] = String.valueOf(p + best);
        // the pages before may have small Roman numbers
        votes.clear(); by = 0;
        for (int p = 0; p < first; p++) for (Edge e : edges.get(p)) for (int v : ends(e.l.text, true)) { int c = 1 + (votes.containsKey(v - p) ? votes.get(v - p) : 0); votes.put(v - p, c); if (c > by) { by = c; best = v - p; } }
        if (by >= 2) for (int p = Math.max(0, 1 - best); p < first; p++) labels[p] = PdfNumbers.roman(p + best);
        else for (int p = first - 1; p >= 0; p--) { int v = Integer.parseInt(labels[first]) - (first - p); if (v > 0) labels[p] = String.valueOf(v); }
    }

    private static List<Integer> ends(String s, boolean roman) {
        List<Integer> l = new ArrayList<>();
        String[] t = s.split("[ |\u2022\u00b7\u2013\u2014-]+");
        for (int k = 0; k < t.length; k++) if (k == 0 || k == 1 || k == t.length - 1) {
            if (!roman && t[k].matches("[0-9]{1,4}")) l.add(Integer.parseInt(t[k]));
            if (roman && t[k].toLowerCase(Locale.ROOT).matches("[ivxlc]{1,8}")) { int v = roman(t[k]); if (v > 0) l.add(v); }
        }
        return l;
    }

    static int roman(String s) {
        int v = 0, was = 0;
        for (int i = s.length() - 1; i >= 0; i--) { int k = "ivxlc".indexOf(Character.toLowerCase(s.charAt(i))); if (k < 0) return 0; int x = new int[]{1, 5, 10, 50, 100}[k]; if (x < was) v -= x; else { v += x; was = x; } }
        return v;
    }

    // ---------------- 3. lines into paragraphs ----------------
    private List<Block> blocks() {
        steps();
        for (List<Region> p : pages) for (Region r : p) for (Item i : r.items) { i.left = r.left; i.right = r.right; }
        List<Block> out = new ArrayList<>();
        Block open = null;          // the paragraph that may go on in the next column or on the next page
        for (int p = 0; p < pages.size(); p++) {
            List<Block> notes = notes(p, out);
            for (Region r : pages.get(p)) {
                Block b = null;
                boolean start = true;
                for (int i = 0; i < r.items.size(); i++) {
                    Item it = r.items.get(i);
                    if (it instanceof Pic) {
                        // the same place cut out twice: once shows it all
                        boolean again = false;
                        for (int k = out.size() - 1, n = 0; k >= 0 && n < 4 && !again; k--, n++) if (out.get(k).kind == PIC) { Item o = out.get(k).lines.get(0); again = o.page == it.page && it.x0 >= o.x0 - 1 && it.y0 >= o.y0 - 1 && it.x1 <= o.x1 + 1 && it.y1 <= o.y1 + 1; }
                        if (again) continue;
                        Block q = new Block();
                        q.kind = PIC;
                        q.lines.add(it);
                        out.add(q);
                        if (b != null) open = b;
                        b = null;
                        start = true;
                        continue;
                    }
                    Line l = (Line) it, next = i + 1 < r.items.size() && r.items.get(i + 1) instanceof Line ? (Line) r.items.get(i + 1) : null;
                    if (start) {
                        start = false;
                        Block on = open != null && goesOn(open, l, r, next) ? open : broken(out, open, l, r, next);
                        if (on != null) { b = on; b.lines.add(l); b.left = r.left; b.right = r.right; continue; }
                    } else if (b != null && !begins(b, l, r, next)) { b.lines.add(l); continue; }
                    b = new Block();
                    b.left = r.left; b.right = r.right; b.size = l.size;
                    b.lines.add(l);
                    b.kind = l.mono ? CODE : P;
                    Matcher m = BULLET.matcher(l.text);
                    if (b.kind == P && m.find() && (next == null || next.x0 > l.x0 + l.size * 0.4f || Math.abs(next.x0 - l.x0) < 1 && BULLET.matcher(next.text).find() || next.y - l.y > l.size * lead * 1.25f || "\u2022\u25aa\u25cf\u25e6\u25a0\u2023\u2756\u27a2".indexOf(l.text.charAt(0)) >= 0)) b.kind = LIST;
                    b.stepIn = l.x0 > r.left + l.size * 0.7f;
                    out.add(b);
                }
                if (b != null) open = b;
            }
            out.addAll(notes);
        }
        shape(out);
        // a word cut at the end of a paragraph has no second half to be joined to
        for (Block b : out) { Line l = b.last(); if (l != null && l.text.endsWith("\u00ad")) l.text = l.text.substring(0, l.text.length() - 1) + "-"; }
        return out;
    }

    /** Do most paragraphs begin with a step in? */
    private void steps() {
        int in = 0, not = 0;
        for (List<Region> p : pages) for (Region r : p) {
            Line was = null;
            for (Item i : r.items) {
                Line l = i instanceof Line ? (Line) i : null;
                if (was != null && l != null && Math.abs(l.size - body) < 0.6f && Math.abs(was.size - body) < 0.6f && Math.abs(was.x0 - r.left) < 2 && r.right - was.x1 > l.size * 3) {
                    float step = l.x0 - r.left;
                    if (l.y - was.y < body * lead * 1.25f && step > l.size * 0.7f && step < l.size * 4.5f) in++;
                    else if (l.y - was.y > body * lead * 1.25f && step < 2) not++;
                }
                was = l;
            }
        }
        indented = in > not && in > 2;
        spaced = not > in * 3 && not > 2;
    }

    private static float firstWord(Line l) { int k = l.text.indexOf(' '); return k < 0 ? l.x1 - l.x0 : l.xs[k] - l.xs[0]; }

    /** Is there room at the end of this line for the next word? Then it was ended on purpose. */
    private static boolean endsEarly(Line l, float right, Line next) { return right - l.x1 > Math.max(firstWord(next) + l.size * 0.45f, l.size * 1.6f); }

    private static boolean sameLook(Line a, Line b) { return Math.abs(a.size - b.size) < Math.max(0.6f, a.size * 0.06f) && a.mono == b.mono; }

    /** The line begins something new, seen from the block above it in the same column. */
    private boolean begins(Block b, Line l, Region r, Line next) {
        Line was = b.last(), first = b.first();
        if (was == null || !sameLook(was, l)) return true;
        float down = l.y - was.y, usual = l.size * lead;
        if (b.kind == CODE) return down > usual * 2.6f;
        if (Math.abs(l.size - body) > 0.6f) usual = Math.max(usual, l.size * 1.28f);
        if (down > usual * 1.27f || down < 0) {
            // wide spacing all through (a manuscript) is no break
            if (b.lines.size() < 2 || down > spacing(b) * 1.2f) return true;
        }
        if (was.bold != l.bold && (was.bold && b.lines.size() <= 3 || l.bold) && endsEarly(was, r.right, l)) return true;
        if (was.entry || l.entry) return true;
        if (r.rightSet) return false;
        boolean flush = Math.abs(l.x0 - was.x0) < 1.2f;
        // two lines in a row at the step in, and the next one back at the edge or a new speaker: the first was a paragraph of its own
        float in = was.x0 - r.left;
        if (indented && flush && b.kind == P && b.lines.size() == 1 && in > l.size * 0.7f && in < l.size * 4.5f && (next == null || Math.abs(next.x0 - r.left) < 1.5f
                || ".!?\u201d\u2019\"'\u00bb".indexOf(was.text.charAt(was.text.length() - 1)) >= 0 && "\u201c\u2018\"\u00ab\u2014\u2013".indexOf(l.text.charAt(0)) >= 0)) return true;
        if (centered(was, r) && centered(l, r) && !flush) return false;
        if (BULLET.matcher(l.text).find() && (b.kind == LIST && l.x0 <= first.x0 + l.size * 1.5f || endsEarly(was, r.right, l)) && !(b.kind == LIST && Math.abs(l.x0 - was.x0) < 1 && b.lines.size() > 1 && l.x0 > first.x0 + 2)) return true;
        // under the first word after a sign or number: the same point of the list
        if (b.kind == LIST && Math.abs(l.x0 - hang(first)) < l.size * 0.25f && !BULLET.matcher(l.text).find()) return false;
        if (endsEarly(was, r.right, l)) {
            // lines broken by hand, or never filled: a sentence that isn't over goes on
            boolean open = ".!?:\u201d\u2019\"')".indexOf(was.text.charAt(was.text.length() - 1)) < 0;
            float full = (was.x1 - r.left) / Math.max(1, r.right - r.left);
            boolean flat = Math.abs(l.x0 - was.x0) < 1.5f;
            // a part set in from both sides has its own right edge: where two of its lines end
            boolean own = false;
            if (flat && was.x0 > r.left + l.size * 0.9f) {
                own = Math.abs(was.x1 - l.x1) < 1.5f || next != null && Math.abs(was.x1 - next.x1) < 1.5f && Math.abs(was.x0 - next.x0) < 1.5f;
                for (int i = 0; i < b.lines.size() - 1; i++) own |= Math.abs(b.lines.get(i).x1 - was.x1) < 1.5f;
            }
            if (own) return false;
            if (!(flat && open && Character.isLowerCase(l.text.charAt(0)) && full > 0.45f || flat && spaced && full > (open ? 0.6f : 0.7f))) return true;
        }
        float step = l.x0 - was.x0, em = l.size;
        if (step > em * 0.7f) {
            // further in: a new paragraph, unless what follows stays there too (a list or a book list with hanging lines)
            boolean stays = next != null && Math.abs(next.x0 - l.x0) < 1.5f && sameLook(l, next);
            if (b.kind == LIST && b.lines.size() == 1) return false;
            return !(b.lines.size() == 1 && Math.abs(was.x0 - r.left) < 1.5f && (stays || next == null || next.x0 <= r.left + 1.5f && !indented) && step < em * 4.5f && !(indented && next != null && next.x0 < l.x0 - em * 0.5f));
        }
        if (step < -em * 0.7f) return b.lines.size() > 1 || !(b.stepIn && was.x0 - l.x0 < em * 5) && b.kind != LIST;
        return false;
    }

    /** Where the words begin behind the sign or number of a list. */
    private static float hang(Line l) { Matcher m = BULLET.matcher(l.text); return m.find() ? l.xs[m.end()] : l.x0; }

    private static float spacing(Block b) {
        float s = 0;
        int n = 0;
        for (int i = 1; i < b.lines.size(); i++) if (b.lines.get(i) instanceof Line && b.lines.get(i - 1) instanceof Line && b.lines.get(i).page == b.lines.get(i - 1).page) { float d = ((Line) b.lines.get(i)).y - ((Line) b.lines.get(i - 1)).y; if (d > 0) { s += d; n++; } }
        return n == 0 ? 1e9f : s / n;
    }

    private static boolean centered(Line l, Region r) {
        float a = l.x0 - r.left, b = r.right - l.x1;
        return a > l.size * 1.2f && b > l.size * 1.2f && Math.abs(a - b) < Math.max(3, l.size * 0.5f);
    }

    /** Does the paragraph above go on here, at the top of the next column or page? */
    private boolean goesOn(Block b, Line l, Region r, Line next) {
        Line was = b.last();
        if (was == null || b.kind == NOTE || b.kind == PIC || was.bold != l.bold || was.entry || l.entry) return false;
        if (!sameLook(was, l)) return false;
        if (b.kind == CODE) return l.mono && l.page - was.page <= 1;
        if (l.page - was.page > 2 || centered(l, r) && !(Character.isLowerCase(l.text.charAt(0)) && next != null && Math.abs(next.x0 - l.x0) < 1.5f)) return false;
        boolean step = !r.rightSet && l.x0 > r.left + l.size * 0.7f && !(next != null && Math.abs(next.x0 - l.x0) < 1.5f);
        char end = was.text.charAt(was.text.length() - 1), begin = l.text.charAt(0);
        // a short paragraph at the top, with another one below it: the one above it ended at the edge, not at a step in
        if (indented && b.kind == P && !r.rightSet && !Character.isLowerCase(begin) && ".!?\u201d\u2019\"'\u00bb".indexOf(end) >= 0 && l.x0 > r.left + l.size * 0.7f && l.x0 < r.left + l.size * 4.5f && was.x0 < b.left + 1.5f) step = true;
        if (end == '-' || end == '\u00ad' || Character.isLowerCase(begin)) return !step || end == '-';
        if (step || endsEarly(was, b.right, l) || BULLET.matcher(l.text).find()) return false;
        if (".!?:\u201d\"\u2019)".indexOf(end) < 0) return true;
        return indented && Math.abs(l.size - body) < 0.6f && Math.abs(b.size - body) < 0.6f;
    }

    /** The paragraph a few blocks back that stopped in the middle of a sentence, with a picture, a caption or small print set in between. */
    private Block broken(List<Block> out, Block open, Line l, Region r, Line next) {
        if (!Character.isLowerCase(l.text.charAt(0)) || Math.abs(l.size - body) > 0.6f) return null;
        for (int i = out.size() - 1, n = 0; i >= 0 && n < 9; i--, n++) {
            Block b = out.get(i);
            if (b == open || b.kind == PIC || b.kind == NOTE) continue;
            if (b.last() == null || b.last().page < l.page - 2) return null;
            if (b.kind == P && b.text().length() > 60 && Math.abs(b.size - body) < 0.6f && ".!?:\u201d\"".indexOf(b.last().text.charAt(b.last().text.length() - 1)) < 0 && goesOn(b, l, r, next)) return b;
        }
        return null;
    }

    /** The small print at the foot of a page that begins with a number or a sign: its notes. */
    private List<Block> notes(int page, List<Block> before) {
        List<Block> out = new ArrayList<>();
        for (Region r : pages.get(page)) {
            int from = r.items.size();
            while (from > 0 && r.items.get(from - 1) instanceof Line && ((Line) r.items.get(from - 1)).size < body * 0.93f && !((Line) r.items.get(from - 1)).mono) from--;
            if (above[page] > 0) {
                int k = r.items.size();
                while (k > 0 && r.items.get(k - 1) instanceof Line && ((Line) r.items.get(k - 1)).y > above[page]) k--;
                if (k < r.items.size()) from = k;
            }
            if (from == r.items.size()) for (int i = 0; i < r.items.size() && from == r.items.size(); i++) if (r.items.get(i) instanceof Line && (((Line) r.items.get(i)).style[0] & SUP) != 0) { String m = mark((Line) r.items.get(i)); if (m != null && called(page, m)) from = i; }
            for (int i = from; i < r.items.size(); i++) if (!(r.items.get(i) instanceof Line)) from = i + 1;
            if (from == r.items.size() || r.items.get(from).y0 < h[page] * 0.3f) continue;
            // begins where the first number is; what stands before it goes on from the page before
            int first = -1;
            for (int i = from; i < r.items.size() && first < 0; i++) if (mark((Line) r.items.get(i)) != null) first = i;
            Block last = null;
            for (int i = before.size() - 1; i >= 0 && i > before.size() - 80 && last == null; i--) if (before.get(i).kind == NOTE) { if (before.get(i).last().page == page - 1) last = before.get(i); break; }
            if (first < 0 && (last == null || from == 0 || endsEarly(last.last(), last.right, (Line) r.items.get(from)))) continue;
            if (first > from && last == null) from = first;
            if (first >= 0 && !called(page, mark((Line) r.items.get(first)))) continue;
            Block b = null;
            for (int i = from; i < r.items.size(); i++) {
                Line l = (Line) r.items.get(i);
                String m = mark(l);
                if (m != null || b == null && last == null) {
                    b = new Block();
                    b.kind = NOTE; b.note = m == null ? "" : m; b.left = r.left; b.right = r.right; b.size = l.size;
                    out.add(b);
                }
                (b != null ? b : last).lines.add(l);
            }
            while (r.items.size() > from) r.items.remove(r.items.size() - 1);
        }
        for (Iterator<Region> i = pages.get(page).iterator(); i.hasNext(); ) if (i.next().items.isEmpty()) i.remove();
        return out;
    }

    private static final Pattern MARK = Pattern.compile("^([0-9]{1,3}|[*\u2020\u2021\u00a7\u00b6\u2016]{1,3})[.)]?(?: |(?=\\p{L}|[\"\u201c(]))");

    /** The number or sign a note begins with, or null. */
    private static String mark(Line l) {
        Matcher m = MARK.matcher(l.text);
        if (!m.find()) return null;
        boolean up = (l.style[0] & SUP) != 0;
        return up || l.text.length() > m.end() && (Character.isUpperCase(l.text.charAt(m.end())) || !Character.isLetterOrDigit(l.text.charAt(m.end())) || m.group().endsWith(" ")) ? m.group(1) : null;
    }

    /** Is there a raised number like this in the text of the page? */
    private boolean called(int page, String mark) {
        for (Region r : pages.get(page)) for (Item i : r.items) if (i instanceof Line) { Line l = (Line) i; for (int[] c : calls(l)) if (l.text.substring(c[0], c[1]).equals(mark) && c[0] > 0) return true; }
        return false;
    }

    /** The raised numbers and signs in a line, as from and to. */
    private static List<int[]> calls(Line l) {
        List<int[]> out = new ArrayList<>();
        String signs = "*\u2020\u2021\u00a7\u00b6\u2016";
        for (int i = 0; i < l.text.length(); i++) {
            char c = l.text.charAt(i);
            boolean up = (l.style[i] & SUP) != 0;
            if (!(up && c >= '0' && c <= '9' || signs.indexOf(c) >= 0 && c != '\u00a7')) continue;
            int e = i + 1;
            while (e < l.text.length() && (up && (l.style[e] & SUP) != 0 && Character.isDigit(l.text.charAt(e)) || l.text.charAt(e) == c && signs.indexOf(c) >= 0)) e++;
            if (e - i <= 3) out.add(new int[]{i, e});
            i = e;
        }
        return out;
    }

    /** What kind each block is, once all are known: lines kept apart (verse, addresses), middle, set in from the side. */
    private void shape(List<Block> l) {
        for (Block b : l) {
            Line f = b.first();
            if (f != null && b.kind == CODE && b.lines.size() == 1) b.kind = P;
            if (f == null || b.kind == NOTE || b.kind == CODE) continue;
            boolean mid = true;
            float least = 1e9f;
            for (Item i : b.lines) {
                float a = i.x0 - i.left, c = i.right - i.x1;
                least = Math.min(least, a);
                if (i.page != f.page) { mid = false; continue; }
                mid &= a > f.size * 1.2f && c > f.size * 1.2f && Math.abs(a - c) < Math.max(4, f.size * 0.7f);
            }
            if (b.lines.size() > 1 && Math.abs(b.lines.get(1).x0 - f.x0) < 1.2f || b.lines.size() > 2 && Math.abs(b.lines.get(1).x0 - b.lines.get(2).x0) < 1.2f) mid = false;
            b.center = mid && b.right - b.left > f.size * 12;
            b.inset = !b.center && !f.entry && ends(b) && b.kind == P && b.lines.size() > 1 && least > f.size * 0.9f;
        }
        // short lines one under the other are lines on purpose: a poem, an address, a title page
        for (int i = 0; i < l.size(); i++) {
            Block a = l.get(i);
            while (i + 1 < l.size()) {
                Block b = l.get(i + 1);
                Line x = a.last(), y = b.first();
                if (a.kind != P && a.kind != LINES || y != null && y.entry || x != null && x.entry || b.kind != P || x == null || y == null || b.lines.size() > 1 || a.kind == P && a.lines.size() > 1 || !sameLook(x, y) || x.bold != y.bold || x.page != y.page
                        || y.y - x.y > Math.max(lead, 1.2f) * x.size * 1.27f || y.y < x.y || a.center != b.center || Math.abs(x.size - body) > body * 0.15f || indented && Math.abs(x.x0 - y.x0) < 1 && y.x0 > a.left + 2 && ".!?\u201d\"".indexOf(x.text.charAt(x.text.length() - 1)) >= 0) break;
                a.kind = LINES;
                a.lines.addAll(b.lines);
                l.remove(i + 1);
            }
        }
    }

    /** Not set against the right edge with a loose left one. */
    private static boolean ends(Block b) { float a = 1e9f, c = -1e9f; for (Item i : b.lines) { a = Math.min(a, i.x0); c = Math.max(c, i.x0); } return c - a < b.size * 5; }

    // ---------------- 4. headings and contents ----------------
    private void headings(List<Block> l) {
        for (int i = 0; i < l.size(); i++) {
            Block b = l.get(i);
            Line f = b.first();
            if (f == null || b.kind == NOTE || b.kind == CODE || f.entry) continue;
            String t = b.text();
            int len = t.length();
            float big = f.size / body;
            if (big >= 1.12f && b.lines.size() <= 5 && len < 260 && t.matches(".*\\p{L}.*|[0-9IVXLC]{1,6}\\.?")) {
                b.kind = HEAD;
                b.level = big >= 1.7f ? 1 : big >= 1.35f ? 2 : 3;
                continue;
            }
            if (big < 0.9f || b.lines.size() > 2 || len > 140 || b.kind == LINES || !t.matches(".*\\p{L}{2}.*")) continue;
            Block next = i + 1 < l.size() ? l.get(i + 1) : null;
            boolean caps = t.equals(t.toUpperCase(Locale.ROOT)) && t.replaceAll("[^\\p{L}]", "").length() >= 4;
            boolean all = true, slant = true;
            for (Item x : b.lines) { all &= ((Line) x).bold; slant &= ((Line) x).italic; }
            boolean ends = ".,;:!".indexOf(t.charAt(len - 1)) >= 0 && !t.matches("(?i)^(chapter|part|section)?\\s*[0-9IVX.]+.*");
            boolean before = next != null && next.first() != null && !next.first().bold && next.kind != LIST || next != null && next.kind == HEAD;
            boolean room = b.center || next != null && next.first() != null && next.first().page == b.last().page && next.first().y - b.last().y > body * lead * 1.2f;
            boolean named = b.lines.size() == 1 && TextHead.HEAD.matcher(t).matches() && len < 80;
            boolean number = b.kind != LIST && b.lines.size() == 1 && t.matches("[0-9A-Z]{1,2}(\\.[0-9]{1,2}){1,3}\\.? \\p{Lu}.{2,80}");
            if (number && !ends && next != null && next.kind != LINES || all && !ends && before || (caps || named) && !ends && room && next != null && (next.kind != LINES || named) || slant && b.center && room && !ends && len < 70 && before && next.kind == P && next.lines.size() > 2) { b.kind = HEAD; b.level = 4; }
        }
        // a heading over two lines may have come as two
        for (int i = 0; i + 1 < l.size(); i++) {
            Block a = l.get(i), b = l.get(i + 1);
            if (a.kind != HEAD || b.kind != HEAD || a.level != b.level || !(a.center && b.center || Math.abs(a.last().x0 + a.last().x1 - b.first().x0 - b.first().x1) < a.size * 1.5f || Math.abs(a.last().x0 - b.first().x0) < 2 && a.right - a.last().x1 < a.size * 6) || !sameLook(a.last(), b.first()) || a.last().page != b.first().page || b.first().y - a.last().y > a.size * 1.5f) continue;
            a.center &= b.center || Math.abs(a.last().x0 - b.first().x0) > 2;
            a.lines.addAll(b.lines);
            l.remove(i + 1);
            i--;
        }
    }

    private static String flat(String s) { return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKD).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", ""); }

    private final List<Object[]> entries = new ArrayList<>();       // title, depth, item, block

    /** The list of contents: the PDF's own, each entry led to its heading, or else the headings. */
    private void contents(List<Block> l) {
        Map<Integer, List<Block>> on = new HashMap<>();
        for (Block b : l) if (b.kind != NOTE) for (int p = b.lines.get(0).page, last = b.lines.get(b.lines.size() - 1).page; p <= last; p++) { if (!on.containsKey(p)) on.put(p, new ArrayList<Block>()); on.get(p).add(b); }
        List<PdfOutline.Item> outline = ink.file.outline();
        int found = 0;
        for (PdfOutline.Item i : outline) if (i.page >= 0) found++;
        if (found >= 2) {
            for (PdfOutline.Item o : outline) {
                Block best = null;
                int score = 0;
                String t = flat(o.title);
                for (int p = o.page; p >= 0 && p <= o.page + 1 && score < 3; p++) for (Block b : on.containsKey(p) ? on.get(p) : new ArrayList<Block>()) {
                    if (b.first() == null || b.first().page != p || t.isEmpty() || b.lines.size() > 6) continue;
                    String s = flat(b.text());
                    int k = s.equals(t) ? 4 : s.length() > 3 && (s.endsWith(t) || t.endsWith(s)) && Math.min(s.length(), t.length()) * 2 > Math.max(s.length(), t.length()) ? 3 : b.kind == HEAD && (s.contains(t) || s.length() > 3 && t.contains(s)) ? 2 : 0;
                    if (k > score) { score = k; best = b; }
                }
                if (best != null && score >= 3 && best.kind == P) { best.kind = HEAD; best.level = Math.min(4, 3 + (o.depth > 0 ? 1 : 0)); }
                Item at = best != null ? best.lines.get(0) : o.page >= 0 && o.page < pages.size() ? top(o.page, on) : null;
                // a number and its name on two lines: from the first of them
                if (best != null) { int k = l.indexOf(best); if (k > 0 && l.get(k - 1).kind == HEAD && l.get(k - 1).lines.get(0).page == best.lines.get(0).page && l.get(k - 1).text().length() < 16) { best = l.get(k - 1); at = best.lines.get(0); } }
                entries.add(new Object[]{o.title, o.depth, at, best});
            }
            return;
        }
        // sizes from large to small are the levels; a title page isn't a chapter
        TreeMap<Integer, Integer> levels = new TreeMap<>();
        int heads = 0;
        for (Block b : l) if (b.kind == HEAD && real(b)) { heads++; int k = -Math.round(b.level == 4 ? body * 2 - 1 : b.size * 2); levels.put(k, 1 + (levels.containsKey(k) ? levels.get(k) : 0)); }
        if (heads < 2 || heads > pages.size() * 6 + 10) return;
        for (Block b : l) if (b.kind == HEAD && real(b)) {
            int depth = 0;
            for (int k : levels.keySet()) { if (k == -Math.round(b.level == 4 ? body * 2 - 1 : b.size * 2)) break; if (levels.get(k) > 1) depth++; }
            if (depth > 2) continue;
            String t = b.text();
            Object[] was = entries.isEmpty() ? null : entries.get(entries.size() - 1);
            // "Chapter 3" and the name under it are one entry
            if (was != null && ((String) was[0]).length() < 16 && ((String) was[0]).matches("(?i)(chapter|part|book)?\\s*([0-9]+|[ivxlc]+|[a-z]+)\\.?") && l.indexOf(b) == l.indexOf(was[3]) + 1) { was[0] = was[0] + ": " + t; was[1] = Math.min((Integer) was[1], depth); continue; }
            entries.add(new Object[]{t.length() > 90 ? t.substring(0, 90) + "\u2026" : t, depth, b.lines.get(0), b});
        }
        int least = 9;
        for (Object[] e : entries) least = Math.min(least, (Integer) e[1]);
        for (Object[] e : entries) e[1] = (Integer) e[1] - least;
        if (entries.size() < 2) entries.clear();
    }

    private boolean real(Block b) { return b.text().replaceAll("[^\\p{L}\\p{N}]", "").length() > 1 && !(b.lines.get(0).page == 0 && pages.size() > 20); }

    private static Item top(int page, Map<Integer, List<Block>> on) {
        List<Block> l = on.get(page);
        if (l != null) for (Block b : l) for (Item i : b.lines) if (i.page == page) return i;
        return null;
    }

    // ---------------- 5. writing it down ----------------
    private static final int LONG = 60000;

    /** Which section each block goes in: a chapter each, a long one in several, a short PDF in one. */
    private void cut(List<Block> l) {
        int all = 0, tops = 0, shallow = 99;
        for (Block b : l) all += b.text().length();
        for (Object[] e : entries) if (e[3] != null) shallow = Math.min(shallow, (Integer) e[1]);
        Map<Block, Integer> at = new IdentityHashMap<>();
        for (Object[] e : entries) if (e[3] != null && (!at.containsKey(e[3]) || at.get(e[3]) > (Integer) e[1])) at.put((Block) e[3], (Integer) e[1]);
        for (int d : at.values()) if (d == shallow) tops++;
        // when the first level has only one or two entries (the book's name), the chapters are the next
        int cutAt = tops < 3 && all > LONG ? shallow + 1 : shallow;
        tops = 0;
        for (int d : at.values()) if (d <= cutAt) tops++;
        boolean each = tops > 0 && all / tops > 7000;
        int sec = 0, size = 0;
        boolean any = false;
        for (Block b : l) {
            Integer d = at.get(b);
            boolean chapter = d != null && d <= cutAt && (each && size > 1200 || size > 20000);
            if (any && all > LONG / 2 && b.kind != NOTE && (chapter || size > LONG && (b.kind == HEAD || size > LONG * 1.3f))) { sec++; size = 0; }
            for (Item i : b.lines) i.sec = sec;
            size += b.text().length() + (b.kind == PIC ? 300 : 0);
            any = true;
        }
    }

    /** The section being written, counting its letters exactly as the page does. */
    private static final class Out {
        final StringBuilder sb = new StringBuilder();
        final Section s = new Section();
        int len;
        boolean space = true;
        void tag(String t) { sb.append(t); }
        void letter(char c) {
            if (c == '&') sb.append("&amp;"); else if (c == '<') sb.append("&lt;"); else if (c == '>') sb.append("&gt;"); else sb.append(c);
            if (TextIndex.ws(c)) { if (!space) len++; space = true; } else { len++; space = false; }
        }
    }

    private Set<Integer> begun;
    private int linkIds;

    /** The number a link is printed on, or nothing where it is words. */
    private static String called(PdfLinks.Link k, List<Item> on, float w, float h) {
        StringBuilder sb = new StringBuilder();
        for (Item i : on) {
            if (!(i instanceof Line)) continue;
            Line l = (Line) i;
            for (int q = 0; q + 3 < k.boxes.length; q += 4) {
                if (k.boxes[q + 1] * h > l.y || k.boxes[q + 3] * h < l.y - l.size * 0.7f) continue;
                for (int c = 0; c < l.text.length(); c++) { float at = (l.xs[c] + l.xs[c + 1]) / 2 / w; if (at > k.boxes[q] && at < k.boxes[q + 2]) sb.append(l.text.charAt(c)); }
            }
            if (sb.length() > 12) return "";
        }
        String s = sb.toString().replaceAll("[\\[\\]() .,]", "");
        return s.matches("[0-9]{1,3}") ? s : "";
    }

    private static boolean numbered(Line l, String n) { return l.text.matches("[\\[(]?" + n + "([^0-9].*)?"); }

    private void write(List<Block> blocks) {
        // where links lead
        Map<PdfLinks.Link, Item> to = new IdentityHashMap<>();
        Map<Integer, List<Item>> on = new HashMap<>();
        for (Block b : blocks) for (Item i : b.lines) { if (!on.containsKey(i.page)) on.put(i.page, new ArrayList<Item>()); on.get(i.page).add(i); }
        for (int p = 0; p < pages.size(); p++) for (PdfLinks.Link k : ink.file.on(p)) {
            if (k.url != null || k.page < 0 || !on.containsKey(k.page)) continue;
            Item best = null;
            float y = k.y * h[k.page];
            for (Item i : on.get(k.page)) { float at = i instanceof Line ? ((Line) i).y : i.y1; if (at > y + 2 && (best == null || at < (best instanceof Line ? ((Line) best).y : best.y1) - 1)) best = i; }
            if (best == null) best = on.get(k.page).get(0);
            // the number of a note leads to the note with that number, also where the file points a little beside it
            String n = on.containsKey(p) ? called(k, on.get(p), w[p], h[p]) : "";
            if (n.length() > 0 && !(best instanceof Line && numbered((Line) best, n))) {
                float near = h[k.page] * 0.2f;
                Item found = null;
                for (Item i : on.get(k.page)) if (i instanceof Line && numbered((Line) i, n) && Math.abs(((Line) i).y - y) < near) { near = Math.abs(((Line) i).y - y); found = i; }
                if (found != null) best = found;
            }
            if (best.ids == null) { best.ids = new ArrayList<>(); best.ids.add("lk" + linkIds++); }
            to.put(k, best);
        }
        for (Object[] e : entries) {
            Item i = (Item) e[2];
            if (i == null) continue;                 // it led out of this PDF
            Toc t = new Toc();
            t.title = (String) e[0]; t.depth = (Integer) e[1]; t.sec = i.sec; t.frag = "h" + toc.size();
            if (i.ids == null) i.ids = new ArrayList<>();
            i.ids.add(t.frag);
            toc.add(t);
        }
        begun = new HashSet<>();
        Arrays.fill(pageSec, -1);
        Set<String> noteIds = new HashSet<>();
        for (Block b : blocks) if (b.kind == NOTE && b.note != null && !b.note.isEmpty()) noteIds.add(id(b));
        for (int from = 0; from < blocks.size(); ) {
            int sec = blocks.get(from).lines.get(0).sec, end = from;
            while (end < blocks.size() && blocks.get(end).lines.get(0).sec == sec) end++;
            Out o = new Out();
            List<Block> notes = new ArrayList<>();
            for (Block b : blocks.subList(from, end)) if (b.kind == NOTE) notes.add(b); else block(o, b, to, noteIds);
            if (!notes.isEmpty()) {
                o.tag("<hr class=\"fl-end\">\n");
                for (Block b : notes) block(o, b, to, noteIds);
            }
            o.s.html = o.sb.toString();
            o.s.length = o.len;
            sections.add(o.s);
            from = end;
        }
        // an empty page is where the next one begins
        int sec = Math.max(0, sections.size() - 1), off = sections.isEmpty() ? 0 : sections.get(sec).length;
        for (int p = pageSec.length - 1; p >= 0; p--) if (pageSec[p] >= 0) { sec = pageSec[p]; off = pageOff[p]; } else { pageSec[p] = sec; pageOff[p] = off; }
    }

    private static String id(Block b) {
        StringBuilder sb = new StringBuilder("fn").append(b.lines.get(0).page + 1).append('_');
        for (char c : b.note.toCharArray()) if (Character.isDigit(c)) sb.append(c); else sb.append((int) c).append('x');
        return sb.toString();
    }

    private void anchors(Out o, Item i) {
        if (begun.add(i.page)) {
            pageSec[i.page] = i.sec; pageOff[i.page] = o.len;
            o.tag("<span id=\"pg" + (i.page + 1) + "\"></span>");
        }
        if (i.ids != null) for (String s : i.ids) o.tag("<span id=\"" + s + "\"></span>");
    }

    private void block(Out o, Block b, Map<PdfLinks.Link, Item> to, Set<String> noteIds) {
        if (b.kind == PIC) {
            Pic q = (Pic) b.lines.get(0);
            float wide = q.of > 0.9f ? 1 : Math.max(q.of, 0.12f);
            o.tag("<p class=\"fl-pic\">");
            anchors(o, q);
            o.tag(String.format(Locale.ROOT, "<img src=\"https://folio.local/__pdf/%d/%.1f_%.1f_%.1f_%.1f%s\" alt=\"%s\" width=\"%d\" height=\"%d\" style=\"width:%d%%\"%s></p>\n", q.page, q.x0, q.y0, q.x1, q.y1, q.photo ? ".jpg" : ".png",
                    q.table ? "Table" : "Picture", Math.round((q.x1 - q.x0) * 2), Math.round((q.y1 - q.y0) * 2), Math.round(wide * 100), q.photo ? "" : " class=\"folio-ink\""));
            o.letter('\n');
            o.sb.setLength(o.sb.length() - 1);
            return;
        }
        Line f = b.first();
        if (b.kind == HEAD) o.tag("<h" + b.level + (b.center ? " class=\"fl-mid\"" : "") + ">");
        else if (b.kind == CODE) o.tag("<pre>");
        else if (b.kind == NOTE) o.tag("<p class=\"fl-note\"" + (b.note.isEmpty() ? "" : " id=\"" + id(b) + "\"") + ">");
        else if (b.kind == LIST) o.tag("<p class=\"fl-li" + (f.x0 > b.left + f.size * 1.6f ? " fl-in" : "") + "\">");
        else if (f.entry) o.tag("<p class=\"fl-toc" + (f.x0 > b.left + f.size * 0.7f ? " fl-in" : "") + "\">");
        else o.tag("<p" + (b.center ? " class=\"fl-mid\"" : b.inset ? " class=\"fl-in\"" : b.kind == LINES ? " class=\"fl-lines\"" : f.size < body * 0.9f ? " class=\"fl-small\"" : "") + ">");
        for (int i = 0; i < b.lines.size(); i++) {
            Line l = (Line) b.lines.get(i), next = i + 1 < b.lines.size() ? (Line) b.lines.get(i + 1) : null;
            int n = l.text.length();
            char end = n > 0 ? l.text.charAt(n - 1) : ' ';
            boolean join = false;
            if (next != null && b.kind != CODE && b.kind != LINES && n > 1) {
                char c = next.text.charAt(0);
                if (end == '\u00ad') { join = true; n--; }
                else if ((end == '-' || end == '\u2010') && Character.isLetterOrDigit(l.text.charAt(n - 2)) && Character.isLetterOrDigit(c)) { join = true; if (!Character.isLetter(c) || !Character.isLetter(l.text.charAt(n - 2))) { /* 1914-1918 keeps it */ } else if (Character.isLowerCase(c) ? !hyphenStays(l.text, next.text) : together(l.text, next.text)) n--; }
                else join = cjk(end) && cjk(c) || end == '\u2014' && c != ' ' || c == '\u2014';
            }
            if (b.kind == CODE) {
                float one = letter(l), from = 1e9f;
                for (Item x : b.lines) if (x.page == l.page) from = Math.min(from, x.x0);
                for (int k = Math.min(60, Math.round((l.x0 - from) / one)); k > 0; k--) o.letter(' ');
            }
            line(o, l, n, b, to, noteIds);
            if (next == null) break;
            if (b.kind == CODE) { o.letter('\n'); if (next.page == l.page && next.y - l.y > l.size * lead * 1.7f) o.letter('\n'); }
            else if (b.kind == LINES) { o.tag("<br>"); o.letter('\n'); }
            else if (!join) o.letter(' ');
        }
        o.tag(b.kind == HEAD ? "</h" + b.level + ">" : b.kind == CODE ? "</pre>" : "</p>");
        o.letter('\n');
    }

    private static boolean cjk(char c) { return c >= 0x2e80 && c < 0xa000 || c >= 0xf900 && c < 0xfb00 || c >= 0xff00 && c < 0xffef; }

    /** A word cut at the end of a line: is its hyphen its own (well-known), or only there for the cut? */
    private boolean hyphenStays(String a, String b) {
        int k = a.length() - 1;
        while (k > 0 && (Character.isLetter(a.charAt(k - 1)) || a.charAt(k - 1) == '-' || a.charAt(k - 1) == '\u2019')) k--;
        int e = 0;
        while (e < b.length() && (Character.isLetter(b.charAt(e)) || b.charAt(e) == '\u2019' || b.charAt(e) == '-' && e + 1 < b.length())) e++;
        String x = a.substring(k, a.length() - 1).toLowerCase(Locale.ROOT), y = b.substring(0, e).toLowerCase(Locale.ROOT);
        int whole = words.containsKey(x + y) ? words.get(x + y) : 0, cut = words.containsKey(x + "-" + y) ? words.get(x + "-" + y) : 0;
        if (cut > whole || !cuts && whole == 0) return true;
        if (a.charAt(a.length() - 1) == '\u2010') return false;           // only ever set by a program that cuts words
        if (whole > 0) return false;
        if (y.indexOf('-') > 0) return words.containsKey(x);
        if (x.indexOf('-') >= 0) return false;
        // never seen elsewhere: two words that each stand alone in this PDF, neither of them a mere ending
        return x.length() > 3 && y.length() > 3 && !y.matches("able|ably|less|ness|ship|work|works|time|times|hood|like|ward|wards|wise|side|self|selves|fully|over|ever|thing|body|where|what|land|ment|most|ings|ally") && words.containsKey(x) && words.containsKey(y) && words.get(x) + words.get(y) > 4;
    }

    /** "Trace-" and "Monkey": elsewhere it is written TraceMonkey. */
    private boolean together(String a, String b) {
        String x = a.substring(a.lastIndexOf(' ') + 1, a.length() - 1).toLowerCase(Locale.ROOT), y = b.split("[^\\p{L}]", 2)[0].toLowerCase(Locale.ROOT);
        return words.containsKey(x + y) && !words.containsKey(x + "-" + y);
    }

    private void line(Out o, Line l, int n, Block b, Map<PdfLinks.Link, Item> to, Set<String> noteIds) {
        anchors(o, l);
        Piece p = new Piece();
        p.page = l.page; p.y0 = l.y - l.size * 0.78f; p.y1 = l.y + l.size * 0.24f;
        p.off = o.len;
        p.xs = Arrays.copyOf(l.xs, n + 1);
        // links and notes, letter by letter
        String[] href = new String[n];
        List<PdfLinks.Link> links = ink.file.on(l.page);
        for (PdfLinks.Link k : links) {
            String h = k.url != null ? k.url : to.containsKey(k) ? "https://folio.local/__doc/" + to.get(k).sec + ".html#" + to.get(k).ids.get(0) : null;
            if (h == null || k.url != null && !k.url.matches("(?i)(https?|mailto):.*")) continue;
            for (int q = 0; q + 3 < k.boxes.length; q += 4) {
                float mid = (l.y - l.size * 0.3f) / this.h[l.page];
                if (mid < k.boxes[q + 1] || mid > k.boxes[q + 3]) continue;
                // all of a cover can be a link: as text it would open at every tap
                if ((k.boxes[q + 3] - k.boxes[q + 1]) * this.h[l.page] > l.size * 5 && (k.boxes[q + 2] - k.boxes[q]) > 0.5f) continue;
                for (int i = 0; i < n; i++) { float x = (l.xs[i] + l.xs[i + 1]) / 2 / w[l.page]; if (x > k.boxes[q] && x < k.boxes[q + 2]) href[i] = h; }
            }
        }
        if (b.kind != NOTE && b.kind != CODE) for (int[] c : calls(l)) {
            if (c[1] > n || href[c[0]] != null && !href[c[0]].startsWith("https://folio.local/")) continue;
            Block x = new Block();
            x.note = l.text.substring(c[0], c[1]);
            x.lines.add(l);
            String id = id(x);
            if (noteIds.contains(id)) for (int i = c[0]; i < c[1]; i++) { href[i] = "#" + id; l.style[i] |= SUP; }
        }
        byte skip = b.kind == HEAD ? (byte) (BOLD | MONO) : b.kind == CODE ? (byte) (MONO | SUP | SUB) : 0;
        String at = null;
        byte st = 0;
        for (int i = 0; i <= n; i++) {
            byte s = i == n ? 0 : (byte) (l.style[i] & ~skip);
            String hr = i == n ? null : href[i];
            if (s != st || !Objects.equals(hr, at)) {
                close(o, st);
                if (!Objects.equals(hr, at)) { if (at != null) o.tag("</a>"); if (hr != null) o.tag("<a href=\"" + Md.esc(hr).replace("\"", "&quot;") + "\">"); at = hr; }
                if ((s & BOLD) != 0) o.tag("<b>");
                if ((s & ITALIC) != 0) o.tag("<i>");
                if ((s & MONO) != 0) o.tag("<code>");
                if ((s & SUP) != 0) o.tag("<sup>");
                if ((s & SUB) != 0) o.tag("<sub>");
                st = s;
            }
            if (i == n) break;
            o.letter(l.text.charAt(i));
            // the empty places inside a line of code
            if (b.kind == CODE && l.text.charAt(i) == ' ') for (int k = Math.min(60, Math.round((l.xs[i + 1] - l.xs[i]) / letter(l)) - 1); k > 0; k--) o.letter(' ');
        }
        o.s.pieces.add(p);
    }

    /** How wide a letter is in a line where all are equally wide. */
    private static float letter(Line l) {
        float[] d = new float[l.text.length()];
        for (int i = 0; i < d.length; i++) d[i] = l.xs[i + 1] - l.xs[i];
        Arrays.sort(d);
        return Math.max(1, d[d.length / 2]);
    }

    private static void close(Out o, byte s) {
        if ((s & SUB) != 0) o.tag("</sub>");
        if ((s & SUP) != 0) o.tag("</sup>");
        if ((s & MONO) != 0) o.tag("</code>");
        if ((s & ITALIC) != 0) o.tag("</i>");
        if ((s & BOLD) != 0) o.tag("</b>");
    }

    // ---------------- 6. from the text to the page and back ----------------
    /** Where a place in the text stands on the pages: the page, and how far down in points. */
    float[] onPage(int sec, int off) {
        if (sections.isEmpty()) return new float[]{0, 0};
        sec = Math.max(0, Math.min(sections.size() - 1, sec));
        Piece best = null;
        for (Piece p : sections.get(sec).pieces) if (p.off + p.len() > off) { best = p; break; }
        int page = 0;
        for (int i = 0; i < pageSec.length; i++) if (pageSec[i] < sec || pageSec[i] == sec && pageOff[i] <= off) page = i;
        // a page that is all picture has no lines, and the next line is on a later one
        if (best == null || best.page > page) return new float[]{page, 0};
        return new float[]{best.page, Math.max(0, best.y0)};
    }

    /** The place in the text for a place on the pages: the section and the letter. */
    int[] inText(int page, float y) {
        if (pageSec.length == 0) return new int[]{0, 0};
        page = Math.max(0, Math.min(pageSec.length - 1, page));
        int[] last = null;
        if (y > 1) for (int s = Math.max(0, pageSec[page] - 1); s < sections.size() && s <= pageSec[page] + 1; s++)
            for (Piece p : sections.get(s).pieces) if (p.page == page && (s > pageSec[page] || p.off >= pageOff[page])) { last = new int[]{s, p.off}; if (p.y1 > y + 1) return last; }
        if (last != null) return last;      // below the last line of the page
        return new int[]{pageSec[page], pageOff[page]};
    }

    /** A marked passage on one page: the boxes of its lines, and its words with the page's own line ends. */
    static final class Mark { int page; float[] rects; String raw; }

    /** Where the letters from a to b of a section are printed, page by page. */
    List<Mark> marks(int sec, int a, int b, String text) {
        List<Mark> out = new ArrayList<>();
        if (sec < 0 || sec >= sections.size()) return out;
        Mark m = null;
        StringBuilder raw = new StringBuilder();
        int end = 0;
        for (Piece p : sections.get(sec).pieces) {
            int from = Math.max(a, p.off) - p.off, to = Math.min(b, p.off + p.len()) - p.off;
            if (from >= to) continue;
            while (from < to && text.charAt(p.off + from) == ' ') from++;
            while (to > from && text.charAt(p.off + to - 1) == ' ') to--;
            if (from >= to) continue;
            float x0 = 1e9f, x1 = -1e9f;
            for (int i = from; i < to; i++) { x0 = Math.min(x0, Math.min(p.xs[i], p.xs[i + 1])); x1 = Math.max(x1, Math.max(p.xs[i], p.xs[i + 1])); }
            if (m == null || m.page != p.page) {
                if (m != null) { m.raw = raw.toString(); raw.setLength(0); }
                m = new Mark();
                m.page = p.page; m.rects = new float[0];
                out.add(m);
            } else raw.append(end == p.off && Character.isLetter(text.charAt(p.off)) && Character.isLetter(text.charAt(end - 1)) ? "-\r\n" : "\r\n");
            m.rects = Arrays.copyOf(m.rects, m.rects.length + 4);
            int k = m.rects.length - 4;
            m.rects[k] = x0; m.rects[k + 1] = p.y0; m.rects[k + 2] = x1; m.rects[k + 3] = p.y1;
            raw.append(text, p.off + from, p.off + to);
            end = p.off + p.len();
        }
        if (m != null) m.raw = raw.toString();
        return out;
    }

    /** For a passage that is nowhere on the pages, such as the dots of a contents list: the word next to it, or else the line it would be on. */
    List<Mark> beside(int sec, int a, int b, String text) {
        if (sections.isEmpty()) return new ArrayList<>();
        sec = Math.max(0, Math.min(sections.size() - 1, sec));
        int from = -1, to = -1, near = Integer.MAX_VALUE;
        for (Piece p : sections.get(sec).pieces) {
            int x = p.off, z = Math.min(text.length(), p.off + p.len());
            while (x < z && text.charAt(x) == ' ') x++;
            while (z > x && text.charAt(z - 1) == ' ') z--;
            int away = z <= a ? a - z : x >= b ? x - b : 0;
            if (x >= z || away >= near) continue;
            near = away;
            int c = Math.max(x, Math.min(z - 1, a));
            while (c > x && text.charAt(c) == ' ') c--;
            for (from = c; from > x && text.charAt(from - 1) != ' '; ) from--;
            for (to = c + 1; to < z && text.charAt(to) != ' '; ) to++;
        }
        if (from >= 0) { List<Mark> l = marks(sec, from, to, text); if (!l.isEmpty()) return l; }
        float[] at = onPage(sec, a);
        Mark m = new Mark();
        m.page = Math.max(0, Math.min(w.length - 1, (int) at[0]));
        m.raw = "";
        m.rects = new float[]{0, at[1], w[m.page], at[1] + 12};
        return new ArrayList<>(Collections.singletonList(m));
    }

    /** The passage under some boxes on a page: section, from, to. Null when nothing there became text. */
    int[] under(int page, float[] boxes) {
        int[] r = null;
        for (int s = 0; s < sections.size(); s++) {
            for (Piece p : sections.get(s).pieces) {
                if (p.page != page) continue;
                float mid = (p.y0 + p.y1) / 2;
                for (int i = 0; i + 3 < boxes.length; i += 4) {
                    float tall = boxes[i + 3] - boxes[i + 1], m2 = (boxes[i + 1] + boxes[i + 3]) / 2;
                    if (!(mid > boxes[i + 1] && mid < boxes[i + 3] && (m2 > p.y0 && m2 < p.y1 || tall > (p.y1 - p.y0) * 2))) continue;
                    for (int c = 0; c < p.len(); c++) {
                        float x = (p.xs[c] + p.xs[c + 1]) / 2;
                        if (x < boxes[i] || x > boxes[i + 2]) continue;
                        if (r == null) r = new int[]{s, p.off + c, p.off + c + 1};
                        else { r[1] = Math.min(r[1], p.off + c); r[2] = Math.max(r[2], p.off + c + 1); }
                    }
                }
            }
            if (r != null) return r;
        }
        return null;
    }

    // ---------------- 7. kept, so that it is made only once ----------------
    void write(DataOutputStream o) throws IOException {
        o.writeInt(0x464c4f00 + VERSION);
        o.writeInt(w.length);
        for (int i = 0; i < w.length; i++) { o.writeFloat(w[i]); o.writeFloat(h[i]); o.writeInt(pageSec[i]); o.writeInt(pageOff[i]); text(o, labels[i]); }
        o.writeInt(withWords); o.writeInt(asPicture); o.writeBoolean(indented);
        o.writeInt(sections.size());
        for (Section s : sections) {
            text(o, s.html); o.writeInt(s.length); o.writeInt(s.pieces.size());
            for (Piece p : s.pieces) { o.writeInt(p.off); o.writeInt(p.page); o.writeFloat(p.y0); o.writeFloat(p.y1); o.writeInt(p.xs.length); for (float x : p.xs) o.writeShort(Math.round(Math.max(-3000, Math.min(3000, x)) * 10)); }
        }
        o.writeInt(toc.size());
        for (Toc t : toc) { text(o, t.title); text(o, t.frag); o.writeInt(t.depth); o.writeInt(t.sec); }
        o.writeInt(VERSION);
    }

    static PdfFlow read(DataInputStream in) throws IOException {
        if (in.readInt() != 0x464c4f00 + VERSION) throw new IOException("another version");
        PdfFlow f = new PdfFlow(null);
        int n = many(in);
        f.w = new float[n]; f.h = new float[n]; f.pageSec = new int[n]; f.pageOff = new int[n]; f.labels = new String[n];
        for (int i = 0; i < n; i++) { f.w[i] = in.readFloat(); f.h[i] = in.readFloat(); f.pageSec[i] = in.readInt(); f.pageOff[i] = in.readInt(); f.labels[i] = text(in); }
        f.withWords = in.readInt(); f.asPicture = in.readInt(); f.indented = in.readBoolean();
        for (int i = many(in); i > 0; i--) {
            Section s = new Section();
            s.html = text(in); s.length = in.readInt();
            for (int k = many(in); k > 0; k--) {
                Piece p = new Piece();
                p.off = in.readInt(); p.page = in.readInt(); p.y0 = in.readFloat(); p.y1 = in.readFloat();
                p.xs = new float[many(in)];
                for (int x = 0; x < p.xs.length; x++) p.xs[x] = in.readShort() / 10f;
                s.pieces.add(p);
            }
            f.sections.add(s);
        }
        for (int i = many(in); i > 0; i--) { Toc t = new Toc(); t.title = text(in); t.frag = text(in); t.depth = in.readInt(); t.sec = in.readInt(); f.toc.add(t); }
        if (in.readInt() != VERSION) throw new IOException("cut off");
        return f;
    }

    private static int many(DataInputStream in) throws IOException { int n = in.readInt(); if (n < 0 || n > 5000000) throw new IOException("damaged"); return n; }

    private static void text(DataOutputStream o, String s) throws IOException {
        if (s == null) { o.writeInt(-1); return; }
        byte[] b = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        o.writeInt(b.length); o.write(b);
    }

    private static String text(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0) return null;
        if (n > 50000000) throw new IOException("damaged");
        byte[] b = new byte[n];
        in.readFully(b);
        return new String(b, java.nio.charset.StandardCharsets.UTF_8);
    }
}
