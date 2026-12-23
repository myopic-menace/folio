package com.ev.folio;

import com.ev.folio.Ooxml.X;
import java.util.*;
import java.util.zip.ZipFile;

/** Draws an Office chart (from the values cached in the chart part) as a small SVG: bars, lines, areas, pies, scatter. */
final class Chart {
    private Chart() {}

    static final class Ser {
        String name = "", type;
        final List<String> cats = new ArrayList<>();
        double[] vals = new double[0], xs;
        Integer color;
        final Map<Integer, Integer> ptColors = new HashMap<>();
        boolean horizontal, stacked, percent, lineish, markers = true;
    }

    /** Chart as html for reflowed documents (colours follow the reader theme for text). */
    static String html(ZipFile z, String path, Ooxml.Theme th, long maxPx) {
        X cs = Ooxml.parse(z, path);
        String svg = cs == null ? null : svg(cs, th, 480, 300, null);
        if (svg == null) return "<div class=\"chart-ph\" data-n=\"Chart\"></div>\n";
        return "<div class=\"chart\"" + (maxPx > 40 ? " style=\"max-width:" + maxPx + "px\"" : "") + ">" + svg + "</div>\n";
    }

    static String titleOf(X t) {
        if (t == null) return null;
        X rich = t.find("rich");
        if (rich != null) {
            StringBuilder sb = new StringBuilder();
            for (X p : rich.cs("p")) { String s = p.words(); if (!s.isEmpty()) { if (sb.length() > 0) sb.append(' '); sb.append(s); } }
            return sb.toString();
        }
        X v = t.find("v");
        return v == null ? null : v.text().trim();
    }

    static List<String> strPts(X ref) { return strPts(ref, false, false); }

    /** The values a chart part keeps. With labels, numbers are written the way their cells show them: a date is stored as a day count. */
    static List<String> strPts(X ref, boolean labels, boolean d1904) {
        List<String> out = new ArrayList<>();
        if (ref == null) return out;
        X cache = ref.find("strCache");
        if (cache == null) cache = ref.find("numCache");
        if (cache == null) cache = ref.find("strLit");
        if (cache == null) cache = ref.find("numLit");
        if (cache == null) { X ml = ref.find("multiLvlStrCache"); if (ml != null) cache = ml.c("lvl"); }
        if (cache == null) return out;
        int n = 0;
        X pc = cache.c("ptCount");
        if (pc != null) n = pc.num("val", 0);
        Map<Integer, String> m = new TreeMap<>();
        for (X pt : cache.cs("pt")) { X v = pt.c("v"); String t = v == null ? "" : v.text();
            String code = !labels || cache.c("formatCode") == null && pt.attr("formatCode") == null ? null : pt.attr("formatCode", cache.c("formatCode") == null ? "" : cache.c("formatCode").text());
            if (code != null) try { t = Xlsx.format(Double.parseDouble(t.trim()), code, d1904)[0].trim(); } catch (RuntimeException ignored) {}
            m.put(pt.num("idx", m.size()), t);
        }
        n = Math.max(n, m.isEmpty() ? 0 : ((TreeMap<Integer, String>) m).lastKey() + 1);
        n = Math.min(n, 5000);
        for (int i = 0; i < n; i++) out.add(m.containsKey(i) ? m.get(i) : "");
        return out;
    }

    static double[] numPts(X ref) {
        List<String> s = strPts(ref);
        double[] d = new double[s.size()];
        for (int i = 0; i < d.length; i++) {
            try { d[i] = Double.parseDouble(s.get(i).trim()); } catch (Exception e) { d[i] = Double.NaN; }
            if (Double.isInfinite(d[i])) d[i] = Double.NaN;
        }
        return d;
    }

