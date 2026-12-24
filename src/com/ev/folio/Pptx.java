package com.ev.folio;

import com.ev.folio.Ooxml.X;
import java.util.*;
import java.util.zip.ZipFile;

/**
 * PowerPoint (.pptx) → slides drawn with absolutely positioned html (sizes in container-query units so they scale
 * with the slide), honouring layouts, masters, theme colours and text styles; speaker notes underneath.
 */
final class Pptx {
    static final int PER_SECTION = 40;

    final ZipFile z;
    final String presPath;
    final Map<String, Ooxml.Rel> presRels;
    long sw = 12192000, sh = 6858000;
    X defaultTextStyle;
    final Map<String, Master> masters = new HashMap<>();
    final Map<String, Layout> layouts = new HashMap<>();
    int ids, total;

    static class Part {
        String path;
        X root;
        Map<String, Ooxml.Rel> rels;
        final List<X> phs = new ArrayList<>();
        X bg;
        Map<String, String> clrMap;
        boolean showMasterSp = true;
    }
    static final class Master extends Part { Ooxml.Theme theme = new Ooxml.Theme(); X titleStyle, bodyStyle, otherStyle; }
    static final class Layout extends Part { Master m; }

    /** Everything a shape needs to resolve inherited properties. */
    static final class Ctx {
        Part part;          // owner of the shapes being drawn (rels for pictures)
        Layout layout;
        Master master;
        Ooxml.Theme th;
        Map<String, String> clrMap;
        int slideNo;
    }

    static final class Xf {
        final double ox, oy, sx, sy;
        Xf(double ox, double oy, double sx, double sy) { this.ox = ox; this.oy = oy; this.sx = sx; this.sy = sy; }
    }

    Pptx(ZipFile z) {
        this.z = z;
        presPath = Ooxml.mainPart(z, "ppt/presentation.xml");
        presRels = Ooxml.rels(z, presPath);
    }

    Office.Doc convert() throws Exception {
        X pres = Ooxml.parse(z, presPath);
        if (pres == null) throw new java.io.IOException("no presentation");
        X sz = pres.c("sldSz");
        if (sz != null) { sw = Math.max(1, sz.lnum("cx", sw)); sh = Math.max(1, sz.lnum("cy", sh)); }
        defaultTextStyle = pres.c("defaultTextStyle");
        List<String> slides = new ArrayList<>();
        X lst = pres.c("sldIdLst");
        if (lst != null) for (X s : lst.cs("sldId")) {
            Ooxml.Rel r = presRels.get(s.attr("r:id", ""));
            if (r != null && z.getEntry(r.target) != null) slides.add(r.target);
        }
        Office.Doc doc = new Office.Doc();
        StringBuilder sec = new StringBuilder();
        int inSec = 0;
        String ratio = Ooxml.f(sw / (double) sh);
        total = slides.size();
        for (int i = 0; i < slides.size(); i++) {
            if (inSec == PER_SECTION) { addSection(doc, sec, ratio); sec.setLength(0); inSec = 0; }
            String title;
            try {
                String[] r = slide(slides.get(i), i + 1, slides.size());
                sec.append(r[0]);
                title = r[1];
            } catch (Exception e) {
                sec.append("<div class=\"sw\" id=\"s").append(i + 1).append("\"><div class=\"slide broken\"></div><div class=\"cap\" data-n=\"")
                        .append(i + 1).append(" · couldn't draw this slide\"></div></div>\n");
                title = null;
            }
            Office.Toc t = new Office.Toc();
            t.title = title == null || title.isEmpty() ? "Slide " + (i + 1) : (i + 1) + ".  " + title;
            t.frag = "s" + (i + 1);
            t.sec = doc.sections.size();
            doc.toc.add(t);
            inSec++;
        }
        if (sec.length() > 0) addSection(doc, sec, ratio);
        return doc;
    }

    void addSection(Office.Doc doc, StringBuilder sec, String ratio) {
        Office.Section s = new Office.Section();
        s.cls = "folio-deck";
        s.html = "<div class=\"deck\" data-total=\"" + total + "\" style=\"--r:" + ratio + "\">\n" + sec + "</div>\n";
        doc.sections.add(s);
    }

    // ---------------- parts ----------------
    Master master(String path) {
        Master m = masters.get(path);
        if (m != null) return m;
        m = new Master();
        load(m, path);
        if (m.root != null) {
            X ts = m.root.c("txStyles");
            if (ts != null) { m.titleStyle = ts.c("titleStyle"); m.bodyStyle = ts.c("bodyStyle"); m.otherStyle = ts.c("otherStyle"); }
            X cm = m.root.c("clrMap");
            if (cm != null) { m.clrMap = new HashMap<>(); for (int i = 0; i < cm.a.length; i += 2) m.clrMap.put(cm.a[i], cm.a[i + 1]); }
            Ooxml.Rel t = Ooxml.relOfType(m.rels, "/theme");
            if (t != null) m.theme = Ooxml.theme(z, t.target);
        }
        masters.put(path, m);
        return m;
    }

    Layout layout(String path) {
        Layout l = layouts.get(path);
        if (l != null) return l;
        l = new Layout();
        load(l, path);
        Ooxml.Rel mr = Ooxml.relOfType(l.rels, "/slideMaster");
        l.m = mr != null ? master(mr.target) : new Master();
        layouts.put(path, l);
        return l;
    }

    void load(Part p, String path) {
        p.path = path;
        p.root = Ooxml.parse(z, path);
        p.rels = Ooxml.rels(z, path);
        if (p.root == null) return;
        String sm = p.root.attr("showMasterSp");
        p.showMasterSp = sm == null || !(sm.equals("0") || sm.equals("false"));
        X csld = p.root.c("cSld");
        if (csld != null) {
            p.bg = csld.c("bg");
            X tree = csld.c("spTree");
            if (tree != null) collectPh(tree, p.phs);
        }
        X ov = p.root.path("clrMapOvr", "overrideClrMapping");
        if (ov != null) { p.clrMap = new HashMap<>(); for (int i = 0; i < ov.a.length; i += 2) p.clrMap.put(ov.a[i], ov.a[i + 1]); }
    }

    static void collectPh(X tree, List<X> out) {
        for (X e : tree.els()) {
            if (e.n.equals("grpSp")) { collectPh(e, out); continue; }
            if (phOf(e) != null) out.add(e);
        }
    }

    static X phOf(X sp) {
        for (X nv : sp.els()) if (nv.n.startsWith("nv")) { X pr = nv.c("nvPr"); return pr == null ? null : pr.c("ph"); }
        return null;
    }

    static String cat(String type) {
        if (type == null) return "body";
        switch (type) {
            case "title": case "ctrTitle": return "title";
            case "dt": case "ftr": case "sldNum": case "hdr": return type;
            default: return "body";
        }
    }

    static X findPh(Part p, String type, String idx) {
        if (p == null) return null;
        if (idx != null) for (X sp : p.phs) { X ph = phOf(sp); if (ph != null && idx.equals(ph.attr("idx"))) return sp; }
        String c = cat(type);
        for (X sp : p.phs) { X ph = phOf(sp); if (ph != null && type != null && type.equals(ph.attr("type"))) return sp; }
        for (X sp : p.phs) { X ph = phOf(sp); if (ph != null && c.equals(cat(ph.attr("type")))) return sp; }
        return null;
    }

    // ---------------- slide ----------------
    /** {html, title}. */
    String[] slide(String path, int no, int count) {
        Part s = new Part();
        load(s, path);
        if (s.root == null) throw new IllegalStateException("bad slide");
        Ooxml.Rel lr = Ooxml.relOfType(s.rels, "/slideLayout");
        Layout l = lr != null ? layout(lr.target) : null;
        Master m = l != null ? l.m : new Master();
        Ctx c = new Ctx();
        c.layout = l;
        c.master = m;
        c.th = m.theme;
        c.clrMap = s.clrMap != null ? s.clrMap : l != null && l.clrMap != null ? l.clrMap : m.clrMap;
        c.slideNo = no;
        StringBuilder o = new StringBuilder();
        String hiddenAttr = s.root.attr("show");
        boolean hidden = "0".equals(hiddenAttr) || "false".equals(hiddenAttr);
        o.append("<div class=\"sw\" id=\"s").append(no).append("\"><div class=\"slide\" style=\"").append(background(s, l, m, c)).append("\">");
        Xf root = new Xf(0, 0, 1, 1);
        if (s.showMasterSp && (l == null || l.showMasterSp) && m.root != null) { c.part = m; tree(m.root, c, root, o, true); }
        if (s.showMasterSp && l != null && l.root != null) { c.part = l; tree(l.root, c, root, o, true); }
        c.part = s;
        tree(s.root, c, root, o, false);
        o.append("</div>");
        o.append("<div class=\"cap\" data-n=\"").append(no).append(" / ").append(count).append(hidden ? "  ·  hidden" : "").append("\"></div>");
        String notes = notes(s);
        if (notes != null) o.append("<div class=\"notes\">").append(notes).append("</div>");
        o.append("</div>\n");
        return new String[]{o.toString(), title(s)};
    }

    String title(Part s) {
        X tree = s.root.path("cSld", "spTree");
        if (tree == null) return null;
        List<X> sps = new ArrayList<>();
        tree.findAll("sp", sps);
        for (X sp : sps) {
            X ph = phOf(sp);
            if (ph == null) continue;
            String t = ph.attr("type", "");
            if (!t.equals("title") && !t.equals("ctrTitle")) continue;
            X tb = sp.c("txBody");
            if (tb == null) continue;
            StringBuilder sb = new StringBuilder();
            for (X p : tb.cs("p")) { String x = p.words(); if (!x.isEmpty()) { if (sb.length() > 0) sb.append(' '); sb.append(x); } }
            String r = sb.toString().replaceAll("\\s+", " ").trim();
            if (!r.isEmpty()) return r.length() > 100 ? r.substring(0, 100) + "…" : r;
        }
        return null;
    }

