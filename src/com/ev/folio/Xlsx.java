package com.ev.folio;

import com.ev.folio.Ooxml.X;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.xmlpull.v1.XmlPullParser;

/** Excel (.xlsx) → one scrollable grid per sheet, with number formats, merges, frozen panes, charts and pictures. */
final class Xlsx {
    static final int MAX_ROWS = 3000, MAX_COLS = 160, MAX_CELLS = 160000;
    static final double PX_EM = 14.67, EMU_EM = 9525 * PX_EM;

    final ZipFile z;
    final String wbPath;
    final Map<String, Ooxml.Rel> rels;
    final Ooxml.Theme theme;
    boolean date1904;
    final List<String> shared = new ArrayList<>();
    final Map<Integer, String> numFmts = new HashMap<>();

    static final class Xf { int numFmt, font, fill; String h = "general", v = "bottom"; boolean wrap; int indent; }
    final List<Xf> xfs = new ArrayList<>();
    static final class Font { boolean b, i, u, s; double sz = 11; Integer color; }
    final List<Font> fonts = new ArrayList<>();
    final List<Integer> fills = new ArrayList<>();
    double baseSz = 11;

    static final class SheetRef { String name, path; }
    final List<SheetRef> sheets = new ArrayList<>();
    int totalCells;

    Xlsx(ZipFile z) {
        this.z = z;
        wbPath = Ooxml.mainPart(z, "xl/workbook.xml");
        rels = Ooxml.rels(z, wbPath);
        Ooxml.Rel t = Ooxml.relOfType(rels, "/theme");
        theme = t != null ? Ooxml.theme(z, t.target) : new Ooxml.Theme();
    }

    Office.Doc convert() throws Exception {
        X wb = Ooxml.parse(z, wbPath);
        if (wb == null) throw new java.io.IOException("no workbook");
        X pr = wb.c("workbookPr");
        if (pr != null) { String d = pr.attr("date1904", "0"); date1904 = d.equals("1") || d.equals("true"); }
        X sh = wb.c("sheets");
        if (sh != null) for (X s : sh.cs("sheet")) {
            String state = s.attr("state", "visible");
            if (!state.equals("visible")) continue;
            Ooxml.Rel r = rels.get(s.attr("r:id", ""));
            if (r == null || z.getEntry(r.target) == null) continue;
            SheetRef ref = new SheetRef();
            ref.name = s.attr("name", "Sheet");
            ref.path = r.target;
            sheets.add(ref);
        }
        Ooxml.Rel ss = Ooxml.relOfType(rels, "/sharedStrings");
        if (ss != null) loadShared(ss.target);
        Ooxml.Rel st = Ooxml.relOfType(rels, "/styles");
        if (st != null) loadStyles(st.target);
        Office.Doc doc = new Office.Doc();
        for (int i = 0; i < sheets.size(); i++) {
            Office.Section sec = new Office.Section();
            sec.cls = "folio-sheet";
            try { sec.html = sheet(i); } catch (Exception e) { sec.html = tabs(i) + "<p class=\"sheet-msg\">Couldn't read this sheet.</p>"; }
            doc.sections.add(sec);
            Office.Toc t = new Office.Toc();
            t.title = sheets.get(i).name; t.sec = i;
            doc.toc.add(t);
        }
        return doc;
    }