    static Integer serColor(X ser, Ooxml.Theme th, boolean line) {
        X sp = ser.c("spPr");
        if (sp == null) return null;
        if (line) { X ln = sp.c("ln"); X sf = ln == null ? null : ln.c("solidFill"); if (sf != null) return Ooxml.color(sf, th, null, null); }
        X sf = sp.c("solidFill");
        if (sf != null) return Ooxml.color(sf, th, null, null);
        X gf = sp.c("gradFill");
        if (gf != null) { X gs = gf.find("gs"); if (gs != null) return Ooxml.color(gs, th, null, null); }
        return null;
    }

    static int palette(Ooxml.Theme th, int i) {
        String[] k = {"accent1", "accent2", "accent3", "accent4", "accent5", "accent6"};
        int c = th.colors.get(k[i % 6]);
        if (i >= 6) {
            float[] hsl = Ooxml.rgbToHsl((c >> 16) & 255, (c >> 8) & 255, c & 255);
            hsl[2] = Math.max(0, Math.min(1, hsl[2] * (i < 12 ? 0.6f : 1.4f)));
            c = 0xFF000000 | Ooxml.hslToRgb(hsl);
        }
        return c;
    }

    /** SVG markup, or null if there's nothing drawable. textColor null = currentColor. */
    static String svg(X cs, Ooxml.Theme th, int W, int H, String textColor) {
        X chart = cs.c("chart");
        if (chart == null) return null;
        X plot = chart.c("plotArea");
        if (plot == null) return null;
        List<Ser> series = new ArrayList<>();
        boolean pie = false, scatter = false, horizontal = false;
        int holePct = 0;
        boolean d1904 = cs.c("date1904") != null && !"0".equals(cs.cv("date1904")) && !"false".equals(cs.cv("date1904"));
        for (X g : plot.els()) {
            String n = g.n;
            if (!n.endsWith("Chart")) continue;
            String type = n.replace("3DChart", "").replace("Chart", "");
            boolean hz = "bar".equals(g.cv("barDir"));
            String grouping = g.cv("grouping");
            boolean stacked = grouping != null && (grouping.equals("stacked") || grouping.equals("percentStacked"));
            boolean percent = "percentStacked".equals(grouping);
            if (type.equals("pie") || type.equals("doughnut") || type.equals("ofPie")) pie = true;
            if (type.equals("doughnut")) holePct = g.c("holeSize") != null ? g.c("holeSize").num("val", 50) : 50;
            if (type.equals("scatter") || type.equals("bubble")) scatter = true;
            if (type.equals("bar")) horizontal = hz;
            String scStyle = g.cv("scatterStyle");
            for (X ser : g.cs("ser")) {
                Ser s = new Ser();
                s.type = type;
                s.horizontal = hz;
                s.stacked = stacked && !type.equals("line") || (type.equals("area") && stacked);
                s.percent = percent && s.stacked;
                s.lineish = type.equals("line") || type.equals("radar") || (type.equals("scatter") && (scStyle == null || scStyle.contains("line") || scStyle.contains("smooth")));
                X tx = ser.c("tx");
                if (tx != null) { List<String> nm = strPts(tx); s.name = !nm.isEmpty() ? nm.get(0) : tx.text().trim(); }
                if (type.equals("scatter") || type.equals("bubble")) {
                    s.xs = numPts(ser.c("xVal"));
                    s.vals = numPts(ser.c("yVal"));
                    if (s.xs.length != s.vals.length) s.xs = null;
                } else {
                    s.cats.addAll(strPts(ser.c("cat"), true, d1904));
                    s.vals = numPts(ser.c("val"));
                }
                X mk = ser.c("marker");
                if (mk != null && "none".equals(mk.cv("symbol"))) s.markers = false;
                s.color = serColor(ser, th, s.lineish);
                for (X dp : ser.cs("dPt")) {
                    X sp = dp.c("spPr");
                    X sf = sp == null ? null : sp.c("solidFill");
                    if (sf != null) { Integer c = Ooxml.color(sf, th, null, null); if (c != null) s.ptColors.put(dp.c("idx") == null ? 0 : dp.c("idx").num("val", 0), c); }
                }
                if (s.vals.length > 0) series.add(s);
            }
        }
        if (series.isEmpty()) return null;
        for (int i = 0; i < series.size(); i++) if (series.get(i).color == null) series.get(i).color = palette(th, i);
        String title = null;
        X autoDel = chart.c("autoTitleDeleted");
        if (chart.c("title") != null) {
            title = titleOf(chart.c("title"));
            if ((title == null || title.isEmpty()) && series.size() == 1) title = series.get(0).name;
        }
        if (autoDel != null && "1".equals(autoDel.attr("val")) && chart.c("title") == null) title = null;
        boolean legend = chart.c("legend") != null;

        String fg = textColor == null ? "currentColor" : textColor;
        StringBuilder o = new StringBuilder();
        o.append("<svg class=\"noidx\" viewBox=\"0 0 ").append(W).append(' ').append(H).append("\" width=\"100%\" xmlns=\"http://www.w3.org/2000/svg\" style=\"display:block;font-size:13px\">");
        int top = 8, bottom = H - 6, left = 8, right = W - 10;
        if (title != null && !title.isEmpty()) {
            o.append("<text x=\"").append(W / 2).append("\" y=\"20\" text-anchor=\"middle\" fill=\"").append(fg).append("\" font-size=\"15\" font-weight=\"600\">")
                    .append(Ooxml.esc(clip(title, 60))).append("</text>");
            top = 32;
        }
        if (pie) {
            Ser s = series.get(0);
            List<String> labels = s.cats;
            {
                int rows = legendRows(labels.size(), W);
                bottom -= rows * 18 + 4;
                int[] cols = new int[labels.size()];
                for (int i = 0; i < cols.length; i++) cols[i] = s.ptColors.containsKey(i) ? s.ptColors.get(i) : palette(th, i);
                legend(o, labels, cols, W, H - rows * 18 + 6, fg);
            }
            pie(o, s, th, (left + right) / 2.0, (top + bottom) / 2.0, Math.min(right - left, bottom - top) / 2.0 - 4, holePct, fg);
            o.append("</svg>");
            return o.toString();
        }
        if (legend && (series.size() > 1 || !series.get(0).name.isEmpty())) {
            List<String> names = new ArrayList<>();
            int[] cols = new int[series.size()];
            for (int i = 0; i < series.size(); i++) { names.add(series.get(i).name.isEmpty() ? "Series " + (i + 1) : series.get(i).name); cols[i] = series.get(i).color; }
            int rows = legendRows(names.size(), W);
            bottom -= rows * 18 + 4;
            legend(o, names, cols, W, H - rows * 18 + 6, fg);
        }
        // value range
        int n = 0;
        for (Ser s : series) n = Math.max(n, s.vals.length);
        double min = 0, max = 0;
        boolean anyStack = false, pct = false;
        for (Ser s : series) { if (s.stacked) anyStack = true; if (s.percent) pct = true; }
        if (anyStack) {
            for (int i = 0; i < n; i++) {
                double pos = 0, neg = 0, tot = 0;
                for (Ser s : series) if (s.stacked && i < s.vals.length && !Double.isNaN(s.vals[i])) { tot += Math.abs(s.vals[i]); if (s.vals[i] >= 0) pos += s.vals[i]; else neg += s.vals[i]; }
                if (pct && tot > 0) { pos = pos / tot * 100; neg = neg / tot * 100; }
                max = Math.max(max, pos); min = Math.min(min, neg);
            }
        }
        for (Ser s : series) if (!s.stacked) for (double v : s.vals) if (!Double.isNaN(v)) { max = Math.max(max, v); min = Math.min(min, v); }
        double xmin = 0, xmax = 1;
        if (scatter) {
            xmin = Double.MAX_VALUE; xmax = -Double.MAX_VALUE;
            for (Ser s : series) for (int i = 0; i < s.vals.length; i++) { double x = s.xs != null ? s.xs[i] : i + 1; if (!Double.isNaN(x)) { xmin = Math.min(xmin, x); xmax = Math.max(xmax, x); } }
            if (xmin > xmax) { xmin = 0; xmax = 1; }
            boolean allPos = true;
            for (Ser s : series) for (double v : s.vals) if (v < 0) allPos = false;
            if (allPos) { double lo = Double.MAX_VALUE; for (Ser s : series) for (double v : s.vals) if (!Double.isNaN(v)) lo = Math.min(lo, v); if (lo > max * 0.5 && lo > 0) min = lo; }
        }
        double[] ty = ticks(min, max, !scatter || min <= 0);
        List<String> cats = series.get(0).cats;
        // axes area
        int labelW = 0;
        for (double t = ty[0]; t <= ty[1] + ty[2] / 2; t += ty[2]) labelW = Math.max(labelW, num(t, pct).length());
        int catH = 22;
        if (horizontal) {
            int cw = 0;
            for (String c : cats) cw = Math.max(cw, Math.min(16, c.length()));
            left += Math.max(24, cw * 7 + 6);
            bottom -= 18;
        } else {
            left += labelW * 7 + 10;
            bottom -= catH;
        }
        double pw = right - left, ph = bottom - top;
        // grid + value labels
        o.append("<g stroke=\"").append(fg).append("\" stroke-opacity=\".14\" stroke-width=\"1\">");
        for (double t = ty[0]; t <= ty[1] + ty[2] / 2; t += ty[2]) {
            if (horizontal) { double x = left + (t - ty[0]) / (ty[1] - ty[0]) * pw; o.append("<line x1=\"").append(f(x)).append("\" y1=\"").append(top).append("\" x2=\"").append(f(x)).append("\" y2=\"").append(bottom).append("\"/>"); }
            else { double y = bottom - (t - ty[0]) / (ty[1] - ty[0]) * ph; o.append("<line x1=\"").append(left).append("\" y1=\"").append(f(y)).append("\" x2=\"").append(right).append("\" y2=\"").append(f(y)).append("\"/>"); }
        }
        o.append("</g><g fill=\"").append(fg).append("\" fill-opacity=\".7\" font-size=\"12\">");
        for (double t = ty[0]; t <= ty[1] + ty[2] / 2; t += ty[2]) {
            if (horizontal) { double x = left + (t - ty[0]) / (ty[1] - ty[0]) * pw; o.append("<text x=\"").append(f(x)).append("\" y=\"").append(bottom + 15).append("\" text-anchor=\"middle\">").append(num(t, pct)).append("</text>"); }
            else { double y = bottom - (t - ty[0]) / (ty[1] - ty[0]) * ph; o.append("<text x=\"").append(left - 6).append("\" y=\"").append(f(y + 4)).append("\" text-anchor=\"end\">").append(num(t, pct)).append("</text>"); }
        }
        // category labels
        if (scatter) {
            double[] tx = ticks(xmin, xmax, false);
            for (double t = tx[0]; t <= tx[1] + tx[2] / 2; t += tx[2]) {
                double x = left + (t - tx[0]) / (tx[1] - tx[0]) * pw;
                o.append("<text x=\"").append(f(x)).append("\" y=\"").append(bottom + 16).append("\" text-anchor=\"middle\">").append(num(t, false)).append("</text>");
            }
            xmin = tx[0]; xmax = tx[1];
        } else if (n > 0) {
            int step = horizontal ? Math.max(1, (int) Math.ceil(n / (ph / 15))) : Math.max(1, (int) Math.ceil(n * 7.0 * avgLen(cats) / pw));
            for (int i = 0; i < n; i += step) {
                String c = i < cats.size() ? cats.get(i) : String.valueOf(i + 1);
                if (horizontal) { double y = top + (i + 0.5) * ph / n; o.append("<text x=\"").append(left - 6).append("\" y=\"").append(f(y + 4)).append("\" text-anchor=\"end\">").append(Ooxml.esc(clip(c, 16))).append("</text>"); }
                else { double x = left + (i + 0.5) * pw / n; o.append("<text x=\"").append(f(x)).append("\" y=\"").append(bottom + 16).append("\" text-anchor=\"middle\">").append(Ooxml.esc(clip(c, 14))).append("</text>"); }
            }
        }
        o.append("</g>");
        // zero line
        if (ty[0] < 0 && ty[1] > 0) {
            double z0 = (0 - ty[0]) / (ty[1] - ty[0]);
            if (horizontal) { double x = left + z0 * pw; o.append("<line x1=\"").append(f(x)).append("\" y1=\"").append(top).append("\" x2=\"").append(f(x)).append("\" y2=\"").append(bottom).append("\" stroke=\"").append(fg).append("\" stroke-opacity=\".4\"/>"); }
            else { double y = bottom - z0 * ph; o.append("<line x1=\"").append(left).append("\" y1=\"").append(f(y)).append("\" x2=\"").append(right).append("\" y2=\"").append(f(y)).append("\" stroke=\"").append(fg).append("\" stroke-opacity=\".4\"/>"); }
        }
        // bars
        List<Ser> bars = new ArrayList<>();
        for (Ser s : series) if (s.type.equals("bar")) bars.add(s);
        if (!bars.isEmpty() && n > 0) {
            double group = (horizontal ? ph : pw) / n, area = group * 0.72;
            boolean stack = bars.get(0).stacked;
            int k = stack ? 1 : bars.size();
            double bw = area / k;
            double[] posAcc = new double[n], negAcc = new double[n], tot = new double[n];
            if (stack && pct) for (Ser s : bars) for (int i = 0; i < Math.min(n, s.vals.length); i++) if (!Double.isNaN(s.vals[i])) tot[i] += Math.abs(s.vals[i]);
            for (int si = 0; si < bars.size(); si++) {
                Ser s = bars.get(si);
                o.append("<g fill=\"").append(Ooxml.css(s.color)).append("\">");
                for (int i = 0; i < Math.min(n, s.vals.length); i++) {
                    double v = s.vals[i];
                    if (Double.isNaN(v)) continue;
                    if (stack && pct && tot[i] > 0) v = v / tot[i] * 100;
                    double a, b;
                    if (stack) { if (v >= 0) { a = posAcc[i]; b = posAcc[i] += v; } else { a = negAcc[i]; b = negAcc[i] += v; } }
                    else { a = 0; b = v; }
                    double off = i * group + (group - area) / 2 + (stack ? 0 : si * bw);
                    double p0 = (Math.max(ty[0], Math.min(a, b)) - ty[0]) / (ty[1] - ty[0]), p1 = (Math.min(ty[1], Math.max(a, b)) - ty[0]) / (ty[1] - ty[0]);
                    String fill = s.ptColors.containsKey(i) && bars.size() == 1 ? " fill=\"" + Ooxml.css(s.ptColors.get(i)) + "\"" : "";
                    if (horizontal) o.append("<rect x=\"").append(f(left + p0 * pw)).append("\" y=\"").append(f(top + off)).append("\" width=\"").append(f(Math.max(0.5, (p1 - p0) * pw))).append("\" height=\"").append(f(bw * 0.92)).append('"').append(fill).append("/>");
                    else o.append("<rect x=\"").append(f(left + off)).append("\" y=\"").append(f(bottom - p1 * ph)).append("\" width=\"").append(f(bw * 0.92)).append("\" height=\"").append(f(Math.max(0.5, (p1 - p0) * ph))).append('"').append(fill).append("/>");
                }
                o.append("</g>");
            }
        }
        // areas, lines, scatter
        double[] areaAcc = new double[n];
        for (Ser s : series) {
            if (s.type.equals("bar")) continue;
            boolean area = s.type.equals("area");
            StringBuilder pts = new StringBuilder();
            List<double[]> xy = new ArrayList<>();
            for (int i = 0; i < s.vals.length; i++) {
                double v = s.vals[i];
                if (Double.isNaN(v)) continue;
                double base = 0;
                if (area && s.stacked) { base = areaAcc[Math.min(i, n - 1)]; v += base; areaAcc[Math.min(i, n - 1)] = v; }
                double x = scatter ? left + ((s.xs != null ? s.xs[i] : i + 1) - xmin) / (xmax - xmin) * pw : left + (i + 0.5) * pw / Math.max(1, n);
                double y = bottom - (v - ty[0]) / (ty[1] - ty[0]) * ph;
                xy.add(new double[]{x, y, bottom - (base - ty[0]) / (ty[1] - ty[0]) * ph});
                pts.append(f(x)).append(',').append(f(y)).append(' ');
            }
            if (xy.isEmpty()) continue;
            String col = Ooxml.css(s.color);
            if (area) {
                StringBuilder poly = new StringBuilder(pts);
                for (int i = xy.size() - 1; i >= 0; i--) poly.append(f(xy.get(i)[0])).append(',').append(f(xy.get(i)[2])).append(' ');
                o.append("<polygon points=\"").append(poly).append("\" fill=\"").append(col).append("\" fill-opacity=\".55\" stroke=\"").append(col).append("\" stroke-width=\"1.5\"/>");
            } else {
                if (s.lineish || !scatter) o.append("<polyline points=\"").append(pts).append("\" fill=\"none\" stroke=\"").append(col).append("\" stroke-width=\"2.5\" stroke-linejoin=\"round\" stroke-linecap=\"round\"/>");
                if (s.markers && xy.size() <= 60) {
                    o.append("<g fill=\"").append(col).append("\">");
                    for (double[] p : xy) o.append("<circle cx=\"").append(f(p[0])).append("\" cy=\"").append(f(p[1])).append("\" r=\"").append(scatter && !s.lineish ? "4" : "3").append("\"/>");
                    o.append("</g>");
                }
            }
        }
        o.append("</svg>");
        return o.toString();
    }