    String notes(Part s) {
        Ooxml.Rel nr = Ooxml.relOfType(s.rels, "/notesSlide");
        if (nr == null) return null;
        X n = Ooxml.parse(z, nr.target);
        X tree = n == null ? null : n.path("cSld", "spTree");
        if (tree == null) return null;
        StringBuilder o = new StringBuilder();
        List<X> sps = new ArrayList<>();
        tree.findAll("sp", sps);
        for (X sp : sps) {
            X ph = phOf(sp);
            if (ph == null || !"body".equals(ph.attr("type"))) continue;
            X tb = sp.c("txBody");
            if (tb == null) continue;
            for (X p : tb.cs("p")) {
                StringBuilder line = new StringBuilder();
                for (X r : p.els()) {
                    if (r.n.equals("r") || r.n.equals("fld")) { X t = r.c("t"); if (t != null) line.append(Ooxml.esc(t.text())); }
                    else if (r.n.equals("br")) line.append("<br>\n");
                }
                String t = line.toString();
                if (!t.trim().isEmpty()) o.append("<p>").append(t).append("</p>\n");
            }
        }
        return o.length() == 0 ? null : o.toString();
    }

    String background(Part s, Layout l, Master m, Ctx c) {
        Part[] order = {s, l, m};
        for (Part p : order) {
            if (p == null || p.bg == null) continue;
            X bgPr = p.bg.c("bgPr");
            if (bgPr != null) {
                String f = fillCss(bgPr, c, p, null);
                if (f != null) return "background:" + f + " !important";
                if (bgPr.c("noFill") != null) return "background:#FFFFFF !important";
            }
            X ref = p.bg.c("bgRef");
            if (ref != null) {
                Integer col = Ooxml.color(ref, c.th, c.clrMap, null);
                int idx = ref.num("idx", 0);
                X style = idx >= 1001 && c.th.bgFillStyles != null ? nth(c.th.bgFillStyles, idx - 1001) : null;
                if (style != null) {
                    X wrap = new X("w");
                    wrap.k = new ArrayList<>();
                    wrap.k.add(style);
                    String f = fillCss(wrap, c, p, col);
                    if (f != null) return "background:" + f + " !important";
                }
                if (col != null) return "background:" + Ooxml.css(col) + " !important";
            }
        }
        Integer bg1 = Ooxml.color(schemeEl("bg1"), c.th, c.clrMap, null);
        return "background:" + Ooxml.css(bg1 != null ? bg1 : 0xFFFFFFFF) + " !important";
    }

    static X nth(X parent, int i) {
        List<X> e = parent.els();
        return i >= 0 && i < e.size() ? e.get(i) : null;
    }

    static X schemeEl(String val) {
        X w = new X("w");
        X s = new X("schemeClr");
        s.a = new String[]{"val", val};
        w.k = new ArrayList<>();
        w.k.add(s);
        return w;
    }

    Integer scheme(String val, Ctx c) { return Ooxml.color(schemeEl(val), c.th, c.clrMap, null); }

    // ---------------- shape tree ----------------
    void tree(X root, Ctx c, Xf xf, StringBuilder o, boolean template) {
        X t = root.path("cSld", "spTree");
        if (t == null) t = root.c("spTree");
        if (t == null) return;
        children(t, c, xf, o, template);
    }

    void children(X t, Ctx c, Xf xf, StringBuilder o, boolean template) {
        for (X e : t.els()) {
            try { shape(e, c, xf, o, template); } catch (Exception ignored) {}
        }
    }

    void shape(X e, Ctx c, Xf xf, StringBuilder o, boolean template) {
        switch (e.n) {
            case "sp": sp(e, c, xf, o, template); break;
            case "pic": pic(e, c, xf, o, template); break;
            case "grpSp": group(e, c, xf, o, template); break;
            case "graphicFrame": frame(e, c, xf, o, template); break;
            case "cxnSp": connector(e, c, xf, o); break;
            case "AlternateContent": {
                X ch = e.c("Choice"), fb = e.c("Fallback");
                X use = ch;
                if (ch != null && fb != null && (ch.find("oMath") != null || ch.find("oMathPara") != null || ch.find("m") != null)) use = fb;
                if (use == null) use = fb;
                if (use != null) for (X x : use.els()) shape(x, c, xf, o, template);
                break;
            }
            default: break;
        }
    }

    static long[] off(X xfrm) {
        X off = xfrm.c("off"), ext = xfrm.c("ext");
        return new long[]{off == null ? 0 : off.lnum("x", 0), off == null ? 0 : off.lnum("y", 0), ext == null ? 0 : ext.lnum("cx", 0), ext == null ? 0 : ext.lnum("cy", 0)};
    }

    double[] box(long[] r, Xf xf) {
        double x = xf.ox + xf.sx * r[0], y = xf.oy + xf.sy * r[1], w = xf.sx * r[2], h = xf.sy * r[3];
        return new double[]{x, y, w, h};
    }

    String pos(double[] b) {
        return "left:" + Ooxml.f(b[0] / sw * 100) + "%;top:" + Ooxml.f(b[1] / sh * 100) + "%;width:" + Ooxml.f(b[2] / sw * 100) + "%;height:" + Ooxml.f(b[3] / sh * 100) + "%;";
    }

    String cq(double emu) { return Ooxml.f(emu / sw * 100) + "cqw"; }

    void group(X g, Ctx c, Xf xf, StringBuilder o, boolean template) {
        X pr = g.c("grpSpPr");
        X xfrm = pr == null ? null : pr.c("xfrm");
        Xf inner = xf;
        if (xfrm != null) {
            long[] r = off(xfrm);
            X choff = xfrm.c("chOff"), chext = xfrm.c("chExt");
            double chx = choff == null ? r[0] : choff.lnum("x", 0), chy = choff == null ? r[1] : choff.lnum("y", 0);
            double chcx = chext == null ? r[2] : chext.lnum("cx", 0), chcy = chext == null ? r[3] : chext.lnum("cy", 0);
            double kx = chcx > 0 ? r[2] / chcx : 1, ky = chcy > 0 ? r[3] / chcy : 1;
            inner = new Xf(xf.ox + xf.sx * (r[0] - chx * kx), xf.oy + xf.sy * (r[1] - chy * ky), xf.sx * kx, xf.sy * ky);
        }
        children(g, c, inner, o, template);
    }

    /** spPr of a shape, falling back to its layout / master placeholder. */
    static X spPr(X sp) { X p = sp.c("spPr"); return p; }

    void sp(X sp, Ctx c, Xf xf, StringBuilder o, boolean template) {
        X ph = phOf(sp);
        if (ph != null && template) return;
        String type = ph == null ? null : ph.attr("type");
        String idx = ph == null ? null : ph.attr("idx");
        X lph = ph != null ? findPh(c.layout, type, idx) : null;
        String effType = type != null ? type : lph != null && phOf(lph) != null ? phOf(lph).attr("type") : null;
        X mph = ph != null ? findPh(c.master, effType, null) : null;
        if (effType != null && (effType.equals("dt") || effType.equals("ftr") || effType.equals("sldNum") || effType.equals("hdr"))) {
            X tb = sp.c("txBody");
            if (tb == null || tb.text().trim().isEmpty()) { if (!"sldNum".equals(effType)) return; }
        }
        X pr = spPr(sp);
        X xfrm = pr == null ? null : pr.c("xfrm");
        if (xfrm == null && lph != null && lph.c("spPr") != null) xfrm = lph.c("spPr").c("xfrm");
        if (xfrm == null && mph != null && mph.c("spPr") != null) xfrm = mph.c("spPr").c("xfrm");
        if (xfrm == null) return;
        long[] r = off(xfrm);
        double[] b = box(r, xf);
        X style = sp.c("style");
        // geometry
        X geomSrc = pr;
        if (geomSrc == null || (geomSrc.c("prstGeom") == null && geomSrc.c("custGeom") == null)) geomSrc = lph != null ? lph.c("spPr") : null;
        String prst = "rect";
        X custGeom = null;
        if (geomSrc != null) {
            if (geomSrc.c("prstGeom") != null) prst = geomSrc.c("prstGeom").attr("prst", "rect");
            custGeom = geomSrc.c("custGeom");
        }
        if (prst.equals("line") || prst.contains("Connector")) { connector(sp, c, xf, o); return; }
        // fill and line
        String fill = fillOf(pr, style, c, lph, mph);
        String[] line = lineOf(pr, style, c, lph, mph);
        // text
        X tb = sp.c("txBody");
        double[] ins = custGeom == null ? textRect(prst, b[2], b[3], pr, lph) : null;
        String text = tb == null ? "" : text(tb, sp, lph, mph, effType, ph != null, style, c, ins);
        if (fill == null && line == null && text.isEmpty()) return;
        int rot = xfrm.num("rot", 0);
        boolean flipH = "1".equals(xfrm.attr("flipH")), flipV = "1".equals(xfrm.attr("flipV"));
        o.append("<div class=\"sp\" style=\"").append(pos(b));
        if (rot != 0) o.append("transform:rotate(").append(Ooxml.f(rot / 60000.0)).append("deg);");
        o.append("\">");
        if (fill != null || line != null) o.append(geometry(prst, custGeom, fill, line, b, flipH, flipV, pr, lph));
        if (!text.isEmpty()) o.append(text);
        o.append("</div>");
    }