    // ---------------- shared strings & styles ----------------
    void loadShared(String path) throws Exception {
        ZipEntry e = z.getEntry(path);
        if (e == null) return;
        try (InputStream in = z.getInputStream(e)) {
            XmlPullParser p = Ooxml.parser(in);
            StringBuilder si = null, t = null;
            boolean rph = false;
            int ev;
            while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    String n = p.getName();
                    if (n.equals("si")) si = new StringBuilder();
                    else if (n.equals("rPh")) rph = true;
                    else if (n.equals("t") && si != null && !rph) t = new StringBuilder();
                } else if (ev == XmlPullParser.TEXT) {
                    if (t != null) t.append(p.getText());
                } else if (ev == XmlPullParser.END_TAG) {
                    String n = p.getName();
                    if (n.equals("t") && t != null) { si.append(t); t = null; }
                    else if (n.equals("rPh")) rph = false;
                    else if (n.equals("si") && si != null) { shared.add(si.toString()); si = null; }
                }
            }
        }
    }

    static final int[] INDEXED = {
            0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF,
            0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF,
            0x800000, 0x008000, 0x000080, 0x808000, 0x800080, 0x008080, 0xC0C0C0, 0x808080,
            0x9999FF, 0x993366, 0xFFFFCC, 0xCCFFFF, 0x660066, 0xFF8080, 0x0066CC, 0xCCCCFF,
            0x000080, 0xFF00FF, 0xFFFF00, 0x00FFFF, 0x800080, 0x800000, 0x008080, 0x0000FF,
            0x00CCFF, 0xCCFFFF, 0xCCFFCC, 0xFFFF99, 0x99CCFF, 0xFF99CC, 0xCC99FF, 0xFFCC99,
            0x3366FF, 0x33CCCC, 0x99CC00, 0xFFCC00, 0xFF9900, 0xFF6600, 0x666699, 0x969696,
            0x003366, 0x339966, 0x003300, 0x333300, 0x993300, 0x993366, 0x333399, 0x333333};

    Integer color(X c) {
        if (c == null || "1".equals(c.attr("auto"))) return null;
        Integer col = null;
        if (c.attr("rgb") != null) col = Ooxml.hex(c.attr("rgb"));
        else if (c.attr("theme") != null) {
            String[] k = {"lt1", "dk1", "lt2", "dk2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink"};
            int i = c.num("theme", 1);
            if (i >= 0 && i < k.length) col = theme.colors.get(k[i]);
        } else if (c.attr("indexed") != null) {
            int i = c.num("indexed", 64);
            if (i >= 0 && i < INDEXED.length) col = 0xFF000000 | INDEXED[i];
        }
        if (col == null) return null;
        col |= 0xFF000000;
        String tint = c.attr("tint");
        if (tint != null) {
            try {
                double t = Double.parseDouble(tint);
                float[] hsl = Ooxml.rgbToHsl((col >> 16) & 255, (col >> 8) & 255, col & 255);
                hsl[2] = (float) (t < 0 ? hsl[2] * (1 + t) : hsl[2] * (1 - t) + t);
                col = 0xFF000000 | Ooxml.hslToRgb(hsl);
            } catch (Exception ignored) {}
        }
        return col;
    }

    void loadStyles(String path) {
        X s = Ooxml.parse(z, path);
        if (s == null) return;
        X nf = s.c("numFmts");
        if (nf != null) for (X f : nf.cs("numFmt")) numFmts.put(f.num("numFmtId", -1), f.attr("formatCode", "General"));
        X fs = s.c("fonts");
        if (fs != null) for (X f : fs.cs("font")) {
            Font ft = new Font();
            ft.b = f.on("b"); ft.i = f.on("i"); ft.s = f.on("strike");
            X u = f.c("u");
            ft.u = u != null && !"none".equals(u.attr("val", "single"));
            X sz = f.c("sz");
            if (sz != null) try { ft.sz = Double.parseDouble(sz.attr("val", "11")); } catch (Exception ignored) {}
            ft.color = color(f.c("color"));
            fonts.add(ft);
        }
        if (!fonts.isEmpty()) baseSz = fonts.get(0).sz;
        X fl = s.c("fills");
        if (fl != null) for (X f : fl.cs("fill")) {
            Integer c = null;
            X pf = f.c("patternFill");
            if (pf != null) {
                String type = pf.attr("patternType", "none");
                if (!type.equals("none") && !type.equals("gray125") && !type.equals("gray0625")) c = color(pf.c("fgColor"));
                if (c == null && !type.equals("none") && !type.startsWith("gray")) c = color(pf.c("bgColor"));
            }
            X gf = f.c("gradientFill");
            if (gf != null) { X stop = gf.c("stop"); if (stop != null) c = color(stop.c("color")); }
            fills.add(c);
        }
        X cx = s.c("cellXfs");
        if (cx != null) for (X x : cx.cs("xf")) {
            Xf f = new Xf();
            f.numFmt = x.num("numFmtId", 0);
            f.font = x.num("fontId", 0);
            f.fill = x.num("fillId", 0);
            X al = x.c("alignment");
            if (al != null) {
                f.h = al.attr("horizontal", "general");
                f.v = al.attr("vertical", "bottom");
                String w = al.attr("wrapText", "0");
                f.wrap = w.equals("1") || w.equals("true");
                f.indent = al.num("indent", 0);
            }
            xfs.add(f);
        }
    }

    String fmtCode(int id) {
        String c = numFmts.get(id);
        return c != null ? c : builtin(id);
    }

    // ---------------- sheet ----------------
    static final class Cell { int s; String t, v, f, is; }
    static final class Anchor { int c1, r1, c2, r2; long dx1, dy1, dx2, dy2, cx, cy; boolean one; String html, chart; }

    static int colIndex(String ref) {
        int c = 0, i = 0;
        while (i < ref.length() && Character.isLetter(ref.charAt(i))) { c = c * 26 + (Character.toUpperCase(ref.charAt(i)) - 'A' + 1); i++; }
        return c;
    }

    static int rowIndex(String ref) {
        int i = 0;
        while (i < ref.length() && Character.isLetter(ref.charAt(i))) i++;
        try { return Integer.parseInt(ref.substring(i).replace("$", "")); } catch (Exception e) { return 0; }
    }

    static String colName(int c) {
        StringBuilder sb = new StringBuilder();
        while (c > 0) { int m = (c - 1) % 26; sb.insert(0, (char) ('A' + m)); c = (c - 1) / 26; }
        return sb.toString();
    }

    String tabs(int cur) {
        if (sheets.size() < 2) return "";
        StringBuilder o = new StringBuilder("<nav class=\"sheettabs\">");
        for (int i = 0; i < sheets.size(); i++)
            o.append("<a href=\"").append(i).append(".html\" data-n=\"").append(Ooxml.esc(sheets.get(i).name)).append('"').append(i == cur ? " class=\"on\"" : "").append("></a>");
        return o.append("</nav>\n").toString();
    }

    String sheet(int index) throws Exception {
        SheetRef ref = sheets.get(index);
        TreeMap<Integer, TreeMap<Integer, Cell>> rows = new TreeMap<>();
        Map<Integer, double[]> rowInfo = new HashMap<>();   // {height pt or -1, hidden}
        List<double[]> cols = new ArrayList<>();             // {min, max, width, hidden}
        List<int[]> merges = new ArrayList<>();
        Map<String, String[]> links = new HashMap<>();
        int xSplit = 0, ySplit = 0, farRow = 0, farCol = 0, cutRow = 0;     // the furthest cell with something in it, and the row where the space ran out
        boolean grid = !ref.path.contains("/chartsheets/");
        double defW = 8.43, defH = 15;
        ZipEntry e = z.getEntry(ref.path);
        try (InputStream in = z.getInputStream(e)) {
            XmlPullParser p = Ooxml.parser(in);
            Cell cur = null;
            int curRow = 0, curCol = 0;
            StringBuilder text = null;
            String inEl = null;
            boolean inIs = false, rph = false;
            int ev;
            while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    String n = p.getName();
                    switch (n) {
                        case "row": {
                            String r = p.getAttributeValue(null, "r");
                            curRow = r != null ? parseInt(r, curRow + 1) : curRow + 1;
                            curCol = 0;
                            String ht = p.getAttributeValue(null, "ht"), hid = p.getAttributeValue(null, "hidden"), ch = p.getAttributeValue(null, "customHeight");
                            boolean hidden = "1".equals(hid) || "true".equals(hid);
                            double h = ht != null && ("1".equals(ch) || "true".equals(ch) || Math.abs(parseDouble(ht, defH) - defH) > 0.6) ? parseDouble(ht, -1) : -1;
                            if (hidden || h > 0) rowInfo.put(curRow, new double[]{h, hidden ? 1 : 0});
                            break;
                        }
                        case "c": {
                            cur = new Cell();
                            String r = p.getAttributeValue(null, "r");
                            curCol = r != null ? colIndex(r) : curCol + 1;
                            cur.s = parseInt(p.getAttributeValue(null, "s"), 0);
                            cur.t = p.getAttributeValue(null, "t");
                            break;
                        }
                        case "v": case "f": text = new StringBuilder(); inEl = n; break;
                        case "is": inIs = true; if (cur != null) cur.is = ""; break;
                        case "rPh": rph = true; break;
                        case "t": if (inIs && !rph) { text = new StringBuilder(); inEl = "t"; } break;
                        case "col": {
                            int a = parseInt(p.getAttributeValue(null, "min"), 1), b = parseInt(p.getAttributeValue(null, "max"), a);
                            String hid = p.getAttributeValue(null, "hidden");
                            cols.add(new double[]{a, Math.min(b, 16384), parseDouble(p.getAttributeValue(null, "width"), defW), "1".equals(hid) || "true".equals(hid) ? 1 : 0});
                            break;
                        }
                        case "mergeCell": {
                            String r = p.getAttributeValue(null, "ref");
                            if (r != null && r.contains(":")) {
                                String[] ab = r.split(":");
                                merges.add(new int[]{rowIndex(ab[0]), colIndex(ab[0]), rowIndex(ab[1]), colIndex(ab[1])});
                            }
                            break;
                        }
                        case "hyperlink": {
                            String r = p.getAttributeValue(null, "ref");
                            String id = null, loc = p.getAttributeValue(null, "location");
                            for (int i = 0; i < p.getAttributeCount(); i++) if (Ooxml.attrName(p, i).equals("r:id")) id = p.getAttributeValue(i);
                            if (r == null) break;
                            String[] ab = r.replace("$", "").split(":"), to = {id, loc};
                            links.put(ab[0], to);
                            if (ab.length < 2) break;
                            // a link over several cells works in each of them
                            int r1 = rowIndex(ab[0]), r2 = Math.min(rowIndex(ab[1]), MAX_ROWS), c1 = colIndex(ab[0]), c2 = Math.min(colIndex(ab[1]), MAX_COLS);
                            if ((long) (r2 - r1 + 1) * (c2 - c1 + 1) <= 5000) for (int y = r1; y <= r2; y++) for (int x = c1; x <= c2; x++) links.put(colName(x) + y, to);
                            break;
                        }
                        case "pane": {
                            String state = p.getAttributeValue(null, "state");
                            if (state != null && state.startsWith("frozen")) {
                                xSplit = (int) parseDouble(p.getAttributeValue(null, "xSplit"), 0);
                                ySplit = (int) parseDouble(p.getAttributeValue(null, "ySplit"), 0);
                            }
                            break;
                        }
                        case "sheetView": {
                            String g = p.getAttributeValue(null, "showGridLines");
                            if ("0".equals(g) || "false".equals(g)) grid = false;
                            break;
                        }
                        case "sheetFormatPr": {
                            String w = p.getAttributeValue(null, "defaultColWidth"), bw = p.getAttributeValue(null, "baseColWidth"), h = p.getAttributeValue(null, "defaultRowHeight");
                            if (w != null) defW = parseDouble(w, defW);
                            else if (bw != null) defW = parseDouble(bw, 8) + 0.71;
                            if (h != null) defH = parseDouble(h, 15);
                            break;
                        }
                        default: break;
                    }
                } else if (ev == XmlPullParser.TEXT) {
                    if (text != null) text.append(p.getText());
                } else if (ev == XmlPullParser.END_TAG) {
                    String n = p.getName();
                    if (text != null && n.equals(inEl)) {
                        if (cur != null) {
                            if (n.equals("v")) cur.v = text.toString();
                            else if (n.equals("f")) cur.f = text.toString();
                            else if (n.equals("t")) cur.is = (cur.is == null ? "" : cur.is) + text;
                        }
                        text = null; inEl = null;
                    } else if (n.equals("rPh")) rph = false;
                    else if (n.equals("is")) inIs = false;
                    else if (n.equals("c") && cur != null) {
                        boolean val = cur.v != null || cur.is != null || (cur.f != null && !cur.f.isEmpty());
                        boolean fill = cur.s > 0 && cur.s < xfs.size() && fillOf(xfs.get(cur.s)) != null;
                        if (val) { farRow = Math.max(farRow, curRow); farCol = Math.max(farCol, curCol); }
                        // cells past what is shown aren't kept: they would use up the space of the sheets after this one
                        if (curRow > MAX_ROWS || curCol > MAX_COLS || curCol < 1) { cur = null; continue; }
                        if (val && totalCells >= MAX_CELLS && cutRow == 0) cutRow = curRow;
                        if ((val || fill) && totalCells < MAX_CELLS) {
                            TreeMap<Integer, Cell> row = rows.get(curRow);
                            if (row == null) { row = new TreeMap<>(); rows.put(curRow, row); }
                            row.put(curCol, cur);
                            totalCells++;
                        }
                        cur = null;
                    }
                }
            }
        }
        // drawings (charts, pictures)
        List<Anchor> anchors = drawings(ref.path);

        if (cutRow > 0 && rows.isEmpty()) return tabs(index) + "<p class=\"sheet-msg\">This workbook is too large to show whole, so this sheet is left out.</p>";

        // extent: rows/cols with values, merges touching them (not whole merged columns or rows), drawings
        int maxRow = farRow, maxCol = farCol;
        for (int[] m : merges) if (m[0] <= farRow && m[1] <= farCol) {
            if (m[2] - m[0] < 500) maxRow = Math.max(maxRow, m[2]);
            if (m[3] - m[1] < 200) maxCol = Math.max(maxCol, m[3]);
        }
        for (Anchor a : anchors) { maxRow = Math.max(maxRow, a.r2 + 2); maxCol = Math.max(maxCol, a.c2 + 1); }
        boolean truncRows = maxRow > MAX_ROWS || cutRow > 0, truncCols = maxCol > MAX_COLS;
        if (cutRow > 0) maxRow = Math.max(1, Math.min(maxRow, cutRow - 1));
        maxRow = Math.min(Math.max(maxRow, 1), MAX_ROWS);
        maxCol = Math.min(Math.max(maxCol, 1), MAX_COLS);

        // column widths / visibility
        double[] colW = new double[maxCol + 1];
        boolean[] colHidden = new boolean[maxCol + 1];
        for (int c = 1; c <= maxCol; c++) colW[c] = defW;
        for (double[] cd : cols) for (int c = (int) cd[0]; c <= Math.min(maxCol, (int) cd[1]); c++) { colW[c] = cd[2]; colHidden[c] = cd[3] > 0; }
        List<Integer> visCols = new ArrayList<>();
        for (int c = 1; c <= maxCol; c++) if (!colHidden[c] && colW[c] > 0.05) visCols.add(c);
        int[] visIdx = new int[maxCol + 2];
        Arrays.fill(visIdx, -1);
        for (int i = 0; i < visCols.size(); i++) visIdx[visCols.get(i)] = i;

        // rows to render; long empty stretches collapse (unless pictures need the layout)
        List<Integer> outRows = new ArrayList<>();
        int emptyRun = 0;
        for (int r = 1; r <= maxRow; r++) {
            double[] ri = rowInfo.get(r);
            if (ri != null && ri[1] > 0) continue;
            boolean empty = rows.get(r) == null && !inMerge(merges, r);
            if (empty && anchors.isEmpty()) {
                emptyRun++;
                if (emptyRun == 3) outRows.add(-r);
                if (emptyRun >= 3) continue;
            } else emptyRun = 0;
            outRows.add(r);
        }

        // merges
        Map<Long, int[]> mergeAt = new HashMap<>();
        Set<Long> covered = new HashSet<>();
        Set<Integer> rendered = new HashSet<>();
        for (int r : outRows) if (r > 0) rendered.add(r);
        for (int[] m : merges) {
            if (m[0] > maxRow || m[1] > maxCol) continue;
            int rs = 0, cs = 0;
            for (int r = m[0]; r <= Math.min(m[2], maxRow); r++) if (rendered.contains(r)) rs++;
            for (int c = m[1]; c <= Math.min(m[3], maxCol); c++) if (visIdx[c] >= 0) cs++;
            if (rs == 0 || cs == 0 || !rendered.contains(m[0]) || visIdx[m[1]] < 0) continue;
            mergeAt.put(key(m[0], m[1]), new int[]{rs, cs});
            for (int r = m[0]; r <= Math.min(m[2], maxRow); r++) for (int c = m[1]; c <= Math.min(m[3], maxCol); c++) if (r != m[0] || c != m[1]) covered.add(key(r, c));
        }

        Map<String, Ooxml.Rel> sheetRels = null;
        StringBuilder css = new StringBuilder();
        Map<Integer, String> xfCls = new HashMap<>();
        StringBuilder o = new StringBuilder(64 + totalCells * 28);
        o.append(tabs(index));
        int digits = String.valueOf(maxRow).length();
        double rhW = Math.max(2.1, digits * 0.62 + 1.0);
        double tw = rhW;
        // letters here are a little wider than Excel's: a column whose numbers just don't fit grows by up to half before they get smaller
        double[] wants = new double[maxCol + 1];
        for (Map.Entry<Integer, TreeMap<Integer, Cell>> re : rows.entrySet()) for (Map.Entry<Integer, Cell> ce : re.getValue().entrySet()) {
            int c = ce.getKey();
            if (c < 1 || c > maxCol || visIdx[c] < 0 || !hasValue(ce.getValue()) || mergeAt.containsKey(key(re.getKey(), c))) continue;
            Xf xf = ce.getValue().s >= 0 && ce.getValue().s < xfs.size() ? xfs.get(ce.getValue().s) : null;
            if (xf != null && xf.wrap) continue;
            String[] val = display(ce.getValue(), xf);
            if ("r".equals(val[1])) wants[c] = Math.max(wants[c], ((val[0].length() * 0.56 + 0.62) * PX_EM - 5) / 7.5);
        }
        for (int c = 1; c <= maxCol; c++) if (wants[c] > colW[c] && colW[c] > 3) colW[c] = Math.min(wants[c], colW[c] * 1.5);
        for (int c = 1; c <= maxCol; c++) if (visIdx[c] >= 0) tw += (colW[c] * 7.5 + 5) / PX_EM;
        o.append("<div class=\"sheetbox\"><div class=\"xlwrap\"><table class=\"xl").append(grid ? "" : " nogrid").append("\" style=\"width:").append(Ooxml.f(tw)).append("em\">");
        o.append("<colgroup><col style=\"width:").append(Ooxml.f(rhW)).append("em\">");
        double[] colLeft = new double[maxCol + 2];
        double x = rhW;
        for (int c = 1; c <= maxCol; c++) {
            colLeft[c] = x;
            if (visIdx[c] < 0) continue;
            double w = (colW[c] * 7.5 + 5) / PX_EM;
            o.append("<col style=\"width:").append(Ooxml.f(w)).append("em\">");
            x += w;
        }
        colLeft[maxCol + 1] = x;
        double tableW = x;
        o.append("</colgroup>\n<thead><tr><th class=\"corner\"></th>");
        for (int c : visCols) {
            o.append("<th data-n=\"").append(colName(c)).append('"');
            if (c <= xSplit) o.append(" class=\"fzc\" data-fc=\"").append(visIdx[c]).append('"');
            o.append("></th>");
        }
        o.append("</tr></thead>\n<tbody>\n");
        double defHem = defH * 4 / 3 / PX_EM;
        double headH = 1.55;
        double[] rowTop = new double[maxRow + 2];
        double y = headH;
        for (int r : outRows) {
            if (r < 0) {
                o.append("<tr class=\"skip\"><th data-n=\"⋮\"></th><td colspan=\"").append(Math.max(1, visCols.size())).append("\"></td></tr>\n");
                y += 1.4;
                continue;
            }
            rowTop[r] = y;
            double[] ri = rowInfo.get(r);
            double h = ri != null && ri[0] > 0 ? ri[0] * 4 / 3 / PX_EM : defHem;
            y += h;
            o.append("<tr");
            if (r <= ySplit) o.append(" class=\"fz\"");
            if (ri != null && ri[0] > 0) o.append(" style=\"height:").append(Ooxml.f(h)).append("em\"");
            o.append("><th data-n=\"").append(r).append("\"></th>");
            TreeMap<Integer, Cell> row = rows.get(r);
            for (int c : visCols) {
                long k = key(r, c);
                if (covered.contains(k)) continue;
                Cell cell = row == null ? null : row.get(c);
                int[] span = mergeAt.get(k);
                o.append("<td");
                if (span != null) {
                    if (span[1] > 1) o.append(" colspan=\"").append(span[1]).append('"');
                    if (span[0] > 1) o.append(" rowspan=\"").append(span[0]).append('"');
                }
                if (c <= xSplit) o.append(" data-fc=\"").append(visIdx[c]).append('"');
                if (cell == null) {
                    o.append(c <= xSplit ? " class=\"fzc\"></td>" : "></td>");
                    continue;
                }
                Xf xf = cell.s >= 0 && cell.s < xfs.size() ? xfs.get(cell.s) : null;
                String[] val = display(cell, xf);
                StringBuilder cls = new StringBuilder();
                if (xf != null) {
                    String xc = xfCls.get(cell.s);
                    if (xc == null) { xc = xfClass(cell.s, xf, css); xfCls.put(cell.s, xc); }
                    cls.append(xc);
                }
                String h0 = xf == null ? "general" : xf.h;
                String align = h0.equals("general") ? val[1] : h0.equals("center") || h0.equals("centerContinuous") ? "c" : h0.equals("right") ? "r" : h0.equals("left") ? "" : h0.equals("justify") || h0.equals("distributed") ? "w" : "";
                if (!align.isEmpty()) cls.append(' ').append(align);
                if (xf != null && xf.wrap) cls.append(" w");
                if (xf != null && "top".equals(xf.v)) cls.append(" vt"); else if (xf != null && "center".equals(xf.v)) cls.append(" vm");
                if (val[2] != null) cls.append(' ').append(val[2]);
                boolean leftText = align.isEmpty() && (xf == null || !xf.wrap) && !val[0].isEmpty() && span == null;
                if (leftText) {
                    Cell next = null;
                    for (int c2 = c + 1; c2 <= maxCol; c2++) if (visIdx[c2] >= 0) { next = row.get(c2); break; }
                    if (next == null || !hasValue(next)) cls.append(" ov");
                }
                if (c <= xSplit) cls.append(" fzc");
                if ("r".equals(val[1]) && span == null && (xf == null || !xf.wrap)) {
                    double room = (colW[c] * 7.5 + 5) / PX_EM - 0.6, need = val[0].length() * 0.56;
                    if (need > room && room > 0.5) {
                        double shrink = Math.max(0.62, room / need);
                        val[3] = (val[3] == null ? "" : val[3] + ";") + "font-size:" + Ooxml.f(shrink) + "em";
                    }
                }
                String clsStr = cls.toString().trim();
                if (!clsStr.isEmpty()) o.append(" class=\"").append(clsStr).append('"');
                if (val[3] != null) o.append(" style=\"").append(val[3]).append('"');
                if (xf != null && xf.indent > 0 && align.isEmpty()) o.append(" data-i=\"").append(Math.min(6, xf.indent)).append('"');
                o.append('>');
                String content = Ooxml.esc(val[0]);
                String[] link = links.get(colName(c) + r);
                if (link != null && !val[0].isEmpty()) {
                    if (sheetRels == null) sheetRels = Ooxml.rels(z, ref.path);
                    String href = linkHref(link, sheetRels);
                    if (href != null) content = "<a href=\"" + Ooxml.esc(href) + "\">" + content + "</a>";
                }
                o.append(content).append("</td>");
            }
            o.append("</tr>\n");
        }
        o.append("</tbody></table>");
        // a hidden row has no height: what hangs on it starts where the next row does
        rowTop[maxRow + 1] = y;
        for (int r = maxRow; r >= 1; r--) if (rowTop[r] == 0) rowTop[r] = rowTop[r + 1];
        // drawings, placed over the grid
        for (Anchor a : anchors) {
            if (a.r1 + 1 > maxRow || a.c1 + 1 > maxCol) continue;
            double left = colLeft[a.c1 + 1] + a.dx1 / EMU_EM, top = rowTop[Math.max(1, a.r1 + 1)] + a.dy1 / EMU_EM;
            double w, h;
            if (a.one) { w = a.cx / EMU_EM; h = a.cy / EMU_EM; }
            else {
                int c2 = Math.min(a.c2 + 1, maxCol + 1), r2 = Math.min(a.r2 + 1, maxRow);
                w = colLeft[c2] + a.dx2 / EMU_EM - left;
                h = rowTop[Math.max(1, r2)] + a.dy2 / EMU_EM - top;
            }
            if (w < 0.5 || h < 0.5) continue;
            String inner = a.html;
            if (a.chart != null) {
                X cs = Ooxml.parse(z, a.chart);
                int H = (int) Math.max(150, Math.min(1200, Math.round(480 * h / w)));
                inner = cs == null ? null : Chart.svg(cs, theme, 480, H, null);
            }
            if (inner == null) continue;
            o.append("<div class=\"xlobj").append(a.chart != null ? " chart" : "").append("\" style=\"left:").append(Ooxml.f(left)).append("em;top:").append(Ooxml.f(top)).append("em;width:")
                    .append(Ooxml.f(w)).append("em;height:").append(Ooxml.f(h)).append("em\">").append(inner).append("</div>");
        }
        o.append("</div></div>\n");
        if (truncRows || truncCols) o.append("<p class=\"sheet-msg\">Showing the first ").append(maxRow).append(" rows and ").append(maxCol).append(" columns.</p>\n");
        String sheetCss = css.length() == 0 ? "" : "<style>" + css + "</style>";
        return sheetCss + o + "<span class=\"xlmeta\" data-w=\"" + Ooxml.f(tableW) + "\"></span>";
    }

    static boolean inMerge(List<int[]> merges, int r) {
        for (int[] m : merges) if (r > m[0] && r <= m[2]) return true;
        return false;
    }

    static long key(int r, int c) { return ((long) r << 20) | c; }

    static boolean hasValue(Cell c) { return c != null && (c.v != null || c.is != null || (c.f != null && !c.f.isEmpty())); }

    Integer fillOf(Xf xf) { return xf.fill >= 0 && xf.fill < fills.size() ? fills.get(xf.fill) : null; }

    String xfClass(int idx, Xf xf, StringBuilder css) {
        StringBuilder rule = new StringBuilder();
        StringBuilder cls = new StringBuilder();
        Font f = xf.font >= 0 && xf.font < fonts.size() ? fonts.get(xf.font) : null;
        if (f != null) {
            if (f.b) rule.append("font-weight:700;");
            if (f.i) rule.append("font-style:italic;");
            if (f.u || f.s) rule.append("text-decoration:").append(f.u ? "underline" : "").append(f.u && f.s ? " " : "").append(f.s ? "line-through" : "").append(';');
            double r = f.sz / baseSz;
            if (Math.abs(r - 1) > 0.08) rule.append("font-size:").append(Ooxml.f(Math.max(0.55, Math.min(3, r)))).append("em;");
            if (f.color != null && (f.color & 0xFFFFFF) != 0) {
                String[] tc = Ooxml.textColor(f.color);
                rule.append(tc[1]).append(';');
                cls.append(tc[0]).append(' ');
            }
        }
        String fill = Ooxml.fillStyle(fillOf(xf));
        if (fill != null) { rule.append(fill).append(';'); cls.append("bf "); }
        if (rule.length() == 0) return cls.toString().trim();
        css.append(".x").append(idx).append('{').append(rule).append('}');
        return ("x" + idx + " " + cls).trim();
    }

    String linkHref(String[] link, Map<String, Ooxml.Rel> r) {
        if (link[0] != null) {
            Ooxml.Rel rel = r.get(link[0]);
            if (rel != null && rel.external) return rel.target + (link[1] != null ? "#" + link[1] : "");
        }
        if (link[1] != null) {
            String loc = link[1];
            int bang = loc.lastIndexOf('!');
            String name = bang > 0 ? loc.substring(0, bang) : loc;
            if (name.startsWith("'") && name.endsWith("'") && name.length() > 1) name = name.substring(1, name.length() - 1).replace("''", "'");
            for (int i = 0; i < sheets.size(); i++) if (sheets.get(i).name.equals(name)) return i + ".html";
        }
        return null;
    }

    /** {text, default alignment class, extra class, inline style}. */
    String[] display(Cell c, Xf xf) {
        String t = c.t == null ? "n" : c.t;
        switch (t) {
            case "s": {
                int i = parseInt(c.v, -1);
                return new String[]{i >= 0 && i < shared.size() ? shared.get(i) : "", "", null, null};
            }
            case "str": return new String[]{c.v == null ? "" : c.v, "", null, null};
            case "inlineStr": return new String[]{c.is != null ? c.is : c.v == null ? "" : c.v, "", null, null};
            case "b": return new String[]{c.v == null ? "" : "1".equals(c.v.trim()) || "true".equalsIgnoreCase(c.v.trim()) ? "TRUE" : "FALSE", "c", null, null};
            case "e": return new String[]{c.v == null ? "#ERR" : c.v, "c", "err", null};
            case "d": return new String[]{c.v == null ? "" : c.v.replace('T', ' '), "r", null, null};
            default: {
                if (c.v == null || c.v.trim().isEmpty()) {
                    if (c.f != null && !c.f.isEmpty()) return new String[]{"=" + c.f, "", "fx", null};
                    return new String[]{"", "", null, null};
                }
                double v;
                try { v = Double.parseDouble(c.v.trim()); } catch (Exception e) { return new String[]{c.v, "", null, null}; }
                String code = xf == null ? "General" : fmtCode(xf.numFmt);
                String[] r = format(v, code, date1904);
                String style = null, extra = null;
                if (r[1] != null) {
                    Integer col = NAMED_COLORS.get(r[1]);
                    if (col != null) { String[] tc = Ooxml.textColor(col); extra = tc[0]; style = tc[1]; }
                }
                return new String[]{r[0], "r", extra, style};
            }
        }
    }

    // ---------------- drawings ----------------
    List<Anchor> drawings(String sheetPath) {
        List<Anchor> out = new ArrayList<>();
        Map<String, Ooxml.Rel> sr = Ooxml.rels(z, sheetPath);
        for (Ooxml.Rel rel : sr.values()) {
            if (!rel.type.endsWith("/drawing")) continue;
            X d = Ooxml.parse(z, rel.target);
            if (d == null) continue;
            Map<String, Ooxml.Rel> dr = Ooxml.rels(z, rel.target);
            for (X an : d.els()) {
                Anchor a = new Anchor();
                X from = an.c("from"), to = an.c("to");
                if (an.n.equals("twoCellAnchor") && from != null && to != null) {
                    a.c1 = num(from, "col"); a.r1 = num(from, "row"); a.dx1 = lnum(from, "colOff"); a.dy1 = lnum(from, "rowOff");
                    a.c2 = num(to, "col"); a.r2 = num(to, "row"); a.dx2 = lnum(to, "colOff"); a.dy2 = lnum(to, "rowOff");
                } else if (an.n.equals("oneCellAnchor") && from != null && an.c("ext") != null) {
                    a.one = true;
                    a.c1 = num(from, "col"); a.r1 = num(from, "row"); a.dx1 = lnum(from, "colOff"); a.dy1 = lnum(from, "rowOff");
                    a.cx = an.c("ext").lnum("cx", 0); a.cy = an.c("ext").lnum("cy", 0);
                    a.c2 = a.c1 + (int) (a.cx / (64 * 9525)) + 1; a.r2 = a.r1 + (int) (a.cy / (20 * 9525)) + 1;
                } else if (an.n.equals("absoluteAnchor") && an.c("pos") != null && an.c("ext") != null) {      // a chart with a sheet to itself
                    a.one = true;
                    a.dx1 = an.c("pos").lnum("x", 0); a.dy1 = an.c("pos").lnum("y", 0);
                    a.cx = an.c("ext").lnum("cx", 0); a.cy = an.c("ext").lnum("cy", 0);
                    a.c2 = (int) ((a.dx1 + a.cx) / (64 * 9525)) + 1; a.r2 = (int) ((a.dy1 + a.cy) / (20 * 9525)) + 1;
                } else continue;
                X chart = an.find("chart");
                X blip = an.find("blip");
                if (chart != null) {
                    Ooxml.Rel cr = dr.get(chart.attr("r:id", ""));
                    if (cr == null || z.getEntry(cr.target) == null) continue;
                    a.chart = cr.target;
                } else if (blip != null) {
                    Ooxml.Rel ir = dr.get(blip.attr("r:embed", ""));
                    if (ir == null || ir.external || !Ooxml.webImage(ir.target) || z.getEntry(ir.target) == null) continue;
                    a.html = "<img src=\"" + Ooxml.zurl(ir.target) + "\" alt=\"\">";
                } else continue;
                out.add(a);
            }
        }
        return out;
    }

    static int num(X parent, String name) { X c = parent.c(name); if (c == null) return 0; try { return Integer.parseInt(c.text().trim()); } catch (Exception e) { return 0; } }
    static long lnum(X parent, String name) { X c = parent.c(name); if (c == null) return 0; try { return Long.parseLong(c.text().trim()); } catch (Exception e) { return 0; } }

    static int parseInt(String s, int def) {
        if (s == null) return def;
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    static double parseDouble(String s, double def) {
        if (s == null) return def;
        try { return Double.parseDouble(s.trim()); } catch (Exception e) { return def; }
    }

    // ---------------- number formats ----------------
    static final Map<String, Integer> NAMED_COLORS = new HashMap<>();
    static {
        Object[] c = {"red", 0xFFFF0000, "blue", 0xFF0000FF, "green", 0xFF00A000, "magenta", 0xFFFF00FF, "cyan", 0xFF00C0C0, "yellow", 0xFFE0C000, "black", 0xFF000000, "white", 0xFFFFFFFF};
        for (int i = 0; i < c.length; i += 2) NAMED_COLORS.put((String) c[i], (Integer) c[i + 1]);
    }

    static String builtin(int id) {
        switch (id) {
            case 0: return "General";
            case 1: return "0";
            case 2: return "0.00";
            case 3: return "#,##0";
            case 4: return "#,##0.00";
            case 5: return "$#,##0_);($#,##0)";
            case 6: return "$#,##0_);[Red]($#,##0)";
            case 7: return "$#,##0.00_);($#,##0.00)";
            case 8: return "$#,##0.00_);[Red]($#,##0.00)";
            case 9: return "0%";
            case 10: return "0.00%";
            case 11: return "0.00E+00";
            case 12: return "# ?/?";
            case 13: return "# ??/??";
            case 14: return "m/d/yyyy";
            case 15: return "d-mmm-yy";
            case 16: return "d-mmm";
            case 17: return "mmm-yy";
            case 18: return "h:mm AM/PM";
            case 19: return "h:mm:ss AM/PM";
            case 20: return "h:mm";
            case 21: return "h:mm:ss";
            case 22: return "m/d/yyyy h:mm";
            case 37: return "#,##0 ;(#,##0)";
            case 38: return "#,##0 ;[Red](#,##0)";
            case 39: return "#,##0.00;(#,##0.00)";
            case 40: return "#,##0.00;[Red](#,##0.00)";
            case 41: return "_(* #,##0_);_(* (#,##0);_(* \"-\"_);_(@_)";
            case 42: return "_($* #,##0_);_($* (#,##0);_($* \"-\"_);_(@_)";
            case 43: return "_(* #,##0.00_);_(* (#,##0.00);_(* \"-\"??_);_(@_)";
            case 44: return "_($* #,##0.00_);_($* (#,##0.00);_($* \"-\"??_);_(@_)";
            case 45: return "mm:ss";
            case 46: return "[h]:mm:ss";
            case 47: return "mm:ss.0";
            case 48: return "##0.0E+0";
            case 49: return "@";
            default:
                if ((id >= 27 && id <= 36) || (id >= 50 && id <= 58)) return "m/d/yyyy";
                return "General";
        }
    }

    static List<String> sections(String code) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean q = false, br = false;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"' && !br) q = !q;
            else if (c == '[' && !q) br = true;
            else if (c == ']' && !q) br = false;
            else if (c == '\\' && !q && i + 1 < code.length()) { cur.append(c).append(code.charAt(++i)); continue; }
            if (c == ';' && !q && !br) { out.add(cur.toString()); cur.setLength(0); continue; }
            cur.append(c);
        }
        out.add(cur.toString());
        return out;
    }

    static final java.util.regex.Pattern COND = java.util.regex.Pattern.compile("\\[(<=|>=|<>|<|>|=)\\s*(-?[0-9.]+)\\]");

    static Boolean cond(String sec, double v) {
        java.util.regex.Matcher m = COND.matcher(sec);
        if (!m.find()) return null;
        double n = Double.parseDouble(m.group(2));
        switch (m.group(1)) {
            case "<": return v < n; case ">": return v > n; case "<=": return v <= n; case ">=": return v >= n; case "=": return v == n; default: return v != n;
        }
    }

    /** {text, colour name or null}. */
    static String[] format(double v, String code, boolean d1904) {
        if (code == null || code.trim().isEmpty() || code.equalsIgnoreCase("General")) return new String[]{general(v), null};
        List<String> secs = sections(code);
        String sec;
        boolean signed = true;
        Boolean c0 = cond(secs.get(0), v);
        if (c0 != null) {
            sec = null;
            for (String s : secs) { Boolean c = cond(s, v); if (c == null || c) { sec = s; break; } }
            if (sec == null) sec = secs.get(secs.size() - 1);
            if (secs.indexOf(sec) > 0 && v < 0) { v = -v; signed = false; }
        } else if (v < 0 && (secs.size() >= 3 || secs.size() == 2 && !secs.get(1).isEmpty())) { sec = secs.get(1); v = -v; signed = false; }
        else if (v == 0 && secs.size() >= 3) sec = secs.get(2);
        else sec = secs.get(0);
        if (sec.trim().equals("@") && secs.size() > 1) sec = secs.get(0);
        // tokenize
        String color = null;
        StringBuilder pat = new StringBuilder();      // pattern chars; literals are marked with \u0000 prefix
        int elapsed = 0;
        for (int i = 0; i < sec.length(); i++) {
            char c = sec.charAt(i);
            if (c == '"') {
                int j = sec.indexOf('"', i + 1);
                if (j < 0) j = sec.length();
                for (int k = i + 1; k < j; k++) pat.append('\u0000').append(sec.charAt(k));
                i = j;
            } else if (c == '\\' && i + 1 < sec.length()) { pat.append('\u0000').append(sec.charAt(++i)); }
            else if (c == '_' && i + 1 < sec.length()) { pat.append('\u0000').append(' '); i++; }
            else if (c == '*' && i + 1 < sec.length()) { i++; }
            else if (c == '[') {
                int j = sec.indexOf(']', i);
                if (j < 0) break;
                String b = sec.substring(i + 1, j);
                String bl = b.toLowerCase(Locale.ROOT);
                if (NAMED_COLORS.containsKey(bl)) color = bl;
                else if (bl.startsWith("color")) color = null;
                else if (b.startsWith("$")) {
                    int dash = b.indexOf('-');
                    String sym = dash >= 0 ? b.substring(1, dash) : b.substring(1);
                    for (int k = 0; k < sym.length(); k++) pat.append('\u0000').append(sym.charAt(k));
                } else if (bl.matches("h+|m+|s+")) { pat.append('\u0001').append(bl.charAt(0)); elapsed = 1; }
                i = j;
            } else if (c == '$' || c == '-' || c == '+' || c == '(' || c == ')' || c == ':' || c == '^' || c == '\'' || c == '{' || c == '}' || c == '<' || c == '>' || c == '=' || c == '!' || c == '&' || c == '~' || c == ' ') {
                pat.append('\u0000').append(c);
            } else pat.append(c);
        }
        String p = pat.toString();
        String plain = stripLiterals(p).toLowerCase(Locale.ROOT);
        // a number in a cell formatted as text shows as it is
        if (plain.contains("@") && !plain.matches(".*[0#?].*")) { p = p.replaceFirst("(?<!\u0000)@", "General"); plain = "general"; }
        if (plain.contains("general")) {
            String g = general(Math.abs(v));
            String r = p.replaceFirst("(?i)general", java.util.regex.Matcher.quoteReplacement("\u0002"));
            return new String[]{(v < 0 && signed ? "-" : "") + literals(r).replace("\u0002", g), color};
        }
        boolean date = elapsed > 0 || plain.matches(".*[ydhs].*") || (plain.contains("m") && !plain.matches(".*[0#?].*")) || plain.contains("am/pm") || plain.contains("a/p");
        if (date && !plain.matches(".*[0#?]e.*")) return new String[]{dateFmt(v, p, d1904), color};
        String num = numberFmt(v, p);
        // a small amount below zero that rounds to nothing is 0, not -0
        if (v < 0 && signed && !num.startsWith("-") && !num.equals(numberFmt(0, p))) num = "-" + num;
        return new String[]{num, color};
    }

    static String stripLiterals(String p) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '\u0000' || c == '\u0001') { i++; if (c == '\u0001') sb.append('#'); continue; }
            sb.append(c);
        }
        return sb.toString();
    }

    static String literals(String p) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '\u0000' && i + 1 < p.length()) sb.append(p.charAt(++i));
            else sb.append(c);
        }
        return sb.toString();
    }

    static String general(double v) {
        if (v == 0) return "0";
        double a = Math.abs(v);
        if (v == Math.rint(v) && a < 1e11) return String.valueOf((long) v);
        if (a >= 1e11 || a < 1e-9) {
            String s = String.format(Locale.ROOT, "%.5E", v);
            String[] me = s.split("E");
            String m = me[0].replaceAll("0+$", "").replaceAll("\\.$", "");
            int e = Integer.parseInt(me[1]);
            return m + "E" + (e < 0 ? "-" : "+") + (Math.abs(e) < 10 ? "0" : "") + Math.abs(e);
        }
        BigDecimal b = new BigDecimal(v).round(new java.math.MathContext(10, RoundingMode.HALF_UP)).stripTrailingZeros();
        String s = b.toPlainString();
        if (s.length() > 12 && s.contains(".")) {
            int intLen = s.indexOf('.') - (v < 0 ? 1 : 0);
            int dec = Math.max(0, 10 - intLen);
            s = new BigDecimal(v).setScale(dec, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        }
        return s;
    }

    static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};
    static final String[] DAYS = {"Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"};

    static int[] civil(long z) {
        z += 719468;
        long era = (z >= 0 ? z : z - 146096) / 146097;
        long doe = z - era * 146097;
        long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        long y = yoe + era * 400;
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        long mp = (5 * doy + 2) / 153;
        long d = doy - (153 * mp + 2) / 5 + 1;
        long m = mp < 10 ? mp + 3 : mp - 9;
        return new int[]{(int) (y + (m <= 2 ? 1 : 0)), (int) m, (int) d};
    }

    static String dateFmt(double v, String p, boolean d1904) {
        if (v < 0 || v > 2958465) return "########";
        long days = (long) Math.floor(v);
        double frac = v - days;
        long secs = Math.round(frac * 86400);
        boolean fracSec = stripLiterals(p).matches("(?i).*s\\.0.*");
        double fs = frac * 86400 - Math.floor(frac * 86400);
        if (fracSec) secs = (long) Math.floor(frac * 86400);
        if (secs >= 86400) { days++; secs -= 86400; }
        long epoch = d1904 ? days - 24107 : days < 61 ? days - 25568 : days - 25569;
        int[] ymd = civil(epoch);
        if (!d1904 && days == 60) ymd = new int[]{1900, 2, 29};
        if (!d1904 && days == 0) ymd = new int[]{1900, 1, 0};
        int dow = (int) (((epoch + 4) % 7 + 7) % 7);
        int hh = (int) (secs / 3600), mi = (int) (secs % 3600 / 60), ss = (int) (secs % 60);
        String low = stripLiterals(p).toLowerCase(Locale.ROOT);
        boolean ampm = low.contains("am/pm") || low.contains("a/p");
        StringBuilder o = new StringBuilder();
        char prevTok = 0;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '\u0000') { if (i + 1 < p.length()) o.append(p.charAt(++i)); continue; }
            if (c == '\u0001') {
                char k = p.charAt(++i);
                if (k == 'h') o.append((long) Math.floor(v * 24 + 1e-9));
                else if (k == 'm') o.append((long) Math.floor(v * 1440 + 1e-9));
                else o.append((long) Math.floor(v * 86400 + 0.5));
                prevTok = k;
                continue;
            }
            char lc = Character.toLowerCase(c);
            if (p.regionMatches(true, i, "am/pm", 0, 5)) { o.append(hh < 12 ? "AM" : "PM"); i += 4; continue; }
            if (p.regionMatches(true, i, "a/p", 0, 3)) { o.append(hh < 12 ? "A" : "P"); i += 2; continue; }
            if (lc == 'y' || lc == 'm' || lc == 'd' || lc == 'h' || lc == 's') {
                int j = i;
                while (j < p.length() && Character.toLowerCase(p.charAt(j)) == lc) j++;
                int n = j - i;
                switch (lc) {
                    case 'y': o.append(n <= 2 ? String.format(Locale.ROOT, "%02d", ymd[0] % 100) : String.valueOf(ymd[0])); break;
                    case 'd':
                        if (n == 1) o.append(ymd[2]); else if (n == 2) o.append(String.format(Locale.ROOT, "%02d", ymd[2]));
                        else if (n == 3) o.append(DAYS[dow], 0, 3); else o.append(DAYS[dow]);
                        break;
                    case 'h': {
                        int h = ampm ? (hh % 12 == 0 ? 12 : hh % 12) : hh;
                        o.append(n >= 2 ? String.format(Locale.ROOT, "%02d", h) : String.valueOf(h));
                        break;
                    }
                    case 's':
                        o.append(n >= 2 ? String.format(Locale.ROOT, "%02d", ss) : String.valueOf(ss));
                        if (j < p.length() && p.charAt(j) == '.') {
                            int k = j + 1;
                            while (k < p.length() && p.charAt(k) == '0') k++;
                            int digits = k - j - 1;
                            if (digits > 0) {
                                long f = Math.round(fs * Math.pow(10, digits));
                                if (f >= Math.pow(10, digits)) f = (long) Math.pow(10, digits) - 1;
                                o.append('.').append(String.format(Locale.ROOT, "%0" + digits + "d", f));
                                j = k;
                            }
                        }
                        break;
                    default: {   // m: minutes after h or before s, else month
                        boolean minute = n <= 2 && (prevTok == 'h' || nextTok(p, j) == 's');
                        if (minute) o.append(n == 2 ? String.format(Locale.ROOT, "%02d", mi) : String.valueOf(mi));
                        else if (n == 1) o.append(ymd[1]);
                        else if (n == 2) o.append(String.format(Locale.ROOT, "%02d", ymd[1]));
                        else if (n == 3) o.append(MONTHS[ymd[1] - 1], 0, 3);
                        else if (n == 5) o.append(MONTHS[ymd[1] - 1].charAt(0));
                        else o.append(MONTHS[ymd[1] - 1]);
                        lc = minute ? 'n' : 'm';
                    }
                }
                prevTok = lc;
                i = j - 1;
                continue;
            }
            if (c == '0' || c == '#' || c == '?' || c == '@') continue;
            o.append(c);
        }
        return o.toString();
    }

    static char nextTok(String p, int from) {
        for (int i = from; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '\u0000') { i++; continue; }
            char lc = Character.toLowerCase(c);
            if (lc == 'y' || lc == 'm' || lc == 'd' || lc == 'h' || lc == 's') return lc;
        }
        return 0;
    }

    static boolean ph(char c) { return c == '0' || c == '#' || c == '?'; }

    static String numberFmt(double v, String p) {
        double x = Math.abs(v);
        // percent
        int pct = 0;
        for (int i = 0; i < p.length(); i++) { char c = p.charAt(i); if (c == '\u0000') { i++; continue; } if (c == '%') pct++; }
        for (int i = 0; i < pct; i++) x *= 100;
        // locate the number pattern
        int first = -1, lastPh = -1;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '\u0000') { i++; continue; }
            if (ph(c) || (c == '.' && first >= 0)) { if (first < 0) first = i; lastPh = i; }
            if ((c == 'E' || c == 'e') && first >= 0 && i + 1 < p.length() && (p.charAt(i + 1) == '+' || p.charAt(i + 1) == '-' || (p.charAt(i + 1) == '\u0000' && i + 2 < p.length() && (p.charAt(i + 2) == '+' || p.charAt(i + 2) == '-')))) {
                int j = i + 1;
                if (p.charAt(j) == '\u0000') j++;
                j++;
                while (j < p.length() && ph(p.charAt(j))) j++;
                lastPh = j - 1;
                i = j - 1;
            }
            if (c == '/' && first >= 0) {
                int j = i + 1;
                while (j < p.length() && (ph(p.charAt(j)) || Character.isDigit(p.charAt(j)))) j++;
                lastPh = j - 1;
                i = j - 1;
            }
            if (c == ',' && first >= 0) lastPh = i;
        }
        if (first < 0) return literals(p.replace("%", ""));
        String prefix = literals(p.substring(0, first));
        String suffix = literals(p.substring(lastPh + 1));
        String raw = p.substring(first, lastPh + 1);
        String np = stripLiterals(raw).replace("%", "");
        String body;
        int e = np.toUpperCase(Locale.ROOT).indexOf('E');
        if (e >= 0) body = sci(x, np.substring(0, e), np.substring(e + 1));
        else if (np.contains("/")) body = fraction(x, literals(raw).replace("%", ""));
        else if (hasInnerLiteral(raw)) body = template(x, raw);
        else body = fixed(x, np);
        return prefix + body + suffix;
    }

    /** True when literal characters sit between the digit placeholders (phone numbers, IDs). */
    static boolean hasInnerLiteral(String raw) {
        if (raw.indexOf('.') >= 0 || raw.indexOf('/') >= 0) return false;
        for (int i = 0; i < raw.length(); i++) if (raw.charAt(i) == '\u0000') return true;
        return false;
    }

    /** Integer formats with literals inside, filled right to left: 000-0000, 00000-0000. */
    static String template(double x, String raw) {
        String digits = String.valueOf(Math.round(x));
        int di = digits.length() - 1;
        StringBuilder out = new StringBuilder();
        for (int i = raw.length() - 1; i >= 0; i--) {
            char c = raw.charAt(i);
            boolean lit = i > 0 && raw.charAt(i - 1) == '\u0000';
            if (lit) { out.insert(0, c); i--; continue; }
            if (c == ',') continue;
            if (!ph(c)) { out.insert(0, c); continue; }
            if (di >= 0) out.insert(0, digits.charAt(di--));
            else if (c == '0') out.insert(0, '0');
            else if (c == '?') out.insert(0, ' ');
        }
        if (di >= 0) out.insert(0, digits.substring(0, di + 1));
        return out.toString();
    }

    static String fixed(double x, String np) {
        int dot = np.indexOf('.');
        String ip = dot >= 0 ? np.substring(0, dot) : np, dp = dot >= 0 ? np.substring(dot + 1) : "";
        int scale = 0;
        while (ip.endsWith(",")) { scale++; ip = ip.substring(0, ip.length() - 1); }
        while (dp.endsWith(",")) { scale++; dp = dp.substring(0, dp.length() - 1); }       // 0.0,, is in millions as well
        for (int i = 0; i < scale; i++) x /= 1000;
        boolean group = ip.contains(",");
        ip = ip.replace(",", "");
        dp = dp.replace(",", "");
        int decMax = 0, decMin = 0;
        for (int i = 0; i < dp.length(); i++) if (ph(dp.charAt(i))) { decMax++; if (dp.charAt(i) == '0') decMin = decMax; }
        BigDecimal b = new BigDecimal(x).round(new java.math.MathContext(15)).setScale(decMax, RoundingMode.HALF_UP);
        String s = b.toPlainString();
        String in = s, fr = "";
        int d = s.indexOf('.');
        if (d >= 0) { in = s.substring(0, d); fr = s.substring(d + 1); }
        // trim optional decimals
        StringBuilder frb = new StringBuilder(fr);
        while (frb.length() > decMin && frb.charAt(frb.length() - 1) == '0') {
            char pc = dp.charAt(frb.length() - 1);
            frb.setCharAt(frb.length() - 1, pc == '?' ? ' ' : '\u0003');
            if (pc == '?') break;
            frb.setLength(frb.length() - 1);
        }
        fr = frb.toString().replace("\u0003", "");
        int zeros = 0;
        for (int i = 0; i < ip.length(); i++) if (ip.charAt(i) == '0') zeros++;
        if (in.equals("0") && zeros == 0) in = "";
        while (in.length() < zeros) in = "0" + in;
        if (group && in.length() > 3) {
            StringBuilder g = new StringBuilder();
            int c = 0;
            for (int i = in.length() - 1; i >= 0; i--) { g.insert(0, in.charAt(i)); if (++c % 3 == 0 && i > 0) g.insert(0, ','); }
            in = g.toString();
        }
        int qs = 0;
        for (int i = 0; i < ip.length(); i++) if (ip.charAt(i) == '?') qs++;
        while (in.length() < qs) in = " " + in;
        return dot >= 0 && (fr.length() > 0 || dp.length() > 0) ? in + (fr.isEmpty() && decMin == 0 ? "." : "." + fr) : in;
    }

    static String sci(double x, String mant, String exp) {
        String sign = exp.startsWith("-") ? "" : "+";
        String ed = exp.replace("+", "").replace("-", "");
        if (x == 0) return fixed(0, mant) + "E" + sign + pad(0, ed.length());
        int dot = mant.indexOf('.');
        String ip = dot >= 0 ? mant.substring(0, dot) : mant;
        int k = 0;
        for (int i = 0; i < ip.length(); i++) if (ph(ip.charAt(i))) k++;
        int ex = (int) Math.floor(Math.log10(x));
        if (k > 1 && ip.contains("#")) ex = (int) Math.floor(ex / (double) k) * k;
        else if (k > 1) ex -= k - 1;
        double m = x / Math.pow(10, ex);
        String ms = fixed(m, mant);
        // rounded up to one figure too many: 9.996 is 1.00E+1, not 10.00E+0
        int step = k > 1 && ip.contains("#") ? k : 1;
        if (parseDouble(ms.replace(",", ""), 0) >= Math.pow(10, Math.max(1, k))) { ex += step; ms = fixed(m / Math.pow(10, step), mant); }
        return ms + "E" + (ex < 0 ? "-" : sign) + pad(Math.abs(ex), Math.max(1, ed.length()));
    }

    static String pad(int n, int w) { String s = String.valueOf(n); while (s.length() < w) s = "0" + s; return s; }

    static String fraction(double x, String np) {
        int slash = np.indexOf('/');
        String left = np.substring(0, slash).trim(), right = np.substring(slash + 1).trim();
        String whole = "";
        int sp = left.lastIndexOf(' ');
        if (sp > 0) whole = left.substring(0, sp).trim();
        int fixedDen = 0;
        try { fixedDen = Integer.parseInt(right); } catch (Exception ignored) {}
        long w = 0;
        double f = x;
        if (!whole.isEmpty()) { w = (long) Math.floor(x); f = x - w; }
        long num, den;
        if (fixedDen > 0) { den = fixedDen; num = Math.round(f * den); }
        else {
            int maxDen = (int) Math.pow(10, Math.max(1, right.length())) - 1;
            long[] best = approx(f, maxDen);
            num = best[0]; den = best[1];
        }
        if (!whole.isEmpty() && num == den && den != 0) { w++; num = 0; }
        StringBuilder sb = new StringBuilder();
        if (!whole.isEmpty()) {
            if (w != 0 || num == 0) sb.append(w);
            if (num != 0) { if (sb.length() > 0) sb.append(' '); sb.append(num).append('/').append(den); }
        } else sb.append(num).append('/').append(den);
        return sb.toString();
    }

    static long[] approx(double f, int maxDen) {
        long bestN = Math.round(f), bestD = 1;
        double bestErr = Math.abs(f - bestN);
        for (int d = 2; d <= maxDen; d++) {
            long n = Math.round(f * d);
            double err = Math.abs(f - (double) n / d);
            if (err < bestErr - 1e-12) { bestErr = err; bestN = n; bestD = d; }
            if (err < 1e-9) break;
        }
        return new long[]{bestN, bestD};
    }
}