    static double avgLen(List<String> c) {
        if (c.isEmpty()) return 3;
        double t = 0;
        for (String s : c) t += Math.min(14, s.length());
        return Math.max(2, t / c.size()) + 1;
    }

    static int legendRows(int items, int W) { return Math.max(1, (int) Math.ceil(items / (double) Math.max(1, W / 110))); }

    static void legend(StringBuilder o, List<String> names, int[] cols, int W, int y, String fg) {
        int per = Math.max(1, W / 110);
        int rows = legendRows(names.size(), W);
        for (int r = 0; r < rows; r++) {
            int from = r * per, to = Math.min(names.size(), from + per);
            double cell = W / (double) (to - from);
            for (int i = from; i < to; i++) {
                double x = (i - from) * cell + cell / 2;
                String nm = clip(names.get(i), 14);
                double tw = nm.length() * 6.6 + 14;
                double x0 = x - tw / 2;
                o.append("<rect x=\"").append(f(x0)).append("\" y=\"").append(y + r * 18 - 9).append("\" width=\"10\" height=\"10\" rx=\"2\" fill=\"").append(Ooxml.css(cols[i])).append("\"/>");
                o.append("<text x=\"").append(f(x0 + 14)).append("\" y=\"").append(y + r * 18).append("\" fill=\"").append(fg).append("\" fill-opacity=\".8\" font-size=\"12\">").append(Ooxml.esc(nm)).append("</text>");
            }
        }
    }