    // ---------------- fills & lines ----------------
    String fillOf(X pr, X style, Ctx c, X lph, X mph) {
        if (pr != null) {
            if (pr.c("noFill") != null) return null;
            String f = fillCss(pr, c, c.part, null);
            if (f != null) return f;
        }
        if (style != null) {
            X fr = style.c("fillRef");
            if (fr != null && fr.num("idx", 0) > 0) {
                Integer col = Ooxml.color(fr, c.th, c.clrMap, null);
                X st = c.th.fillStyles == null ? null : nth(c.th.fillStyles, fr.num("idx", 1) - 1);
                if (st != null && !st.n.equals("solidFill")) {
                    X w = new X("w");
                    w.k = new ArrayList<>();
                    w.k.add(st);
                    String f = fillCss(w, c, c.part, col);
                    if (f != null) return f;
                }
                if (col != null) return Ooxml.css(col);
            }
        }
        for (X p : new X[]{lph, mph}) {
            if (p == null || p.c("spPr") == null) continue;
            X ppr = p.c("spPr");
            if (ppr.c("noFill") != null) return null;
            String f = fillCss(ppr, c, c.layout, null);
            if (f != null) return f;
        }
        return null;
    }

    /** CSS background for the first fill element under parent, or null. */
    String fillCss(X parent, Ctx c, Part owner, Integer ph) {
        for (X f : parent.els()) {
            switch (f.n) {
                case "solidFill": { Integer col = Ooxml.color(f, c.th, c.clrMap, ph); return col == null ? null : Ooxml.css(col); }
                case "gradFill": {
                    X gl = f.c("gsLst");
                    if (gl == null) return null;
                    StringBuilder sb = new StringBuilder();
                    for (X gs : gl.cs("gs")) {
                        Integer col = Ooxml.color(gs, c.th, c.clrMap, ph);
                        if (col == null) continue;
                        if (sb.length() > 0) sb.append(',');
                        sb.append(Ooxml.css(col)).append(' ').append(Ooxml.f(gs.num("pos", 0) / 1000.0)).append('%');
                    }
                    if (sb.length() == 0) return null;
                    if (f.c("path") != null) return "radial-gradient(circle at 50% 50%," + sb + ")";
                    X lin = f.c("lin");
                    double ang = lin == null ? 90 : lin.num("ang", 0) / 60000.0 + 90;
                    return "linear-gradient(" + Ooxml.f(ang) + "deg," + sb + ")";
                }
                case "blipFill": {
                    String url = blipUrl(f, owner);
                    return url == null ? null : "url(" + url + ") center/cover no-repeat";
                }
                case "pattFill": { X fg = f.c("fgClr"); Integer col = fg == null ? null : Ooxml.color(fg, c.th, c.clrMap, ph); return col == null ? null : Ooxml.css(col); }
                default: break;
            }
        }
        return null;
    }

    String blipUrl(X blipFill, Part owner) {
        X blip = blipFill.c("blip");
        if (blip == null || owner == null) return null;
        String rid = blip.attr("r:embed");
        X svg = blip.find("svgBlip");
        if (svg != null && svg.attr("r:embed") != null && owner.rels.get(svg.attr("r:embed")) != null) rid = svg.attr("r:embed");
        Ooxml.Rel r = rid == null ? null : owner.rels.get(rid);
        if (r == null || r.external || !Ooxml.webImage(r.target) || z.getEntry(r.target) == null) return null;
        return Ooxml.zurl(r.target);
    }

    /** {css colour, width in EMU, dash} or null. */
    String[] lineOf(X pr, X style, Ctx c, X lph, X mph) {
        X ln = pr == null ? null : pr.c("ln");
        if (ln == null) for (X p : new X[]{lph, mph}) if (ln == null && p != null && p.c("spPr") != null) ln = p.c("spPr").c("ln");
        Integer col = null;
        long w = -1;
        String dash = null;
        if (ln != null) {
            if (ln.c("noFill") != null) return null;
            X sf = ln.c("solidFill");
            if (sf != null) col = Ooxml.color(sf, c.th, c.clrMap, null);
            X gf = ln.c("gradFill");
            if (col == null && gf != null) { X gs = gf.find("gs"); if (gs != null) col = Ooxml.color(gs, c.th, c.clrMap, null); }
            w = ln.lnum("w", -1);
            X pd = ln.c("prstDash");
            if (pd != null && !"solid".equals(pd.attr("val"))) dash = pd.attr("val");
        }
        if (style != null && (col == null || w < 0)) {
            X lr = style.c("lnRef");
            if (lr != null && lr.num("idx", 0) > 0) {
                if (col == null && (ln == null || ln.c("solidFill") == null)) col = Ooxml.color(lr, c.th, c.clrMap, null);
                if (w < 0) {
                    X st = c.th.lineStyles == null ? null : nth(c.th.lineStyles, lr.num("idx", 1) - 1);
                    w = st == null ? 9525L * lr.num("idx", 1) : st.lnum("w", 9525);
                }
            }
        }
        if (col == null) return null;
        if (w < 0) w = 12700;
        return new String[]{Ooxml.css(col), String.valueOf(Math.max(3000, w)), dash};
    }

    // ---------------- geometry ----------------
    String geometry(String prst, X cust, String fill, String[] line, double[] b, boolean flipH, boolean flipV, X pr, X lph) {
        double ss = Math.min(b[2], b[3]);
        String radius = null;
        switch (prst) {
            case "rect": case "flowChartProcess": case "frame": case "wedgeRectCallout": case "flowChartPredefinedProcess": case "flowChartInternalStorage": case "textBox":
                radius = "";
                break;
            case "roundRect": case "flowChartAlternateProcess": case "wedgeRoundRectCallout": {
                double adj = adj(pr, lph, "adj", 16667);
                radius = cq(ss * adj / 100000.0);
                break;
            }
            case "ellipse": case "flowChartConnector": case "wedgeEllipseCallout": case "cloud": case "cloudCallout": case "flowChartOnlineStorage":
                radius = "50%";
                break;
            case "flowChartTerminator": radius = cq(ss / 2); break;
            case "round2SameRect": { double adj = adj(pr, lph, "adj1", 16667); String rr = cq(ss * adj / 100000.0); radius = rr + " " + rr + " 0 0"; break; }
            case "round1Rect": { double adj = adj(pr, lph, "adj", 16667); radius = "0 " + cq(ss * adj / 100000.0) + " 0 0"; break; }
            default: break;
        }
        if (cust == null && radius != null && fill != null) {
            StringBuilder s = new StringBuilder("<div class=\"g\" style=\"background:").append(fill).append(" !important;");
            if (!radius.isEmpty()) s.append("border-radius:").append(radius).append(';');
            if (line != null) s.append("border:").append(cq(Double.parseDouble(line[1]))).append(line[2] != null ? " dashed " : " solid ").append(line[0]).append(" !important;");
            return s.append("\"></div>").toString();
        }
        if (cust == null && radius != null && fill == null) {
            StringBuilder s = new StringBuilder("<div class=\"g\" style=\"");
            if (!radius.isEmpty()) s.append("border-radius:").append(radius).append(';');
            s.append("border:").append(cq(Double.parseDouble(line[1]))).append(line[2] != null ? " dashed " : " solid ").append(line[0]).append(" !important;");
            return s.append("\"></div>").toString();
        }
        // svg geometry in the shape's own units (EMU / 1000) so strokes stay uniform
        double W = Math.max(1, b[2] / 1000.0), H = Math.max(1, b[3] / 1000.0);
        String d;
        if (cust != null) d = custPath(cust, W, H);
        else d = presetPath(prst, W, H, b);
        if (d == null) d = "M0,0 L" + f(W) + ",0 L" + f(W) + "," + f(H) + " L0," + f(H) + " Z";
        StringBuilder s = new StringBuilder("<svg class=\"g\" viewBox=\"0 0 ").append(f(W)).append(' ').append(f(H)).append("\" preserveAspectRatio=\"none\"");
        if (flipH || flipV) s.append(" style=\"transform:scale(").append(flipH ? -1 : 1).append(',').append(flipV ? -1 : 1).append(")\"");
        s.append('>');
        String fillAttr = "none";
        if (fill != null) {
            if (fill.startsWith("linear-gradient") || fill.startsWith("radial-gradient")) {
                String id = "pg" + (++ids);
                s.append(svgGradient(fill, id));
                fillAttr = "url(#" + id + ")";
            } else if (fill.startsWith("url(")) fillAttr = "#888";
            else fillAttr = fill;
        }
        s.append("<path d=\"").append(d).append("\" fill=\"").append(fillAttr).append("\" fill-rule=\"evenodd\"");
        if (line != null) {
            s.append(" stroke=\"").append(line[0]).append("\" stroke-width=\"").append(f(Double.parseDouble(line[1]) / 1000.0)).append('"');
            if (line[2] != null) s.append(" stroke-dasharray=\"").append(f(Double.parseDouble(line[1]) / 250.0)).append('"');
        }
        s.append("/></svg>");
        return s.toString();
    }

    static String svgGradient(String css, String id) {
        boolean radial = css.startsWith("radial");
        String inner = css.substring(css.indexOf('(') + 1, css.lastIndexOf(')'));
        List<String> parts = splitTop(inner);
        StringBuilder s = new StringBuilder("<defs>");
        double ang = 90;
        int start = 0;
        if (!radial && !parts.isEmpty() && parts.get(0).endsWith("deg")) { ang = Double.parseDouble(parts.get(0).replace("deg", "")); start = 1; }
        if (radial) start = 1;
        if (radial) s.append("<radialGradient id=\"").append(id).append("\">");
        else {
            double a = Math.toRadians(ang - 90);
            double x1 = 50 - 50 * Math.cos(a), y1 = 50 - 50 * Math.sin(a), x2 = 50 + 50 * Math.cos(a), y2 = 50 + 50 * Math.sin(a);
            s.append("<linearGradient id=\"").append(id).append("\" x1=\"").append(f(x1)).append("%\" y1=\"").append(f(y1)).append("%\" x2=\"").append(f(x2)).append("%\" y2=\"").append(f(y2)).append("%\">");
        }
        for (int i = start; i < parts.size(); i++) {
            String p = parts.get(i).trim();
            int sp = p.lastIndexOf(' ');
            if (sp < 0) continue;
            s.append("<stop offset=\"").append(p.substring(sp + 1)).append("\" stop-color=\"").append(p.substring(0, sp)).append("\"/>");
        }
        s.append(radial ? "</radialGradient>" : "</linearGradient>").append("</defs>");
        return s.toString();
    }

    static List<String> splitTop(String s) {
        List<String> out = new ArrayList<>();
        int depth = 0, start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == ',' && depth == 0) { out.add(s.substring(start, i).trim()); start = i + 1; }
        }
        out.add(s.substring(start).trim());
        return out;
    }

    static double adj(X pr, X lph, String name, double def) {
        for (X p : new X[]{pr, lph == null ? null : lph.c("spPr")}) {
            if (p == null) continue;
            X av = p.find("avLst");
            if (av == null) continue;
            for (X gd : av.cs("gd")) {
                if (!name.equals(gd.attr("name"))) continue;
                String fm = gd.attr("fmla", "");
                if (fm.startsWith("val ")) try { return Double.parseDouble(fm.substring(4).trim()); } catch (Exception ignored) {}
            }
        }
        return def;
    }

    static String f(double v) { return Ooxml.f(v); }

    static String poly(double W, double H, double... pts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < pts.length; i += 2) sb.append(i == 0 ? "M" : " L").append(f(pts[i] * W / 100)).append(',').append(f(pts[i + 1] * H / 100));
        return sb.append(" Z").toString();
    }

    static String presetPath(String prst, double W, double H, double[] b) {
        double ss = Math.min(W, H);
        double kx = ss / W * 100, ky = ss / H * 100;   // 1% of the short side, in x / y percent
        switch (prst) {
            case "triangle": case "flowChartExtract": return poly(W, H, 50, 0, 100, 100, 0, 100);
            case "flowChartMerge": return poly(W, H, 0, 0, 100, 0, 50, 100);
            case "rtTriangle": return poly(W, H, 0, 0, 100, 100, 0, 100);
            case "diamond": case "flowChartDecision": return poly(W, H, 50, 0, 100, 50, 50, 100, 0, 50);
            case "parallelogram": case "flowChartInputOutput": { double d = 0.25 * kx; return poly(W, H, d, 0, 100, 0, 100 - d, 100, 0, 100); }
            case "trapezoid": case "flowChartManualOperation": { double d = 0.25 * kx; return poly(W, H, d, 0, 100 - d, 0, 100, 100, 0, 100); }
            case "pentagon": return poly(W, H, 50, 0, 100, 38.2, 81, 100, 19, 100, 0, 38.2);
            case "hexagon": case "flowChartPreparation": { double d = 0.25 * kx; return poly(W, H, d, 0, 100 - d, 0, 100, 50, 100 - d, 100, d, 100, 0, 50); }
            case "octagon": { double dx = 0.293 * kx, dy = 0.293 * ky; return poly(W, H, dx, 0, 100 - dx, 0, 100, dy, 100, 100 - dy, 100 - dx, 100, dx, 100, 0, 100 - dy, 0, dy); }
            case "homePlate": { double d = 0.5 * kx; return poly(W, H, 0, 0, 100 - d, 0, 100, 50, 100 - d, 100, 0, 100); }
            case "chevron": { double d = 0.5 * kx; return poly(W, H, 0, 0, 100 - d, 0, 100, 50, 100 - d, 100, 0, 100, d, 50); }
            case "rightArrow": { double hx = 100 - 0.5 * kx; return poly(W, H, 0, 25, hx, 25, hx, 0, 100, 50, hx, 100, hx, 75, 0, 75); }
            case "leftArrow": { double hx = 0.5 * kx; return poly(W, H, 100, 25, hx, 25, hx, 0, 0, 50, hx, 100, hx, 75, 100, 75); }
            case "upArrow": { double hy = 0.5 * ky; return poly(W, H, 25, 100, 25, hy, 0, hy, 50, 0, 100, hy, 75, hy, 75, 100); }
            case "downArrow": { double hy = 100 - 0.5 * ky; return poly(W, H, 25, 0, 25, hy, 0, hy, 50, 100, 100, hy, 75, hy, 75, 0); }
            case "leftRightArrow": { double d = 0.5 * kx; return poly(W, H, 0, 50, d, 0, d, 25, 100 - d, 25, 100 - d, 0, 100, 50, 100 - d, 100, 100 - d, 75, d, 75, d, 100); }
            case "notchedRightArrow": { double hx = 100 - 0.5 * kx, n = 0.25 * kx; return poly(W, H, 0, 25, hx, 25, hx, 0, 100, 50, hx, 100, hx, 75, 0, 75, n, 50); }
            case "plus": case "mathPlus": case "flowChartOr": { double dx = 0.25 * kx, dy = 0.25 * ky; return poly(W, H, dx, 0, 100 - dx, 0, 100 - dx, dy, 100, dy, 100, 100 - dy, 100 - dx, 100 - dy, 100 - dx, 100, dx, 100, dx, 100 - dy, 0, 100 - dy, 0, dy, dx, dy); }
            case "snip1Rect": { double dx = 0.1667 * kx, dy = 0.1667 * ky; return poly(W, H, 0, 0, 100 - dx, 0, 100, dy, 100, 100, 0, 100); }
            case "snip2SameRect": { double dx = 0.1667 * kx, dy = 0.1667 * ky; return poly(W, H, dx, 0, 100 - dx, 0, 100, dy, 100, 100, 0, 100, 0, dy); }
            case "flowChartDocument": return "M0,0 L" + f(W) + ",0 L" + f(W) + "," + f(H * .83) + " C" + f(W * .7) + "," + f(H * .7) + " " + f(W * .35) + "," + f(H * 1.08) + " 0," + f(H * .9) + " Z";
            case "star4": case "star5": case "star6": case "star8": case "star10": case "star12": case "star16": case "star24": case "star32": {
                int n = Integer.parseInt(prst.substring(4));
                double inner = n == 4 ? 0.25 : n == 5 ? 0.38 : n <= 8 ? 0.6 : 0.75;
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < n * 2; i++) {
                    double a = -Math.PI / 2 + i * Math.PI / n, r = i % 2 == 0 ? 50 : 50 * inner;
                    sb.append(i == 0 ? "M" : " L").append(f((50 + r * Math.cos(a)) * W / 100)).append(',').append(f((50 + r * Math.sin(a)) * H / 100));
                }
                return sb.append(" Z").toString();
            }
            case "heart": return "M" + f(W * .5) + "," + f(H) + " C" + f(W * .1) + "," + f(H * .7) + " 0," + f(H * .45) + " 0," + f(H * .28) + " C0," + f(H * .1) + " " + f(W * .15) + ",0 " + f(W * .28) + ",0 C" + f(W * .4) + ",0 " + f(W * .48) + "," + f(H * .08) + " " + f(W * .5) + "," + f(H * .18)
                    + " C" + f(W * .52) + "," + f(H * .08) + " " + f(W * .6) + ",0 " + f(W * .72) + ",0 C" + f(W * .85) + ",0 " + f(W) + "," + f(H * .1) + " " + f(W) + "," + f(H * .28) + " C" + f(W) + "," + f(H * .45) + " " + f(W * .9) + "," + f(H * .7) + " " + f(W * .5) + "," + f(H) + " Z";
            case "donut": {
                double t = 0.25 * ss;
                return ellipse(W / 2, H / 2, W / 2, H / 2) + " " + ellipse(W / 2, H / 2, Math.max(0.1, W / 2 - t), Math.max(0.1, H / 2 - t));
            }
            case "arc": return "M" + f(W / 2) + ",0 A" + f(W / 2) + "," + f(H / 2) + " 0 0 1 " + f(W) + "," + f(H / 2);
            case "can": case "flowChartMagneticDisk": {
                double ry = Math.min(H * .25, H * .12 + 1);
                return "M0," + f(ry) + " A" + f(W / 2) + "," + f(ry) + " 0 0 1 " + f(W) + "," + f(ry) + " L" + f(W) + "," + f(H - ry) + " A" + f(W / 2) + "," + f(ry) + " 0 0 1 0," + f(H - ry) + " Z "
                        + "M0," + f(ry) + " A" + f(W / 2) + "," + f(ry) + " 0 0 0 " + f(W) + "," + f(ry);
            }
            default: return null;
        }
    }

    static String ellipse(double cx, double cy, double rx, double ry) {
        return "M" + f(cx - rx) + "," + f(cy) + " A" + f(rx) + "," + f(ry) + " 0 1 0 " + f(cx + rx) + "," + f(cy) + " A" + f(rx) + "," + f(ry) + " 0 1 0 " + f(cx - rx) + "," + f(cy) + " Z";
    }

    static String custPath(X cust, double W, double H) {
        X pl = cust.c("pathLst");
        if (pl == null) return null;
        StringBuilder d = new StringBuilder();
        for (X path : pl.cs("path")) {
            double pw = path.lnum("w", 0), ph = path.lnum("h", 0);
            double kx = pw > 0 ? W / pw : 1 / 1000.0, ky = ph > 0 ? H / ph : 1 / 1000.0;
            double cx = 0, cy = 0;
            for (X cmd : path.els()) {
                List<X> pts = cmd.cs("pt");
                switch (cmd.n) {
                    case "moveTo":
                        if (pts.isEmpty()) break;
                        cx = pts.get(0).lnum("x", 0); cy = pts.get(0).lnum("y", 0);
                        d.append('M').append(f(cx * kx)).append(',').append(f(cy * ky)).append(' ');
                        break;
                    case "lnTo":
                        if (pts.isEmpty()) break;
                        cx = pts.get(0).lnum("x", 0); cy = pts.get(0).lnum("y", 0);
                        d.append('L').append(f(cx * kx)).append(',').append(f(cy * ky)).append(' ');
                        break;
                    case "cubicBezTo":
                        if (pts.size() < 3) break;
                        d.append('C');
                        for (X p : pts) d.append(f(p.lnum("x", 0) * kx)).append(',').append(f(p.lnum("y", 0) * ky)).append(' ');
                        cx = pts.get(2).lnum("x", 0); cy = pts.get(2).lnum("y", 0);
                        break;
                    case "quadBezTo":
                        if (pts.size() < 2) break;
                        d.append('Q');
                        for (X p : pts) d.append(f(p.lnum("x", 0) * kx)).append(',').append(f(p.lnum("y", 0) * ky)).append(' ');
                        cx = pts.get(1).lnum("x", 0); cy = pts.get(1).lnum("y", 0);
                        break;
                    case "arcTo": {
                        double wr = cmd.lnum("wR", 0), hr = cmd.lnum("hR", 0);
                        double st = Math.toRadians(cmd.lnum("stAng", 0) / 60000.0), swA = Math.toRadians(cmd.lnum("swAng", 0) / 60000.0);
                        if (wr <= 0 || hr <= 0) break;
                        double t0 = Math.atan2(wr * Math.sin(st), hr * Math.cos(st));
                        double t1 = Math.atan2(wr * Math.sin(st + swA), hr * Math.cos(st + swA));
                        double ocx = cx - wr * Math.cos(t0), ocy = cy - hr * Math.sin(t0);
                        double ex = ocx + wr * Math.cos(t1), ey = ocy + hr * Math.sin(t1);
                        int large = Math.abs(swA) > Math.PI ? 1 : 0, sweep = swA > 0 ? 1 : 0;
                        d.append('A').append(f(wr * kx)).append(',').append(f(hr * ky)).append(" 0 ").append(large).append(' ').append(sweep).append(' ').append(f(ex * kx)).append(',').append(f(ey * ky)).append(' ');
                        cx = ex; cy = ey;
                        break;
                    }
                    case "close": d.append("Z "); break;
                    default: break;
                }
            }
        }
        return d.length() == 0 ? null : d.toString().trim();
    }

    // ---------------- connectors ----------------
    void connector(X e, Ctx c, Xf xf, StringBuilder o) {
        X pr = e.c("spPr");
        X xfrm = pr == null ? null : pr.c("xfrm");
        if (xfrm == null) return;
        long[] r = off(xfrm);
        double[] b = box(r, xf);
        String[] line = lineOf(pr, e.c("style"), c, null, null);
        if (line == null) return;
        boolean flipH = "1".equals(xfrm.attr("flipH")), flipV = "1".equals(xfrm.attr("flipV"));
        double lw = Double.parseDouble(line[1]);
        double minSide = lw * 2;
        if (b[2] < minSide) { b[0] -= (minSide - b[2]) / 2; b[2] = minSide; }
        if (b[3] < minSide) { b[1] -= (minSide - b[3]) / 2; b[3] = minSide; }
        double W = b[2] / 1000.0, H = b[3] / 1000.0;
        double x1 = flipH ? W : 0, x2 = flipH ? 0 : W, y1 = flipV ? H : 0, y2 = flipV ? 0 : H;
        if (r[3] == 0) { y1 = y2 = H / 2; }
        if (r[2] == 0) { x1 = x2 = W / 2; }
        String prst = pr.c("prstGeom") == null ? "line" : pr.c("prstGeom").attr("prst", "line");
        String d;
        if (prst.startsWith("bentConnector") && r[2] > 0 && r[3] > 0) d = "M" + f(x1) + "," + f(y1) + " L" + f(W / 2) + "," + f(y1) + " L" + f(W / 2) + "," + f(y2) + " L" + f(x2) + "," + f(y2);
        else if (prst.startsWith("curvedConnector") && r[2] > 0 && r[3] > 0) d = "M" + f(x1) + "," + f(y1) + " C" + f(W / 2) + "," + f(y1) + " " + f(W / 2) + "," + f(y2) + " " + f(x2) + "," + f(y2);
        else d = "M" + f(x1) + "," + f(y1) + " L" + f(x2) + "," + f(y2);
        int rot = xfrm.num("rot", 0);
        StringBuilder s = new StringBuilder("<div class=\"sp\" style=\"").append(pos(b));
        if (rot != 0) s.append("transform:rotate(").append(Ooxml.f(rot / 60000.0)).append("deg);");
        s.append("\"><svg class=\"g\" viewBox=\"0 0 ").append(f(W)).append(' ').append(f(H)).append("\" preserveAspectRatio=\"none\" style=\"overflow:visible\">");
        X ln = pr.c("ln");
        String head = ln != null && ln.c("headEnd") != null ? ln.c("headEnd").attr("type", "none") : "none";
        String tail = ln != null && ln.c("tailEnd") != null ? ln.c("tailEnd").attr("type", "none") : "none";
        String mid = "m" + (++ids);
        if (!head.equals("none") || !tail.equals("none"))
            s.append("<defs><marker id=\"").append(mid).append("\" viewBox=\"0 0 10 10\" refX=\"7\" refY=\"5\" markerWidth=\"4\" markerHeight=\"4\" orient=\"auto-start-reverse\"><path d=\"M0,0 L10,5 L0,10 z\" fill=\"")
                    .append(line[0]).append("\"/></marker></defs>");
        s.append("<path d=\"").append(d).append("\" fill=\"none\" stroke=\"").append(line[0]).append("\" stroke-width=\"").append(f(lw / 1000.0)).append("\" stroke-linecap=\"round\"");
        if (line[2] != null) s.append(" stroke-dasharray=\"").append(f(lw / 250.0)).append('"');
        if (!head.equals("none")) s.append(" marker-start=\"url(#").append(mid).append(")\"");
        if (!tail.equals("none")) s.append(" marker-end=\"url(#").append(mid).append(")\"");
        s.append("/></svg></div>");
        o.append(s);
    }

    // ---------------- pictures ----------------
    void pic(X p, Ctx c, Xf xf, StringBuilder o, boolean template) {
        X ph = phOf(p);
        if (ph != null && template) return;
        X pr = p.c("spPr");
        X xfrm = pr == null ? null : pr.c("xfrm");
        if (xfrm == null && ph != null) {
            X lph = findPh(c.layout, ph.attr("type"), ph.attr("idx"));
            if (lph != null && lph.c("spPr") != null) xfrm = lph.c("spPr").c("xfrm");
            if (xfrm == null) { X mph = findPh(c.master, ph.attr("type"), null); if (mph != null && mph.c("spPr") != null) xfrm = mph.c("spPr").c("xfrm"); }
        }
        X bf = p.c("blipFill");
        if (xfrm == null || bf == null) return;
        String url = blipUrl(bf, c.part);
        if (url == null) return;
        double[] b = box(off(xfrm), xf);
        double l = 0, t = 0, r = 0, bo = 0;
        X sr = bf.c("srcRect");
        if (sr != null) { l = sr.num("l", 0) / 100000.0; t = sr.num("t", 0) / 100000.0; r = sr.num("r", 0) / 100000.0; bo = sr.num("b", 0) / 100000.0; }
        double w = 100 / Math.max(0.01, 1 - l - r), h = 100 / Math.max(0.01, 1 - t - bo);
        int rot = xfrm.num("rot", 0);
        boolean flipH = "1".equals(xfrm.attr("flipH")), flipV = "1".equals(xfrm.attr("flipV"));
        String prst = pr != null && pr.c("prstGeom") != null ? pr.c("prstGeom").attr("prst", "rect") : "rect";
        StringBuilder s = new StringBuilder("<div class=\"sp pic\" style=\"").append(pos(b));
        StringBuilder tf = new StringBuilder();
        if (rot != 0) tf.append("rotate(").append(Ooxml.f(rot / 60000.0)).append("deg) ");
        if (flipH || flipV) tf.append("scale(").append(flipH ? -1 : 1).append(',').append(flipV ? -1 : 1).append(')');
        if (tf.length() > 0) s.append("transform:").append(tf.toString().trim()).append(';');
        if (prst.equals("ellipse")) s.append("border-radius:50%;");
        else if (prst.equals("roundRect")) s.append("border-radius:").append(cq(Math.min(b[2], b[3]) * adj(pr, null, "adj", 16667) / 100000.0)).append(';');
        String[] line = lineOf(pr, p.c("style"), c, null, null);
        if (line != null) s.append("box-shadow:inset 0 0 0 ").append(cq(Double.parseDouble(line[1]))).append(' ').append(line[0]).append(';');
        s.append("\"><img src=\"").append(url).append("\" alt=\"\" style=\"left:").append(Ooxml.f(-l * w)).append("%;top:").append(Ooxml.f(-t * h))
                .append("%;width:").append(Ooxml.f(w)).append("%;height:").append(Ooxml.f(h)).append("%\"></div>");
        o.append(s);
    }

    // ---------------- graphic frames: tables, charts, diagrams, objects ----------------
    void frame(X g, Ctx c, Xf xf, StringBuilder o, boolean template) {
        if (phOf(g) != null && template) return;
        X xfrm = g.c("xfrm");
        if (xfrm == null) return;
        long[] r = off(xfrm);
        double[] b = box(r, xf);
        X gd = g.path("graphic", "graphicData");
        if (gd == null) return;
        String uri = gd.attr("uri", "");
        if (gd.c("tbl") != null) { table(gd.c("tbl"), b, c, o); return; }
        if (uri.endsWith("/chart") || gd.c("chart") != null) {
            X ch = gd.c("chart");
            Ooxml.Rel rel = ch == null ? null : c.part.rels.get(ch.attr("r:id", ""));
            X cs = rel == null ? null : Ooxml.parse(z, rel.target);
            Integer tx = scheme("tx1", c);
            int H = (int) Math.max(120, Math.min(1400, Math.round(480 * b[3] / Math.max(1, b[2]))));
            String svg = cs == null ? null : Chart.svg(cs, c.th, 480, H, tx == null ? null : Ooxml.css(tx));
            if (svg != null) o.append("<div class=\"sp chart\" style=\"").append(pos(b)).append("\">").append(svg).append("</div>");
            return;
        }
        if (uri.endsWith("/diagram") || gd.c("relIds") != null) { diagram(gd.c("relIds"), r, xf, c, o); return; }
        List<X> pics = new ArrayList<>();
        gd.findAll("pic", pics);
        if (!pics.isEmpty()) {
            X p = pics.get(0);
            X bf = p.c("blipFill");
            String url = bf == null ? null : blipUrl(bf, c.part);
            if (url != null) o.append("<div class=\"sp pic\" style=\"").append(pos(b)).append("\"><img src=\"").append(url).append("\" alt=\"\" style=\"left:0;top:0;width:100%;height:100%\"></div>");
        }
    }

    void diagram(X relIds, long[] r, Xf xf, Ctx c, StringBuilder o) {
        if (relIds == null) return;
        Ooxml.Rel dm = c.part.rels.get(relIds.attr("r:dm", ""));
        X data = dm == null ? null : Ooxml.parse(z, dm.target);
        String drawingPath = null;
        if (data != null) {
            X ext = data.find("dataModelExt");
            String rid = ext == null ? null : ext.attr("relId");
            Ooxml.Rel dr = rid == null ? null : c.part.rels.get(rid);
            if (dr != null) drawingPath = dr.target;
        }
        if (drawingPath == null) {
            Ooxml.Rel dr = Ooxml.relOfType(c.part.rels, "/diagramDrawing");
            if (dr != null) drawingPath = dr.target;
        }
        X drawing = drawingPath == null ? null : Ooxml.parse(z, drawingPath);
        if (drawing != null) {
            Part p = new Part();
            p.path = drawingPath;
            p.rels = Ooxml.rels(z, drawingPath);
            Part saved = c.part;
            c.part = p;
            Xf inner = new Xf(xf.ox + xf.sx * r[0], xf.oy + xf.sy * r[1], xf.sx, xf.sy);
            X tree = drawing.c("spTree");
            if (tree != null) children(tree, c, inner, o, false);
            c.part = saved;
            return;
        }
        if (data == null) return;
        StringBuilder t = new StringBuilder();
        X lst = data.c("ptLst");
        if (lst != null) for (X pt : lst.cs("pt")) {
            String type = pt.attr("type", "node");
            if (!type.equals("node")) continue;
            X tx = pt.c("t");
            if (tx == null) continue;
            String s = tx.text().trim();
            if (!s.isEmpty()) t.append("<div class=\"pp\">• ").append(Ooxml.esc(s)).append("</div>");
        }
        if (t.length() == 0) return;
        Integer col = scheme("tx1", c);
        o.append("<div class=\"sp\" style=\"").append(pos(box(r, xf))).append("\"><div class=\"tx\" style=\"justify-content:center;font-size:").append(cq(16 * 12700))
                .append(";color:").append(Ooxml.css(col == null ? 0xFF000000 : col)).append(" !important\">").append(t).append("</div></div>");
    }

    void table(X tbl, double[] b, Ctx c, StringBuilder o) {
        X grid = tbl.c("tblGrid");
        List<Long> widths = new ArrayList<>();
        long tot = 0;
        if (grid != null) for (X gc : grid.cs("gridCol")) { long w = gc.lnum("w", 0); widths.add(w); tot += w; }
        X tp = tbl.c("tblPr");
        boolean firstRow = tp != null && "1".equals(tp.attr("firstRow")), bandRow = tp != null && "1".equals(tp.attr("bandRow"));
        boolean styled = tp != null && (tp.c("tableStyleId") != null || firstRow || bandRow);
        Integer acc = scheme("accent1", c), lt = scheme("lt1", c), dk = scheme("tx1", c);
        if (acc == null) acc = 0xFF4472C4;
        if (lt == null) lt = 0xFFFFFFFF;
        if (dk == null) dk = 0xFF000000;
        StringBuilder s = new StringBuilder("<div class=\"sp\" style=\"").append(pos(new double[]{b[0], b[1], b[2], b[3]})).append("height:auto;\"><table class=\"pt\"><colgroup>");
        for (long w : widths) s.append("<col style=\"width:").append(Ooxml.f(tot > 0 ? w * 100.0 / tot : 100.0 / widths.size())).append("%\">");
        s.append("</colgroup>");
        List<X> rows = tbl.cs("tr");
        for (int ri = 0; ri < rows.size(); ri++) {
            X tr = rows.get(ri);
            s.append("<tr style=\"height:").append(cq(tr.lnum("h", 0))).append("\">");
            for (X tc : tr.cs("tc")) {
                if ("1".equals(tc.attr("hMerge")) || "1".equals(tc.attr("vMerge"))) continue;
                s.append("<td");
                int gs = tc.num("gridSpan", 1), rs = tc.num("rowSpan", 1);
                if (gs > 1) s.append(" colspan=\"").append(gs).append('"');
                if (rs > 1) s.append(" rowspan=\"").append(rs).append('"');
                X pr = tc.c("tcPr");
                String fill = pr == null ? null : fillCss(pr, c, c.part, null);
                boolean head = styled && firstRow && ri == 0;
                Integer textCol = null;
                if (fill == null && (pr == null || pr.c("noFill") == null) && styled) {
                    if (head) { fill = Ooxml.css(acc); textCol = lt; }
                    else if (bandRow) fill = Ooxml.css(mix(acc, lt, ((ri - (firstRow ? 1 : 0)) % 2 == 0) ? 0.40 : 0.20));
                    else fill = Ooxml.css(mix(acc, lt, 0.2));
                }
                StringBuilder st = new StringBuilder();
                if (fill != null) st.append("background:").append(fill).append(" !important;");
                long ml = pr == null ? 91440 : pr.lnum("marL", 91440), mr = pr == null ? 91440 : pr.lnum("marR", 91440);
                long mt = pr == null ? 45720 : pr.lnum("marT", 45720), mb = pr == null ? 45720 : pr.lnum("marB", 45720);
                st.append("padding:").append(cq(mt)).append(' ').append(cq(mr)).append(' ').append(cq(mb)).append(' ').append(cq(ml)).append(';');
                String anchor = pr == null ? "t" : pr.attr("anchor", "t");
                st.append("vertical-align:").append(anchor.equals("ctr") ? "middle" : anchor.equals("b") ? "bottom" : "top").append(';');
                st.append("border:").append(cq(12700)).append(" solid ").append(styled ? Ooxml.css(lt) : "rgba(0,0,0,.25)").append(" !important;");
                if (pr != null) for (String side : new String[]{"lnL", "lnR", "lnT", "lnB"}) {
                    X ln = pr.c(side);
                    if (ln == null) continue;
                    String css = side.equals("lnL") ? "left" : side.equals("lnR") ? "right" : side.equals("lnT") ? "top" : "bottom";
                    if (ln.c("noFill") != null) { st.append("border-").append(css).append(":0 !important;"); continue; }
                    X sf = ln.c("solidFill");
                    Integer col = sf == null ? null : Ooxml.color(sf, c.th, c.clrMap, null);
                    if (col != null) st.append("border-").append(css).append(':').append(cq(Math.max(3000, ln.lnum("w", 12700)))).append(" solid ").append(Ooxml.css(col)).append(" !important;");
                }
                s.append(" style=\"").append(st).append("\">");
                X txb = tc.c("txBody");
                if (txb != null) s.append(paragraphs(txb, null, new ArrayList<X>(), "other", c, dk, head, 1, 0, textCol != null ? new Object[]{textCol, null} : null));
                s.append("</td>");
            }
            s.append("</tr>");
        }
        s.append("</table></div>");
        o.append(s);
    }

    static int mix(int a, int b, double t) {
        int r = (int) Math.round(((a >> 16) & 255) * t + ((b >> 16) & 255) * (1 - t));
        int g = (int) Math.round(((a >> 8) & 255) * t + ((b >> 8) & 255) * (1 - t));
        int bl = (int) Math.round((a & 255) * t + (b & 255) * (1 - t));
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    // ---------------- text ----------------
    X lvlPr(X lstStyle, int lvl) { return lstStyle == null ? null : lstStyle.c("lvl" + (lvl + 1) + "pPr"); }

    /** Extra insets (EMU: left, top, right, bottom) of a preset shape's text rectangle inside its bounds. */
    static double[] textRect(String prst, double w, double h, X pr, X lph) {
        double ss = Math.min(w, h);
        switch (prst) {
            case "ellipse": case "flowChartConnector": case "donut": case "wedgeEllipseCallout": return new double[]{w * .146, h * .146, w * .146, h * .146};
            case "cloud": case "cloudCallout": return new double[]{w * .16, h * .2, w * .16, h * .2};
            case "roundRect": case "flowChartAlternateProcess": case "wedgeRoundRectCallout": {
                double r = ss * adj(pr, lph, "adj", 16667) / 100000.0 * 0.29289;
                return new double[]{r, r, r, r};
            }
            case "triangle": case "flowChartExtract": return new double[]{w * .25, h * .5, w * .25, 0};
            case "flowChartMerge": return new double[]{w * .25, 0, w * .25, h * .5};
            case "rtTriangle": return new double[]{w / 12, h * 7 / 12, w * 5 / 12, h / 12};
            case "diamond": case "flowChartDecision": return new double[]{w * .25, h * .25, w * .25, h * .25};
            case "chevron": return new double[]{ss * .5, 0, ss * .5, 0};
            case "homePlate": return new double[]{0, 0, ss * .25, 0};
            case "hexagon": case "flowChartPreparation": return new double[]{ss * .18, h * .1, ss * .18, h * .1};
            case "octagon": return new double[]{ss * .146, ss * .146, ss * .146, ss * .146};
            case "pentagon": return new double[]{w * .19, h * .24, w * .19, 0};
            case "parallelogram": case "flowChartInputOutput": case "trapezoid": case "flowChartManualOperation": return new double[]{ss * .17, h * .08, ss * .17, h * .08};
            case "star4": return new double[]{w * .3, h * .3, w * .3, h * .3};
            case "star5": return new double[]{w * .2, h * .38, w * .2, h * .2};
            case "star6": case "star7": case "star8": return new double[]{w * .17, h * .2, w * .17, h * .2};
            case "rightArrow": case "notchedRightArrow": return new double[]{0, h * .25, ss * .25, h * .25};
            case "leftArrow": return new double[]{ss * .25, h * .25, 0, h * .25};
            case "leftRightArrow": return new double[]{ss * .25, h * .25, ss * .25, h * .25};
            case "upArrow": return new double[]{w * .25, ss * .25, w * .25, 0};
            case "downArrow": return new double[]{w * .25, 0, w * .25, ss * .25};
            case "plus": case "flowChartOr": return new double[]{0, ss * .25, 0, ss * .25};
            case "heart": return new double[]{w * .15, h * .15, w * .15, h * .3};
            case "can": case "flowChartMagneticDisk": return new double[]{0, h * .25, 0, h * .05};
            case "flowChartDocument": return new double[]{0, 0, 0, h * .2};
            default: return null;
        }
    }

    String text(X tb, X sp, X lph, X mph, String type, boolean isPh, X style, Ctx c, double[] ins) {
        // bodyPr chain
        List<X> bodies = new ArrayList<>();
        bodies.add(tb.c("bodyPr"));
        if (lph != null && lph.c("txBody") != null) bodies.add(lph.c("txBody").c("bodyPr"));
        if (mph != null && mph.c("txBody") != null) bodies.add(mph.c("txBody").c("bodyPr"));
        String anchor = battr(bodies, "anchor", "t");
        long lI = parseL(battr(bodies, "lIns", "91440"), 91440), tI = parseL(battr(bodies, "tIns", "45720"), 45720);
        long rI = parseL(battr(bodies, "rIns", "91440"), 91440), bI = parseL(battr(bodies, "bIns", "45720"), 45720);
        String wrap = battr(bodies, "wrap", "square");
        String vert = battr(bodies, "vert", "horz");
        double scale = 1, lnRed = 0;
        X bp = tb.c("bodyPr");
        X na = bp == null ? null : bp.c("normAutofit");
        if (na != null) { scale = na.num("fontScale", 100000) / 100000.0; lnRed = na.num("lnSpcReduction", 0) / 100000.0; }
        // list-style chain for this shape
        List<X> lsts = new ArrayList<>();
        lsts.add(tb.c("lstStyle"));
        if (lph != null && lph.c("txBody") != null) lsts.add(lph.c("txBody").c("lstStyle"));
        if (mph != null && mph.c("txBody") != null) lsts.add(mph.c("txBody").c("lstStyle"));
        String cat = isPh ? cat(type) : "other";
        Integer fontRef = null;
        String fontFace = null;
        if (style != null && style.c("fontRef") != null) {
            X fr = style.c("fontRef");
            fontRef = Ooxml.color(fr, c.th, c.clrMap, null);
            fontFace = "major".equals(fr.attr("idx")) ? c.th.major : c.th.minor;
        }
        Integer def = scheme("tx1", c);
        String inner = paragraphs(tb, sp, lsts, cat, c, def == null ? 0xFF000000 : def, false, scale, lnRed, new Object[]{fontRef, fontFace});
        if (inner.isEmpty()) return "";
        if (ins == null) ins = new double[4];
        StringBuilder s = new StringBuilder("<div class=\"tx\" style=\"padding:").append(cq(tI + ins[1])).append(' ').append(cq(rI + ins[2])).append(' ').append(cq(bI + ins[3])).append(' ').append(cq(lI + ins[0])).append(';');
        s.append("justify-content:").append(anchor.equals("ctr") ? "center" : anchor.equals("b") ? "flex-end" : "flex-start").append(';');
        if (wrap.equals("none")) s.append("white-space:nowrap;");
        if (vert.equals("vert") || vert.equals("eaVert") || vert.equals("wordArtVert")) s.append("writing-mode:vertical-rl;");
        else if (vert.equals("vert270")) s.append("writing-mode:vertical-rl;transform:rotate(180deg);");
        s.append("\">").append(inner).append("</div>");
        return s.toString();
    }

    static String battr(List<X> bodies, String name, String def) {
        for (X b : bodies) if (b != null && b.attr(name) != null) return b.attr(name);
        return def;
    }

    /** Ordered pPr chain for one paragraph level. */
    List<X> chain(X pPr, List<X> lsts, String cat, Ctx c, int lvl) {
        List<X> out = new ArrayList<>();
        out.add(pPr);
        for (X l : lsts) out.add(lvlPr(l, lvl));
        X ms = cat.equals("title") ? c.master.titleStyle : cat.equals("body") ? c.master.bodyStyle : c.master.otherStyle;
        out.add(lvlPr(ms, lvl));
        out.add(lvlPr(defaultTextStyle, lvl));
        return out;
    }

    static String pattr(List<X> chain, String name) {
        for (X p : chain) if (p != null && p.attr(name) != null) return p.attr(name);
        return null;
    }

    static X pchild(List<X> chain, String name) {
        for (X p : chain) if (p != null && p.c(name) != null) return p.c(name);
        return null;
    }

    static X bulletEl(List<X> chain) {
        for (X p : chain) {
            if (p == null) continue;
            for (String n : new String[]{"buNone", "buChar", "buAutoNum", "buBlip"}) if (p.c(n) != null) return p.c(n);
        }
        return null;
    }

    /** First rPr-ish attribute: direct run props, then each level's defRPr. */
    static String rattr(X rPr, List<X> chain, String name) {
        if (rPr != null && rPr.attr(name) != null) return rPr.attr(name);
        for (X p : chain) { X d = p == null ? null : p.c("defRPr"); if (d != null && d.attr(name) != null) return d.attr(name); }
        return null;
    }

    static X rchild(X rPr, List<X> chain, String name, int stopAt) {
        if (rPr != null && rPr.c(name) != null) return rPr.c(name);
        for (int i = 0; i < chain.size() && i < stopAt; i++) { X p = chain.get(i); X d = p == null ? null : p.c("defRPr"); if (d != null && d.c(name) != null) return d.c(name); }
        return null;
    }

    String paragraphs(X tb, X sp, List<X> lsts, String cat, Ctx c, int defColor, boolean bold, double scale, double lnRed, Object[] fontRef) {
        StringBuilder out = new StringBuilder();
        int[] autoNum = new int[9];
        String[] autoType = new String[9];
        boolean any = false;
        for (X p : tb.cs("p")) {
            X pPr = p.c("pPr");
            int lvl = pPr == null ? 0 : Math.max(0, Math.min(8, pPr.num("lvl", 0)));
            List<X> chain = chain(pPr, lsts, cat, c, lvl);
            int stop = 1 + lsts.size();   // where the shape style's fontRef sits in the colour order
            String algn = pattr(chain, "algn");
            long marL = parseL(pattr(chain, "marL"), 0), indent = parseL(pattr(chain, "indent"), 0);
            // first run props, for the bullet and empty lines
            X firstR = null;
            for (X r : p.els()) if (r.n.equals("r") || r.n.equals("fld")) { firstR = r.c("rPr"); break; }
            if (firstR == null) firstR = p.c("endParaRPr");
            double sz0 = parseL(rattr(firstR, chain, "sz"), 1800) / 100.0 * scale;
            StringBuilder st = new StringBuilder();
            if (algn != null && !algn.equals("l")) st.append("text-align:").append(algn.equals("ctr") ? "center" : algn.equals("r") ? "right" : "justify").append(';');
            if (marL > 0) st.append("padding-left:").append(cq(marL)).append(';');
            if (indent != 0) st.append("text-indent:").append(cq(indent)).append(';');
            X ls = pchild(chain, "lnSpc");
            if (ls != null && ls.c("spcPct") != null) st.append("line-height:").append(Ooxml.f(Math.max(0.6, 1.2 * ls.c("spcPct").num("val", 100000) / 100000.0 * (1 - lnRed)))).append(';');
            else if (ls != null && ls.c("spcPts") != null) st.append("line-height:").append(cq(ls.c("spcPts").num("val", 0) / 100.0 * 12700 * (1 - lnRed))).append(';');
            else if (lnRed > 0) st.append("line-height:").append(Ooxml.f(1.2 * (1 - lnRed))).append(';');
            for (String side : new String[]{"spcBef", "spcAft"}) {
                X sb = pchild(chain, side);
                if (sb == null) continue;
                String m = side.equals("spcBef") ? "margin-top:" : "margin-bottom:";
                if (sb.c("spcPts") != null) { int v = sb.c("spcPts").num("val", 0); if (v > 0) st.append(m).append(cq(v / 100.0 * 12700 * (1 - lnRed))).append(';'); }
                else if (sb.c("spcPct") != null) { int v = sb.c("spcPct").num("val", 0); if (v > 0) st.append(m).append(cq(sz0 * 12700 * v / 100000.0 * (1 - lnRed))).append(';'); }
            }
            // runs
            StringBuilder runs = new StringBuilder();
            boolean hasText = false;
            Integer firstColor = null;
            for (X r : p.els()) {
                if (r.n.equals("br")) { runs.append("<br>"); continue; }
                if (!r.n.equals("r") && !r.n.equals("fld")) continue;
                X t = r.c("t");
                String txt = t == null ? "" : t.text();
                if (r.n.equals("fld") && "slidenum".equals(r.attr("type"))) txt = String.valueOf(c.slideNo);
                if (txt.isEmpty()) continue;
                X rPr = r.c("rPr");
                Integer col = runColor(rPr, chain, stop, c, fontRef, defColor);
                if (firstColor == null) firstColor = col;
                runs.append(span(txt, rPr, chain, c, col, bold, scale, fontRef));
                if (!txt.trim().isEmpty()) hasText = true;
            }
            if (hasText) any = true;
            // bullet
            String bullet = "";
            X bu = bulletEl(chain);
            if (hasText && bu != null && !bu.n.equals("buNone")) {
                String ch = null;
                if (bu.n.equals("buChar")) {
                    X bf = pchild(chain, "buFont");
                    ch = bulletChar(bu.attr("char", "•"), bf == null ? "" : bf.attr("typeface", ""));
                    autoNum[lvl] = 0; autoType[lvl] = null;
                } else if (bu.n.equals("buAutoNum")) {
                    String type = bu.attr("type", "arabicPeriod");
                    if (!type.equals(autoType[lvl])) { autoNum[lvl] = bu.num("startAt", 1) - 1; autoType[lvl] = type; }
                    autoNum[lvl]++;
                    ch = autoNumText(type, autoNum[lvl]);
                } else ch = "•";
                for (int k = lvl + 1; k < 9; k++) { autoNum[k] = 0; autoType[k] = null; }
                X bc = pchild(chain, "buClr");
                Integer bcol = bc == null ? null : Ooxml.color(bc, c.th, c.clrMap, null);
                if (bcol == null) bcol = firstColor;
                X bs = pchild(chain, "buSzPct");
                double bsz = bs == null ? 1 : bs.num("val", 100000) / 100000.0;
                StringBuilder bst = new StringBuilder("font-size:").append(cq(sz0 * bsz * 12700)).append(';');
                if (bcol != null) bst.append("color:").append(Ooxml.css(bcol)).append(" !important;");
                if (indent < 0) bst.append("display:inline-block;text-indent:0;min-width:").append(cq(-indent)).append(';');
                else bst.append("margin-right:.4em;");
                bullet = "<span class=\"bu\" style=\"" + bst + "\">" + Ooxml.esc(ch) + "</span>";
            } else if (!hasText) {
                autoNum[lvl] = 0;
                autoType[lvl] = null;
            }
            if (!hasText) {
                out.append("<div class=\"pp\" style=\"").append(st).append("font-size:").append(cq(sz0 * 12700)).append("\"><br></div>");
                continue;
            }
            out.append("<div class=\"pp\"").append(st.length() > 0 ? " style=\"" + st + "\"" : "").append('>').append(bullet).append(runs).append("</div>");
        }
        return any ? out.toString() : "";
    }

    Integer runColor(X rPr, List<X> chain, int stop, Ctx c, Object[] fontRef, int def) {
        X sf = rchild(rPr, chain, "solidFill", stop);
        if (sf != null) { Integer col = Ooxml.color(sf, c.th, c.clrMap, null); if (col != null) return col; }
        X gf = rchild(rPr, chain, "gradFill", stop);
        if (gf != null) { X gs = gf.find("gs"); if (gs != null) { Integer col = Ooxml.color(gs, c.th, c.clrMap, null); if (col != null) return col; } }
        if (fontRef != null && fontRef[0] != null) return (Integer) fontRef[0];
        for (int i = stop; i < chain.size(); i++) {
            X p = chain.get(i);
            X d = p == null ? null : p.c("defRPr");
            X s = d == null ? null : d.c("solidFill");
            if (s != null) { Integer col = Ooxml.color(s, c.th, c.clrMap, null); if (col != null) return col; }
        }
        return def;
    }

    String span(String txt, X rPr, List<X> chain, Ctx c, Integer col, boolean bold, double scale, Object[] fontRef) {
        StringBuilder st = new StringBuilder();
        double sz = parseL(rattr(rPr, chain, "sz"), 1800) / 100.0 * scale;
        String base = rattr(rPr, chain, "baseline");
        boolean sup = base != null && parseL(base, 0) > 0, sub = base != null && parseL(base, 0) < 0;
        st.append("font-size:").append(cq(sz * 12700 * (sup || sub ? 0.66 : 1))).append(';');
        if (col != null) st.append("color:").append(Ooxml.css(col)).append(" !important;");
        String b = rattr(rPr, chain, "b"), i = rattr(rPr, chain, "i"), u = rattr(rPr, chain, "u"), strike = rattr(rPr, chain, "strike");
        if (bold || "1".equals(b) || "true".equals(b)) st.append("font-weight:700;");
        if ("1".equals(i) || "true".equals(i)) st.append("font-style:italic;");
        boolean ul = u != null && !u.equals("none"), stk = strike != null && !strike.equals("noStrike");
        if (ul || stk) st.append("text-decoration:").append(ul ? "underline" : "").append(ul && stk ? " " : "").append(stk ? "line-through" : "").append(" !important;");
        if (sup || sub) st.append("vertical-align:").append(sup ? "super" : "sub").append(';');
        String cap = rattr(rPr, chain, "cap");
        if ("all".equals(cap)) st.append("text-transform:uppercase;"); else if ("small".equals(cap)) st.append("font-variant:small-caps;");
        String spc = rattr(rPr, chain, "spc");
        if (spc != null && parseL(spc, 0) != 0) st.append("letter-spacing:").append(cq(parseL(spc, 0) / 100.0 * 12700)).append(';');
        X latin = rchild(rPr, chain, "latin", chain.size());
        String face = latin == null ? null : latin.attr("typeface");
        if (face == null && fontRef != null) face = (String) fontRef[1];
        if (face != null) {
            if (face.equals("+mj-lt")) face = c.th.major; else if (face.equals("+mn-lt")) face = c.th.minor;
            String fam = family(face);
            if (fam != null) st.append("font-family:").append(fam).append(';');
        }
        X hl = rPr == null ? null : rPr.c("highlight");
        Integer hc = hl == null ? null : Ooxml.color(hl, c.th, c.clrMap, null);
        if (hc != null) st.append("background:").append(Ooxml.css(hc)).append(" !important;");
        String html = "<span style=\"" + st + "\">" + Ooxml.esc(txt) + "</span>";
        X link = rPr == null ? null : rPr.c("hlinkClick");
        if (link != null && c.part != null && c.part.rels != null) {
            Ooxml.Rel rel = c.part.rels.get(link.attr("r:id", ""));
            if (rel != null && rel.external) html = "<a href=\"" + Ooxml.esc(rel.target) + "\">" + html + "</a>";
        }
        return html;
    }

    static final java.util.regex.Pattern SERIF = java.util.regex.Pattern.compile("(?i).*(times|georgia|cambria|garamond|palatino|book antiqua|baskerville|bodoni|constantia|didot|serif|minion|caslon|schoolbook|rockwell|perpetua|goudy|playfair|merriweather|lora|charter).*");
    static final java.util.regex.Pattern MONO = java.util.regex.Pattern.compile("(?i).*(courier|consolas|mono|menlo|lucida console|source code).*");

    static String family(String face) {
        if (face == null || face.trim().isEmpty()) return null;
        String f = face.replace("'", "").replace("\"", "").replace(";", "").trim();
        if (f.startsWith("+")) return null;
        String generic = MONO.matcher(f).matches() ? "monospace" : SERIF.matcher(f).matches() && !f.toLowerCase(Locale.ROOT).contains("sans") ? "'Noto Serif',serif" : "Roboto,'Noto Sans',sans-serif";
        return "'" + Ooxml.esc(f) + "'," + generic;
    }

    static String bulletChar(String ch, String font) {
        if (ch == null || ch.isEmpty()) return "•";
        char c = ch.charAt(0);
        String fl = font.toLowerCase(Locale.ROOT);
        if (c >= 0xF000) return Docx.bullet(ch, font);
        if (fl.contains("wingdings")) {
            switch (c) {
                case '§': return "▪"; case 'Ø': return "➢"; case 'ü': return "✓"; case 'q': return "❑";
                case 'n': return "■"; case 'l': return "●"; case 'v': return "❖"; case 'è': case 'à': return "➔";
                case 'o': return "□"; case '\u009F': return "•";
                default: return "•";
            }
        }
        if (fl.contains("symbol") && c == '·') return "•";
        if (c == '·') return "•";
        return ch;
    }

    static String autoNumText(String type, int n) {
        String num;
        if (type.startsWith("roman")) num = Docx.roman(n);
        else if (type.startsWith("alpha")) num = Docx.letters(n, true);
        else num = String.valueOf(n);
        if (type.contains("Lc")) num = num.toLowerCase(Locale.ROOT);
        if (type.endsWith("ParenBoth")) return "(" + num + ")";
        if (type.endsWith("ParenR")) return num + ")";
        if (type.endsWith("Plain")) return num;
        if (type.endsWith("Minus")) return "- " + num + " -";
        return num + ".";
    }

    static long parseL(String s, long def) {
        if (s == null) return def;
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return def; }
    }
}