    static void pie(StringBuilder o, Ser s, Ooxml.Theme th, double cx, double cy, double r, int hole, String fg) {
        double tot = 0;
        for (double v : s.vals) if (!Double.isNaN(v) && v > 0) tot += v;
        if (tot <= 0 || r <= 4) return;
        double ri = hole > 0 ? r * Math.max(10, Math.min(90, hole)) / 100.0 : 0;
        double a = -Math.PI / 2;
        for (int i = 0; i < s.vals.length; i++) {
            double v = s.vals[i];
            if (Double.isNaN(v) || v <= 0) continue;
            double sw = v / tot * Math.PI * 2;
            if (sw >= Math.PI * 2 - 1e-6) sw = Math.PI * 2 - 1e-4;
            int col = s.ptColors.containsKey(i) ? s.ptColors.get(i) : palette(th, i);
            double x1 = cx + r * Math.cos(a), y1 = cy + r * Math.sin(a), x2 = cx + r * Math.cos(a + sw), y2 = cy + r * Math.sin(a + sw);
            int large = sw > Math.PI ? 1 : 0;
            o.append("<path d=\"M");
            if (ri > 0) {
                double ix1 = cx + ri * Math.cos(a + sw), iy1 = cy + ri * Math.sin(a + sw), ix2 = cx + ri * Math.cos(a), iy2 = cy + ri * Math.sin(a);
                o.append(f(x1)).append(',').append(f(y1)).append(" A").append(f(r)).append(',').append(f(r)).append(" 0 ").append(large).append(" 1 ").append(f(x2)).append(',').append(f(y2))
                        .append(" L").append(f(ix1)).append(',').append(f(iy1)).append(" A").append(f(ri)).append(',').append(f(ri)).append(" 0 ").append(large).append(" 0 ").append(f(ix2)).append(',').append(f(iy2));
            } else {
                o.append(f(cx)).append(',').append(f(cy)).append(" L").append(f(x1)).append(',').append(f(y1))
                        .append(" A").append(f(r)).append(',').append(f(r)).append(" 0 ").append(large).append(" 1 ").append(f(x2)).append(',').append(f(y2));
            }
            o.append(" Z\" fill=\"").append(Ooxml.css(col)).append("\" stroke=\"rgba(0,0,0,.22)\" stroke-width=\"1\"/>");
            if (sw > 0.38) {
                double mid = a + sw / 2, lr = ri > 0 ? (r + ri) / 2 : r * 0.64;
                int pct = (int) Math.round(v / tot * 100);
                o.append("<text x=\"").append(f(cx + lr * Math.cos(mid))).append("\" y=\"").append(f(cy + lr * Math.sin(mid) + 4)).append("\" text-anchor=\"middle\" font-size=\"12\" font-weight=\"600\" fill=\"")
                        .append(Ooxml.luminance(col) > 0.45 ? "#111" : "#fff").append("\">").append(pct).append("%</text>");
            }
            a += sw;
        }
    }

    static double[] ticks(double min, double max, boolean fromZero) {
        if (fromZero) { if (min > 0) min = 0; if (max < 0) max = 0; }
        // values further apart than a double can tell: without room for the steps the axis would never end
        double least = Math.max(Math.abs(min), Math.abs(max)) * 1e-9;
        if (max <= min) max = min + Math.max(1, least);
        else if (max - min < least) max = min + least;
        double step = nice((max - min) / 5);
        double lo = Math.floor(min / step + 1e-9) * step, hi = Math.ceil(max / step - 1e-9) * step;
        if (hi <= lo) hi = lo + step;
        return new double[]{lo, hi, step};
    }

    static double nice(double x) {
        double e = Math.pow(10, Math.floor(Math.log10(x)));
        double f = x / e;
        return (f < 1.5 ? 1 : f < 3 ? 2 : f < 7 ? 5 : 10) * e;
    }

    static String num(double v, boolean pct) {
        if (Math.abs(v) < 1e-12) v = 0;
        String s;
        double a = Math.abs(v);
        if (a >= 1e9) s = trim(v / 1e9) + "B";
        else if (a >= 1e6) s = trim(v / 1e6) + "M";
        else if (a >= 1e4) s = trim(v / 1e3) + "k";
        else s = trim(v);
        return pct ? s + "%" : s;
    }

    static String trim(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        String s = String.format(Locale.ROOT, "%.2f", v);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    static String clip(String s, int n) { return s.length() <= n ? s : s.substring(0, Math.max(1, n - 1)) + "…"; }

    static String f(double v) { return Ooxml.f(Math.round(v * 10) / 10.0); }
}
