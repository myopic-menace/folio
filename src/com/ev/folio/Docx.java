package com.ev.folio;

import com.ev.folio.Ooxml.X;
import java.util.*;
import java.util.regex.*;
import java.util.zip.ZipFile;

/** Word (.docx) → reflowable html: headings, lists, tables, images, text boxes, footnotes, links, equations. */
final class Docx {
    static final int SPLIT = 110000, HARD = 360000;
    static final String TOKEN = "\u0001";

    final ZipFile z;
    final String main;
    final Map<String, Ooxml.Rel> rels;
    Map<String, Ooxml.Rel> curRels, fnRels, enRels;   // relationships of the part being drawn (body or notes)
    final Ooxml.Theme theme;
    final Office.Doc doc = new Office.Doc();

    static final class Style { String id, name = "", basedOn, type; X pPr, rPr; }
    final Map<String, Style> styles = new HashMap<>();
    String defPStyle;
    X defRPr, defPPr;
    double baseSz = 22;

    final Map<String, String> numAbs = new HashMap<>();
    final Map<String, X> absNum = new HashMap<>();
    final Map<String, Map<Integer, X>> numOverrides = new HashMap<>();
    final Map<String, Ctr> ctrs = new HashMap<>();
    final Set<String> numSeen = new HashSet<>();
    static final class Ctr { final int[] v = new int[9]; final boolean[] set = new boolean[9]; }

    final Map<String, X> footnotes = new HashMap<>(), endnotes = new HashMap<>();
    int fnCount, enCount;
    final List<String> secNotes = new ArrayList<>();
    final StringBuilder endHtml = new StringBuilder();
    String[] curNote;   // {id, label} while rendering a note body

    final StringBuilder cur = new StringBuilder();
    final Map<String, Integer> bookmarks = new HashMap<>();
    final Map<String, Integer> ids = new HashMap<>();
    int headN, gapRun, depth, listBase = Integer.MAX_VALUE;
    boolean anyContent;

    static final class Fld { final StringBuilder instr = new StringBuilder(); boolean result; }
    final ArrayDeque<Fld> fields = new ArrayDeque<>();

    Docx(ZipFile z) {
        this.z = z;
        main = Ooxml.mainPart(z, "word/document.xml");
        rels = Ooxml.rels(z, main);
        curRels = rels;
        Ooxml.Rel t = Ooxml.relOfType(rels, "/theme");
        theme = t != null ? Ooxml.theme(z, t.target) : new Ooxml.Theme();
        loadStyles();
        loadNumbering();
        Ooxml.Rel fn = Ooxml.relOfType(rels, "/footnotes"), en = Ooxml.relOfType(rels, "/endnotes");
        if (fn != null) { loadNotes(fn.target, "footnote", footnotes); fnRels = Ooxml.rels(z, fn.target); }
        if (en != null) { loadNotes(en.target, "endnote", endnotes); enRels = Ooxml.rels(z, en.target); }
    }

    void loadStyles() {
        Ooxml.Rel r = Ooxml.relOfType(rels, "/styles");
        X st = Ooxml.parse(z, r != null ? r.target : "word/styles.xml");
        if (st == null) return;
        X dd = st.c("docDefaults");
        if (dd != null) { defRPr = dd.path("rPrDefault", "rPr"); defPPr = dd.path("pPrDefault", "pPr"); }
        for (X s : st.cs("style")) {
            Style y = new Style();
            y.id = s.attr("styleId", "");
            y.type = s.attr("type", "paragraph");
            String nm = s.cv("name");
            y.name = nm == null ? "" : nm.toLowerCase(Locale.ROOT);
            y.basedOn = s.cv("basedOn");
            y.pPr = s.c("pPr");
            y.rPr = s.c("rPr");
            styles.put(y.id, y);
            String def = s.attr("default", "");
            if (y.type.equals("paragraph") && (def.equals("1") || def.equals("true"))) defPStyle = y.id;
        }
        List<X> r0 = new ArrayList<>();
        r0.add(defRPr);
        for (Style y : chain(defPStyle)) r0.add(y.rPr);
        X sz = last(r0, "sz");
        if (sz != null) baseSz = Math.max(12, sz.num("val", 22));
    }

    void loadNumbering() {
        Ooxml.Rel r = Ooxml.relOfType(rels, "/numbering");
        if (r == null) return;
        X nb = Ooxml.parse(z, r.target);
        if (nb == null) return;
        for (X a : nb.cs("abstractNum")) absNum.put(a.attr("abstractNumId", ""), a);
        for (X n : nb.cs("num")) {
            String id = n.attr("numId", "");
            String abs = n.cv("abstractNumId");
            if (abs != null) numAbs.put(id, abs);
            for (X o : n.cs("lvlOverride")) {
                Map<Integer, X> m = numOverrides.get(id);
                if (m == null) { m = new HashMap<>(); numOverrides.put(id, m); }
                m.put(o.num("ilvl", 0), o);
            }
        }
    }

    void loadNotes(String path, String el, Map<String, X> into) {
        X r = Ooxml.parse(z, path);
        if (r == null) return;
        for (X n : r.cs(el)) {
            String type = n.attr("type", "normal");
            if (!type.equals("normal")) continue;
            into.put(n.attr("id", ""), n);
        }
    }

    List<Style> chain(String id) {
        LinkedList<Style> out = new LinkedList<>();
        for (int i = 0; id != null && i < 20; i++) {
            Style s = styles.get(id);
            if (s == null || out.contains(s)) break;
            out.addFirst(s);
            id = s.basedOn;
        }
        return out;
    }

    static X last(List<X> props, String name) {
        X r = null;
        for (X p : props) { if (p == null) continue; X c = p.c(name); if (c != null) r = c; }
        return r;
    }

    static String lastAttr(List<X> props, String el, String... names) {
        String r = null;
        for (X p : props) {
            if (p == null) continue;
            X c = p.c(el);
            if (c == null) continue;
            for (String n : names) { String v = c.attr(n); if (v != null) { r = v; break; } }
        }
        return r;
    }

    static boolean onVal(X c) {
        if (c == null) return false;
        String v = c.attr("val");
        return v == null || !(v.equals("0") || v.equals("false") || v.equals("off") || v.equals("none"));
    }

    static int twips(String v) {
        if (v == null) return 0;
        try { return (int) Math.round(Double.parseDouble(v)); } catch (Exception e) { return 0; }
    }

    // ---------------- driver ----------------
    Office.Doc convert() throws Exception {
        X d = Ooxml.parse(z, main);
        if (d == null) throw new java.io.IOException("no document");
        X body = d.c("body");
        if (body != null) for (X e : body.els()) block(e, cur, true);
        flush();
        if (endHtml.length() > 0) {
            if (doc.sections.isEmpty()) { Office.Section s = new Office.Section(); s.html = ""; s.cls = "folio-doc folio-office"; doc.sections.add(s); }
            Office.Section lastS = doc.sections.get(doc.sections.size() - 1);
            lastS.html += "<section class=\"notes endnotes\"><h2 id=\"endnotes\">Notes</h2>\n" + endHtml + "</section>\n";
            Office.Toc t = new Office.Toc();
            t.title = "Notes"; t.frag = "endnotes"; t.depth = 1; t.sec = doc.sections.size() - 1;
            doc.toc.add(t);
            for (int i = 1; i <= enCount; i++) ids.put("en" + i, doc.sections.size() - 1);
        }
        resolveLinks();
        int min = 9;
        for (Office.Toc t : doc.toc) min = Math.min(min, t.depth);
        for (Office.Toc t : doc.toc) t.depth -= min;
        return doc;
    }

    static final Pattern HREF = Pattern.compile("href=\"" + TOKEN + "([^\"]*)\"");

    void resolveLinks() {
        for (int i = 0; i < doc.sections.size(); i++) {
            Office.Section s = doc.sections.get(i);
            if (s.html.indexOf(TOKEN) < 0) continue;
            Matcher m = HREF.matcher(s.html);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                String key = m.group(1);
                Integer sec;
                String id;
                if (key.startsWith("@")) { id = key.substring(1); sec = ids.get(id); }
                else { sec = bookmarks.get(key); id = "w-" + key; }
                String href = sec == null ? "#" : sec == i ? "#" + id : sec + ".html#" + id;
                m.appendReplacement(sb, Matcher.quoteReplacement("href=\"" + href + "\""));
            }
            m.appendTail(sb);
            s.html = sb.toString();
        }
    }

    void flush() {
        if (cur.length() == 0 && secNotes.isEmpty()) return;
        StringBuilder sb = new StringBuilder(cur.length() + 256);
        sb.append(cur);
        if (!secNotes.isEmpty()) {
            sb.append("<section class=\"notes\">\n");
            for (String n : secNotes) sb.append(n);
            sb.append("</section>\n");
            secNotes.clear();
        }
        Office.Section s = new Office.Section();
        s.html = sb.toString();
        s.cls = "folio-doc folio-office";
        doc.sections.add(s);
        cur.setLength(0);
        gapRun = 0;
    }

    // ---------------- blocks ----------------
    void blocks(X parent, StringBuilder o) { for (X e : parent.els()) block(e, o, false); }

    void block(X e, StringBuilder o, boolean top) {
        switch (e.n) {
            case "p": para(e, o, top); break;
            case "tbl":
                if (top && cur.length() > HARD) flush();
                depth++;
                table(e, o);
                depth--;
                if (top) { gapRun = 0; anyContent = true; }
                break;
            case "sdt": { X c = e.c("sdtContent"); if (c != null) for (X x : c.els()) block(x, o, top); break; }
            case "customXml": case "ins": case "moveTo": case "smartTag":
                for (X x : e.els()) block(x, o, top);
                break;
            case "bookmarkStart": bookmark(e, o); break;
            case "AlternateContent": { X ch = alt(e); if (ch != null) for (X x : ch.els()) block(x, o, top); break; }
            default: break;
        }
    }

    static X alt(X ac) {
        X c = ac.c("Choice");
        return c != null ? c : ac.c("Fallback");
    }

    void bookmark(X e, StringBuilder o) {
        String name = e.attr("name");
        if (name == null || name.equals("_GoBack") || bookmarks.containsKey(name)) return;
        bookmarks.put(name, doc.sections.size());
        o.append("<a id=\"w-").append(Ooxml.esc(name)).append("\"></a>");
    }

    // ---------------- paragraphs ----------------
    final class Inl {
        final StringBuilder o = new StringBuilder();
        final StringBuilder plain = new StringBuilder();
        String key = "", close = "";
        boolean heading, plainStyle, inLink, text, media, pbBefore, pbAfter;
        Fld fieldLink;
        List<X> baseR;
        final List<String> floats = new ArrayList<>();
        void fmt(Fmt f) {
            String k = f == null ? "" : f.key();
            if (k.equals(key)) return;
            o.append(close);
            if (f != null) { o.append(f.open()); close = f.close(); } else close = "";
            key = k;
        }
        void plainFmt() { fmt(null); }
    }

    void para(X p, StringBuilder o, boolean top) {
        X pPr = p.c("pPr");
        String sid = pPr != null && pPr.cv("pStyle") != null ? pPr.cv("pStyle") : defPStyle;
        List<Style> chain = chain(sid);
        List<X> pPrs = new ArrayList<>();
        pPrs.add(defPPr);
        for (Style s : chain) pPrs.add(s.pPr);
        pPrs.add(pPr);
        int level = -1;
        boolean subtitle = false, quote = false;
        for (int i = chain.size() - 1; i >= 0 && level < 0; i--) {
            String nm = chain.get(i).name;
            if (nm.equals("title")) level = 0;
            else if (nm.startsWith("heading ") && nm.length() == 9 && Character.isDigit(nm.charAt(8))) level = nm.charAt(8) - '0';
            else if (nm.equals("subtitle")) subtitle = true;
            else if (nm.contains("quote")) quote = true;
        }
        if (level < 0) {
            X ol = last(pPrs, "outlineLvl");
            if (ol != null) { int v = ol.num("val", 9); if (v >= 0 && v < 8) level = v + 1; }
        }
        if (level >= 0) { subtitle = false; quote = false; }

        if (top) {
            if (level >= 0 && level <= 2 && cur.length() > SPLIT) flush();
            else if (cur.length() > HARD) flush();
        }

        // numbering
        String numId = null;
        int ilvl = -1;
        for (X pp : pPrs) {
            if (pp == null) continue;
            X np = pp.c("numPr");
            if (np == null) continue;
            if (np.cv("numId") != null) numId = np.cv("numId");
            if (np.cv("ilvl") != null) ilvl = np.c("ilvl").num("val", 0);
        }
        String[] marker = null;
        if (numId != null && !numId.equals("0")) {
            if (ilvl < 0) ilvl = styleLevel(numId, sid);
            marker = marker(numId, Math.max(0, Math.min(8, ilvl)));
        }
        if (ilvl < 0) ilvl = 0;

        Inl s = new Inl();
        s.heading = level >= 0;
        s.plainStyle = level >= 0 || subtitle;
        s.baseR = new ArrayList<>();
        s.baseR.add(defRPr);
        for (Style y : chain) s.baseR.add(y.rPr);
        inlines(p, s);
        s.plainFmt();
        if (s.fieldLink != null) { s.o.append("</a>"); s.inLink = false; s.fieldLink = null; }
        boolean pbBefore = s.pbBefore || onVal(last(pPrs, "pageBreakBefore"));

        if (pbBefore && depth == 0 && anyContent && o.length() > 0) o.append("<div class=\"pb\"></div>\n");
        boolean hasMarker = marker != null && !marker[0].isEmpty();
        if (!s.text && !s.media && !hasMarker) {
            if (depth == 0 && top && !pbBefore && !s.pbAfter && s.floats.isEmpty()) {
                gapRun++;
                if (gapRun <= 2 && anyContent) o.append("<div class=\"gap\">").append(s.o).append("</div>\n");
                else o.append(s.o);
            } else o.append(s.o);
        } else {
            if (depth == 0) { gapRun = 0; anyContent = true; }
            String jc = lastAttr(pPrs, "jc", "val");
            String align = jc == null ? "" : jc.equals("center") ? "ac" : jc.equals("right") || jc.equals("end") ? "ar" : "";
            if (level >= 0) {
                int hn = Math.max(1, Math.min(6, level + 1));
                String id = "h" + (++headN);
                o.append("<h").append(hn).append(" id=\"").append(id).append('"');
                if (!align.isEmpty()) o.append(" class=\"").append(align).append('"');
                o.append('>');
                if (hasMarker) o.append("<span class=\"hm\">").append(Ooxml.esc(marker[0])).append("</span> ");
                o.append(s.o).append("</h").append(hn).append(">\n");
                String title = ((hasMarker ? marker[0] + " " : "") + s.plain).replaceAll("\\s+", " ").trim();
                if (!title.isEmpty() && level <= 3 && depth == 0) {
                    Office.Toc t = new Office.Toc();
                    t.title = title.length() > 120 ? title.substring(0, 120) + "…" : title;
                    t.frag = id; t.depth = level; t.sec = doc.sections.size();
                    doc.toc.add(t);
                }
            } else if (marker != null) {
                double h = Math.max(1.35, marker[0].length() * 0.55 + 0.55);
                o.append("<p class=\"li").append(align.isEmpty() ? "" : " " + align).append("\" style=\"--h:").append(Ooxml.f(h)).append("em");
                List<X> lp = new ArrayList<>();
                X lv = level(numId, Math.max(0, Math.min(8, ilvl)));
                lp.add(lv == null ? null : lv.c("pPr"));
                lp.addAll(pPrs.subList(1, pPrs.size()));
                String li = lastAttr(lp, "ind", "start", "left");
                double ml;
                if (li != null) {
                    int start = Math.max(0, twips(li) - twips(lastAttr(lp, "ind", "hanging")));
                    listBase = Math.min(listBase, start);
                    ml = (start - listBase) / 360.0 * 0.75;
                } else ml = ilvl * 1.3;
                if (ml > 0.05) o.append(";margin-left:").append(Ooxml.f(Math.min(8, ml))).append("em");
                o.append("\"><span class=\"mk").append(marker[1].isEmpty() ? "" : " b").append("\">").append(Ooxml.esc(marker[0])).append("</span>");
                o.append(s.o).append("</p>\n");
            } else {
                StringBuilder cls = new StringBuilder(align);
                String after = lastAttr(pPrs, "spacing", "after");
                if (after != null && twips(after) < 80 && !subtitle) cls.append(cls.length() > 0 ? " " : "").append("tight");
                if (subtitle) cls.append(cls.length() > 0 ? " " : "").append("subtitle");
                StringBuilder style = new StringBuilder();
                int left = twips(lastAttr(pPrs, "ind", "start", "left"));
                int first = twips(lastAttr(pPrs, "ind", "firstLine"));
                int hang = twips(lastAttr(pPrs, "ind", "hanging"));
                if (!quote && left > 60) style.append("margin-left:").append(Ooxml.f(Math.min(5, left / 240.0 * 0.7))).append("em;");
                if (hang > 60) {
                    double hh = Math.min(3, hang / 240.0 * 0.8);
                    style.append("padding-left:").append(Ooxml.f(hh)).append("em;text-indent:-").append(Ooxml.f(hh)).append("em !important;");
                } else if (first > 60) style.append("text-indent:").append(Ooxml.f(Math.min(2.2, first / 240.0 * 0.9))).append("em;");
                if (quote) o.append("<blockquote>");
                o.append("<p");
                if (cls.length() > 0) o.append(" class=\"").append(cls).append('"');
                if (style.length() > 0) o.append(" style=\"").append(style).append('"');
                o.append('>').append(s.o).append("</p>");
                if (quote) o.append("</blockquote>");
                o.append('\n');
            }
        }
        for (String f : s.floats) o.append(f);
        if (s.pbAfter && depth == 0) o.append("<div class=\"pb\"></div>\n");
    }

    void inlines(X parent, Inl s) {
        for (X e : parent.els()) {
            switch (e.n) {
                case "r": run(e, s); break;
                case "hyperlink": {
                    String href = null;
                    String rid = e.attr("r:id");
                    if (rid != null && curRels.get(rid) != null && curRels.get(rid).external) href = curRels.get(rid).target;
                    String anchor = e.attr("anchor");
                    if (anchor != null) href = TOKEN + Ooxml.esc(anchor);
                    else if (href != null) href = Ooxml.esc(href);
                    if (href != null && !s.inLink) {
                        s.plainFmt();
                        s.o.append("<a href=\"").append(href).append("\">");
                        s.inLink = true;
                        inlines(e, s);
                        s.plainFmt();
                        s.o.append("</a>");
                        s.inLink = false;
                    } else inlines(e, s);
                    break;
                }
                case "fldSimple": {
                    String href = hyperlinkOf(e.attr("instr", ""));
                    if (href != null && !s.inLink) {
                        s.plainFmt();
                        s.o.append("<a href=\"").append(href).append("\">");
                        s.inLink = true;
                        inlines(e, s);
                        s.plainFmt();
                        s.o.append("</a>");
                        s.inLink = false;
                    } else inlines(e, s);
                    break;
                }
                case "ins": case "moveTo": case "smartTag": case "customXml": case "dir": case "bdo":
                    inlines(e, s);
                    break;
                case "sdt": { X c = e.c("sdtContent"); if (c != null) inlines(c, s); break; }
                case "bookmarkStart": bookmark(e, s.o); break;
                case "oMath":
                    s.o.append("<span class=\"math\">"); math(e, s.o); s.o.append("</span>");
                    s.text = true;
                    break;
                case "oMathPara":
                    for (X m : e.cs("oMath")) { s.o.append("<span class=\"math disp\">"); math(m, s.o); s.o.append("</span>"); }
                    s.text = true;
                    break;
                case "AlternateContent": { X ch = alt(e); if (ch != null) inlines(ch, s); break; }
                default: break;
            }
        }
    }

    static final Pattern HL_URL = Pattern.compile("HYPERLINK\\s+(\\\\l\\s+)?\"([^\"]+)\"(?:.*?\\\\l\\s+\"([^\"]+)\")?", Pattern.CASE_INSENSITIVE);

    static String hyperlinkOf(String instr) {
        Matcher m = HL_URL.matcher(instr);
        if (!m.find()) return null;
        if (m.group(1) != null) return TOKEN + Ooxml.esc(m.group(2));
        String url = m.group(2);
        if (m.group(3) != null) url += "#" + m.group(3);
        return Ooxml.esc(url);
    }

    boolean inInstr() { for (Fld f : fields) if (!f.result) return true; return false; }

    void field(String type, Inl s) {
        if ("begin".equals(type)) fields.push(new Fld());
        else if ("separate".equals(type)) {
            Fld f = fields.peek();
            if (f != null && !f.result) {
                f.result = true;
                String href = hyperlinkOf(f.instr.toString());
                if (href != null && !s.inLink) {
                    s.plainFmt();
                    s.o.append("<a href=\"").append(href).append("\">");
                    s.inLink = true;
                    s.fieldLink = f;
                }
            }
        } else if ("end".equals(type)) {
            Fld f = fields.poll();
            if (f != null && s.fieldLink == f) { s.plainFmt(); s.o.append("</a>"); s.inLink = false; s.fieldLink = null; }
        }
    }

    void run(X r, Inl s) {
        X rPr = r.c("rPr");
        List<X> rp = new ArrayList<>(s.baseR);
        if (rPr != null && rPr.cv("rStyle") != null) for (Style y : chain(rPr.cv("rStyle"))) rp.add(y.rPr);
        rp.add(rPr);
        Fmt f = fmt(rp, s.heading, s.inLink, s.plainStyle ? s.baseR.size() : 0);
        boolean instr = inInstr();
        for (X e : r.els()) {
            switch (e.n) {
                case "t": {
                    if (instr || f.hidden) break;
                    String t = e.text();
                    if (t.isEmpty()) break;
                    s.fmt(f);
                    s.o.append(Ooxml.esc(f.caps ? t.toUpperCase(Locale.ROOT) : t));
                    s.plain.append(t);
                    if (!s.text && !t.trim().isEmpty()) s.text = true;
                    break;
                }
                case "tab": case "ptab":
                    if (instr || f.hidden) break;
                    s.fmt(f);
                    s.o.append("<span class=\"tab\"> </span>");
                    s.plain.append(' ');
                    break;
                case "br": {
                    if (instr || f.hidden) break;
                    String type = e.attr("type", "");
                    if (type.equals("page")) { if (s.text || s.media) s.pbAfter = true; else s.pbBefore = true; }
                    else { s.o.append("<br>\n"); s.plain.append(' '); }
                    break;
                }
                case "cr": if (!instr && !f.hidden) { s.o.append("<br>\n"); s.plain.append(' '); } break;
                case "noBreakHyphen": if (!instr && !f.hidden) { s.fmt(f); s.o.append('‑'); s.plain.append('-'); } break;
                case "softHyphen": if (!instr && !f.hidden) s.o.append('­'); break;
                case "sym": {
                    if (instr || f.hidden) break;
                    String c = sym(e);
                    if (!c.isEmpty()) { s.fmt(f); s.o.append(Ooxml.esc(c)); s.plain.append(c); s.text = true; }
                    break;
                }
                case "fldChar": field(e.attr("fldCharType"), s); instr = inInstr(); break;
                case "instrText": { Fld fl = fields.peek(); if (fl != null && !fl.result) fl.instr.append(e.text()); break; }
                case "drawing": if (!instr) drawing(e, s); break;
                case "pict": case "object": if (!instr) vml(e, s); break;
                case "footnoteReference": if (!instr) noteRef(e.attr("id", ""), false, s); break;
                case "endnoteReference": if (!instr) noteRef(e.attr("id", ""), true, s); break;
                case "footnoteRef": case "endnoteRef":
                    if (curNote != null) {
                        s.plainFmt();
                        String back = curNote[0].startsWith("en") ? TOKEN + "@" + curNote[0] + "r" : "#" + curNote[0] + "r";
                        s.o.append("<a class=\"fnb\" href=\"").append(back).append("\">").append(curNote[1]).append("</a> ");
                        s.text = true;
                    }
                    break;
                case "AlternateContent": {
                    X ch = alt(e);
                    if (ch == null || instr) break;
                    for (X x : ch.els()) {
                        if (x.n.equals("drawing")) drawing(x, s);
                        else if (x.n.equals("pict") || x.n.equals("object")) vml(x, s);
                    }
                    break;
                }
                case "ruby": { X base = e.c("rubyBase"); if (base != null) inlines(base, s); break; }
                default: break;
            }
        }
    }

    // ---------------- run formatting ----------------
    static final class Fmt {
        boolean b, i, u, s, sup, sub, sc, caps, mono, hidden;
        double size = 1;
        String colorCls, colorStyle, fill;
        String key() {
            StringBuilder k = new StringBuilder();
            if (b) k.append('b'); if (i) k.append('i'); if (u) k.append('u'); if (s) k.append('s');
            if (sup) k.append('^'); if (sub) k.append('_'); if (sc) k.append('c'); if (mono) k.append('m');
            if (size != 1) k.append('z').append(size);
            if (colorStyle != null) k.append('|').append(colorStyle);
            if (fill != null) k.append('#').append(fill);
            return k.toString();
        }
        String open() {
            StringBuilder o = new StringBuilder();
            StringBuilder cls = new StringBuilder(), st = new StringBuilder();
            if (mono) cls.append("mono ");
            if (sc) cls.append("sc ");
            if (colorCls != null) { cls.append(colorCls).append(' '); st.append(colorStyle).append(';'); }
            if (fill != null) { cls.append("bf "); st.append(fill).append(';'); }
            if (size != 1) st.append("font-size:").append(Ooxml.f(size)).append("em;");
            if (cls.length() > 0 || st.length() > 0) {
                o.append("<span");
                if (cls.length() > 0) o.append(" class=\"").append(cls.toString().trim()).append('"');
                if (st.length() > 0) o.append(" style=\"").append(st).append('"');
                o.append('>');
            }
            if (b) o.append("<b>"); if (i) o.append("<i>"); if (u) o.append("<u>"); if (s) o.append("<s>");
            if (sup) o.append("<sup>"); if (sub) o.append("<sub>");
            return o.toString();
        }
        String close() {
            StringBuilder o = new StringBuilder();
            if (sub) o.append("</sub>"); if (sup) o.append("</sup>");
            if (s) o.append("</s>"); if (u) o.append("</u>"); if (i) o.append("</i>"); if (b) o.append("</b>");
            if (mono || sc || colorCls != null || fill != null || size != 1) o.append("</span>");
            return o.toString();
        }
    }

    static final Pattern MONO = Pattern.compile("(?i).*(courier|consolas|mono|menlo|lucida console|source code|fira code|inconsolata).*");

    /** colorFrom: index in rp where colours start counting (skips paragraph-style colours for headings). */
    Fmt fmt(List<X> rp, boolean heading, boolean inLink, int colorFrom) {
        Fmt f = new Fmt();
        f.b = !heading && onVal(last(rp, "b"));
        f.i = onVal(last(rp, "i"));
        X u = last(rp, "u");
        f.u = u != null && !"none".equals(u.attr("val", "single")) && !inLink;
        f.s = onVal(last(rp, "strike")) || onVal(last(rp, "dstrike"));
        X va = last(rp, "vertAlign");
        String v = va == null ? "" : va.attr("val", "");
        f.sup = v.equals("superscript");
        f.sub = v.equals("subscript");
        f.caps = onVal(last(rp, "caps"));
        f.sc = !f.caps && onVal(last(rp, "smallCaps"));
        f.hidden = onVal(last(rp, "vanish")) || onVal(last(rp, "webHidden"));
        if (!heading) {
            X sz = last(rp, "sz");
            if (sz != null) {
                double ratio = sz.num("val", (int) baseSz) / baseSz;
                if (ratio < 0.86 || ratio > 1.14) f.size = Math.round(Math.max(0.6, Math.min(2.4, ratio)) * 20) / 20.0;
                if (f.sup || f.sub) f.size = 1;
            }
        }
        X fonts = last(rp, "rFonts");
        if (fonts != null) {
            String fn = fonts.attr("ascii", fonts.attr("hAnsi", ""));
            f.mono = MONO.matcher(fn).matches();
        }
        if (!inLink) {
            X c = last(colorFrom > 0 ? rp.subList(Math.min(colorFrom, rp.size()), rp.size()) : rp, "color");
            if (c != null) {
                Integer col = null;
                String val = c.attr("val", "auto");
                if (!val.equals("auto")) col = Ooxml.hex(val);
                if (col == null && c.attr("themeColor") != null) col = themeColor(c.attr("themeColor"));
                if (col != null) { String[] tc = Ooxml.textColor(col); f.colorCls = tc[0]; f.colorStyle = tc[1]; }
            }
        }
        X hl = last(rp, "highlight");
        if (hl != null && !"none".equals(hl.attr("val", "none"))) f.fill = Ooxml.fillStyle(Ooxml.PRESET.get(hl.attr("val")));
        if (f.fill == null) {
            X shd = last(rp, "shd");
            if (shd != null) f.fill = Ooxml.fillStyle(Ooxml.hex(shd.attr("fill", "auto")));
        }
        return f;
    }

    Integer themeColor(String name) {
        String k = name;
        switch (name) {
            case "text1": case "dark1": k = "dk1"; break;
            case "background1": case "light1": k = "lt1"; break;
            case "text2": case "dark2": k = "dk2"; break;
            case "background2": case "light2": k = "lt2"; break;
            case "hyperlink": k = "hlink"; break;
            case "followedHyperlink": k = "folHlink"; break;
            default: break;
        }
        return theme.colors.get(k);
    }

    // ---------------- lists ----------------
    X absFor(String numId) {
        X an = absNum.get(numAbs.get(numId));
        if (an != null && an.cs("lvl").isEmpty() && an.cv("numStyleLink") != null) {
            Style st = styles.get(an.cv("numStyleLink"));
            X np = st == null || st.pPr == null ? null : st.pPr.c("numPr");
            if (np != null && np.cv("numId") != null) { X a2 = absNum.get(numAbs.get(np.cv("numId"))); if (a2 != null) return a2; }
        }
        return an;
    }

    X level(String numId, int ilvl) {
        Map<Integer, X> ov = numOverrides.get(numId);
        if (ov != null && ov.get(ilvl) != null && ov.get(ilvl).c("lvl") != null) return ov.get(ilvl).c("lvl");
        X an = absFor(numId);
        if (an == null) return null;
        for (X l : an.cs("lvl")) if (l.num("ilvl", -1) == ilvl) return l;
        return null;
    }

    int styleLevel(String numId, String styleId) {
        X an = absFor(numId);
        if (an != null && styleId != null) for (X l : an.cs("lvl")) if (styleId.equals(l.cv("pStyle"))) return l.num("ilvl", 0);
        return 0;
    }

    int start(String numId, int ilvl) {
        X l = level(numId, ilvl);
        X s = l == null ? null : l.c("start");
        return s == null ? 1 : s.num("val", 1);
    }

    /** {marker text, "b" for bullets}; null when not a list item. */
    String[] marker(String numId, int ilvl) {
        X an = absFor(numId);
        X lvl = level(numId, ilvl);
        if (an == null || lvl == null) return null;
        String key = an.attr("abstractNumId", numId);
        Ctr c = ctrs.get(key);
        if (c == null) { c = new Ctr(); ctrs.put(key, c); }
        if (numSeen.add(numId)) {
            Map<Integer, X> ov = numOverrides.get(numId);
            if (ov != null) for (Map.Entry<Integer, X> e : ov.entrySet()) {
                X so = e.getValue().c("startOverride");
                int l = e.getKey();
                if (so != null && l >= 0 && l < 9) { c.v[l] = so.num("val", 1) - 1; c.set[l] = true; for (int d = l + 1; d < 9; d++) c.set[d] = false; }
            }
        }
        if (!c.set[ilvl]) { c.v[ilvl] = start(numId, ilvl) - 1; c.set[ilvl] = true; }
        c.v[ilvl]++;
        for (int l = ilvl + 1; l < 9; l++) c.set[l] = false;
        String fmt = lvl.cv("numFmt");
        if (fmt == null) fmt = "decimal";
        String text = lvl.cv("lvlText");
        if (fmt.equals("bullet")) {
            X rf = lvl.path("rPr", "rFonts");
            return new String[]{bullet(text, rf == null ? "" : rf.attr("ascii", "")), "b"};
        }
        if (fmt.equals("none") || text == null) return new String[]{"", ""};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '%' && i + 1 < text.length() && Character.isDigit(text.charAt(i + 1))) {
                int L = text.charAt(++i) - '1';
                if (L < 0 || L > 8) continue;
                int val = c.set[L] ? c.v[L] : start(numId, L);
                X ll = level(numId, L);
                String lf = ll == null || ll.cv("numFmt") == null ? "decimal" : ll.cv("numFmt");
                if (lvl.c("isLgl") != null) lf = "decimal";
                sb.append(formatNum(val, lf));
            } else sb.append(ch);
        }
        return new String[]{sb.toString(), ""};
    }

    static String bullet(String t, String font) {
        if (t == null || t.isEmpty()) return "•";
        char c = t.charAt(0);
        if (c == 'o' && t.length() == 1) return "◦";
        if (c >= 0xF000 && c <= 0xF0FF) {
            switch (c - 0xF000) {
                case 0xA7: return "▪";
                case 0xD8: return "➢";
                case 0xFC: return "✓";
                case 0x76: return "❖";
                case 0xA8: return "◦";
                case 0x6F: return "◦";
                case 0x71: return "❑";
                case 0x6E: return "■";
                case 0x6C: return "●";
                case 0xE0: case 0xE8: return "→";
                default: return "•";
            }
        }
        if (c == '·') return "•";
        return t;
    }

    static String formatNum(int n, String fmt) {
        switch (fmt) {
            case "lowerLetter": return letters(n, false);
            case "upperLetter": return letters(n, true);
            case "lowerRoman": return roman(n).toLowerCase(Locale.ROOT);
            case "upperRoman": return roman(n);
            case "decimalZero": return n < 10 && n >= 0 ? "0" + n : String.valueOf(n);
            case "ordinal": {
                int m = n % 100;
                String suf = m >= 11 && m <= 13 ? "th" : n % 10 == 1 ? "st" : n % 10 == 2 ? "nd" : n % 10 == 3 ? "rd" : "th";
                return n + suf;
            }
            case "chicago": { String[] s = {"*", "†", "‡", "§"}; StringBuilder o = new StringBuilder(); int k = Math.max(1, n); for (int i = 0; i < (k - 1) / 4 + 1; i++) o.append(s[(k - 1) % 4]); return o.toString(); }
            default: return String.valueOf(n);
        }
    }

    static String letters(int n, boolean upper) {
        if (n <= 0) return String.valueOf(n);
        char c = (char) ((upper ? 'A' : 'a') + (n - 1) % 26);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i <= (n - 1) / 26; i++) sb.append(c);
        return sb.toString();
    }

    static String roman(int n) {
        if (n <= 0 || n >= 4000) return String.valueOf(n);
        int[] v = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] s = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length; i++) while (n >= v[i]) { sb.append(s[i]); n -= v[i]; }
        return sb.toString();
    }

    // ---------------- notes ----------------
    void noteRef(String id, boolean end, Inl s) {
        X note = (end ? endnotes : footnotes).get(id);
        if (note == null) return;
        int n = end ? ++enCount : ++fnCount;
        String nid = (end ? "en" : "fn") + n;
        String label = end ? roman(n).toLowerCase(Locale.ROOT) : String.valueOf(n);
        s.plainFmt();
        String href = end ? TOKEN + "@" + nid : "#" + nid;
        s.o.append("<sup class=\"fnref\"><a href=\"").append(href).append("\" id=\"").append(nid).append("r\" role=\"doc-noteref\">").append(label).append("</a></sup>");
        s.text = true;
        if (end) ids.put(nid + "r", doc.sections.size());
        String[] saved = curNote;
        Map<String, Ooxml.Rel> savedRels = curRels;
        Map<String, Ooxml.Rel> nr = end ? enRels : fnRels;
        if (nr != null) curRels = nr;
        curNote = new String[]{nid, label};
        StringBuilder nb = new StringBuilder();
        depth++;
        ArrayDeque<Fld> savedFields = new ArrayDeque<>(fields);
        fields.clear();
        blocks(note, nb);
        fields.clear();
        fields.addAll(savedFields);
        depth--;
        curNote = saved;
        curRels = savedRels;
        String aside = "<aside role=\"doc-footnote\" id=\"" + nid + "\">" + nb + "</aside>\n";
        if (end) endHtml.append(aside); else secNotes.add(aside);
    }

    // ---------------- tables ----------------
    static final class Cell { X tc; int col, span = 1, rows = 1; boolean cont, restart; }

    void flatten(X parent, String name, List<X> out) {
        for (X e : parent.els()) {
            if (e.n.equals(name)) out.add(e);
            else if (e.n.equals("sdt")) { X c = e.c("sdtContent"); if (c != null) flatten(c, name, out); }
            else if (e.n.equals("customXml") || e.n.equals("ins")) flatten(e, name, out);
        }
    }

    void table(X tbl, StringBuilder o) {
        List<X> rows = new ArrayList<>();
        flatten(tbl, "tr", rows);
        if (rows.isEmpty()) return;
        List<List<Cell>> grid = new ArrayList<>();
        int maxCols = 0;
        for (X tr : rows) {
            List<Cell> cells = new ArrayList<>();
            X trPr = tr.c("trPr");
            int col = trPr != null && trPr.c("gridBefore") != null ? trPr.c("gridBefore").num("val", 0) : 0;
            List<X> tcs = new ArrayList<>();
            flatten(tr, "tc", tcs);
            for (X tc : tcs) {
                Cell c = new Cell();
                c.tc = tc;
                c.col = col;
                X pr = tc.c("tcPr");
                if (pr != null) {
                    if (pr.c("gridSpan") != null) c.span = Math.max(1, pr.c("gridSpan").num("val", 1));
                    X vm = pr.c("vMerge");
                    if (vm != null) { if ("restart".equals(vm.attr("val"))) c.restart = true; else c.cont = true; }
                }
                col += c.span;
                cells.add(c);
            }
            maxCols = Math.max(maxCols, col);
            grid.add(cells);
        }
        for (int r = 0; r < grid.size(); r++) {
            for (Cell c : grid.get(r)) {
                if (!c.restart) continue;
                for (int r2 = r + 1; r2 < grid.size(); r2++) {
                    Cell below = null;
                    for (Cell x : grid.get(r2)) if (x.col == c.col) { below = x; break; }
                    if (below == null || !below.cont) break;
                    c.rows++;
                }
            }
        }
        o.append("<div class=\"tbl\"><table").append(maxCols >= 6 ? " class=\"wide\"" : "").append(">\n");
        for (int r = 0; r < grid.size(); r++) {
            X trPr = rows.get(r).c("trPr");
            boolean head = trPr != null && onVal(trPr.c("tblHeader"));
            o.append(head ? "<tr class=\"hd\">" : "<tr>");
            for (Cell c : grid.get(r)) {
                if (c.cont) continue;
                o.append("<td");
                if (c.span > 1) o.append(" colspan=\"").append(c.span).append('"');
                if (c.rows > 1) o.append(" rowspan=\"").append(c.rows).append('"');
                X pr = c.tc.c("tcPr");
                X shd = pr == null ? null : pr.c("shd");
                String fill = shd == null ? null : Ooxml.fillStyle(Ooxml.hex(shd.attr("fill", "auto")));
                if (fill != null) o.append(" class=\"bf\" style=\"").append(fill).append('"');
                o.append('>');
                StringBuilder cb = new StringBuilder();
                blocks(c.tc, cb);
                o.append(cb);
                o.append("</td>\n");
            }
            o.append("</tr>\n");
        }
        o.append("</table></div>\n");
    }

    // ---------------- pictures, text boxes, charts ----------------
    String picHtml(X pic, long cx, String rid0) {
        String rid = rid0;
        X blip = pic == null ? null : pic.find("blip");
        if (blip != null) {
            rid = blip.attr("r:embed");
            X svg = blip.find("svgBlip");
            if (svg != null && svg.attr("r:embed") != null && curRels.get(svg.attr("r:embed")) != null) rid = svg.attr("r:embed");
        }
        Ooxml.Rel rel = rid == null ? null : curRels.get(rid);
        if (rel == null || rel.external || !Ooxml.webImage(rel.target) || z.getEntry(rel.target) == null) return null;
        StringBuilder o = new StringBuilder("<img src=\"").append(Ooxml.zurl(rel.target)).append("\" alt=\"\"");
        if (cx > 0) o.append(" style=\"width:").append(Math.max(1, Math.round(cx / 9525.0))).append("px\"");
        return o.append('>').toString();
    }

    void drawing(X d, Inl s) {
        X box = d.c("inline");
        boolean inline = box != null;
        if (box == null) box = d.c("anchor");
        if (box == null) return;
        String behind = box.attr("behindDoc", "0");
        X ext = box.c("extent");
        long cx = ext == null ? 0 : ext.lnum("cx", 0);
        X gd = box.find("graphicData");
        if (gd == null) return;
        List<X> pics = new ArrayList<>();
        outside(gd, "pic", pics);
        List<X> txs = new ArrayList<>();
        gd.findAll("txbxContent", txs);
        X chart = gd.find("chart");
        X dgm = gd.find("relIds");
        if (pics.size() == 1 && txs.isEmpty() && chart == null) {
            if (!inline && (behind.equals("1") || behind.equals("true"))) return;
            String img = picHtml(pics.get(0), cx, null);
            if (img == null) return;
            if (inline) { s.fmt(null); s.o.append(img); s.media = true; }
            else s.floats.add("<div class=\"fig\">" + img + "</div>\n");
            return;
        }
        for (X p : pics) {
            String img = picHtml(p, 0, null);
            if (img != null) s.floats.add("<div class=\"fig\">" + img + "</div>\n");
        }
        for (X t : txs) {
            StringBuilder tb = new StringBuilder();
            depth++;
            blocks(t, tb);
            depth--;
            if (tb.length() > 0) s.floats.add("<div class=\"txbx\">" + tb + "</div>\n");
        }
        if (chart != null) {
            Ooxml.Rel rel = curRels.get(chart.attr("r:id", ""));
            if (rel != null) s.floats.add(Chart.html(z, rel.target, theme, cx > 0 ? Math.round(cx / 9525.0) : 0));
        }
        if (dgm != null) {
            String sa = smartArt(dgm);
            if (sa != null) s.floats.add(sa);
        }
    }

    String smartArt(X relIds) {
        Ooxml.Rel rel = curRels.get(relIds.attr("r:dm", ""));
        X dm = rel == null ? null : Ooxml.parse(z, rel.target);
        if (dm == null) return null;
        X lst = dm.c("ptLst");
        if (lst == null) return null;
        StringBuilder o = new StringBuilder();
        for (X pt : lst.cs("pt")) {
            String type = pt.attr("type", "node");
            if (!type.equals("node") && !type.equals("asst")) continue;
            X t = pt.c("t");
            if (t == null) continue;
            for (X p : t.cs("p")) {
                String txt = p.words();
                if (!txt.isEmpty()) o.append("<li>").append(Ooxml.esc(txt)).append("</li>\n");
            }
        }
        return o.length() == 0 ? null : "<div class=\"txbx sa\"><ul>\n" + o + "</ul></div>\n";
    }

    /** Every element of that name but those inside a text box, whose contents are shown on their own. */
    static void outside(X e, String name, List<X> out) {
        for (X x : e.els()) {
            if (x.n.equals("txbxContent")) continue;
            if (x.n.equals(name)) out.add(x); else outside(x, name, out);
        }
    }

    static final Pattern VML_W = Pattern.compile("width:\\s*([0-9.]+)\\s*(pt|px|in|cm|mm)?");

    void vml(X e, Inl s) {
        List<X> txs = new ArrayList<>();
        e.findAll("txbxContent", txs);
        for (X t : txs) {
            StringBuilder tb = new StringBuilder();
            depth++;
            blocks(t, tb);
            depth--;
            if (tb.length() > 0) s.floats.add("<div class=\"txbx\">" + tb + "</div>\n");
        }
        List<X> ims = new ArrayList<>();
        outside(e, "imagedata", ims);
        for (X im : ims) {
            long cx = 0;
            X shape = e.find("shape");
            if (shape != null) {
                Matcher m = VML_W.matcher(shape.attr("style", ""));
                if (m.find()) {
                    double v = Double.parseDouble(m.group(1));
                    String u = m.group(2) == null ? "px" : m.group(2);
                    double px = u.equals("pt") ? v * 4 / 3 : u.equals("in") ? v * 96 : u.equals("cm") ? v * 37.8 : u.equals("mm") ? v * 3.78 : v;
                    cx = Math.round(px * 9525);
                }
            }
            String img = picHtml(null, cx, im.attr("r:id"));
            if (img == null) continue;
            if (e.n.equals("object") || txs.isEmpty()) { s.fmt(null); s.o.append(img); s.media = true; }
            else s.floats.add("<div class=\"fig\">" + img + "</div>\n");
        }
    }

    // ---------------- symbols & equations ----------------
    static final String SYM_LOWER = "αβχδεφγηιϕκλμνοπθρστυϖωξψζ";
    static final String SYM_UPPER = "ΑΒΧΔΕΦΓΗΙϑΚΛΜΝΟΠΘΡΣΤΥςΩΞΨΖ";

    static String sym(X e) {
        String font = e.attr("font", "").toLowerCase(Locale.ROOT);
        int code;
        try { code = Integer.parseInt(e.attr("char", "0"), 16); } catch (Exception ex) { return ""; }
        if (code >= 0xF000) code -= 0xF000;
        if (font.contains("symbol")) {
            if (code >= 'a' && code <= 'z') return String.valueOf(SYM_LOWER.charAt(code - 'a'));
            if (code >= 'A' && code <= 'Z') return String.valueOf(SYM_UPPER.charAt(code - 'A'));
            switch (code) {
                case 0xB7: return "•"; case 0xB4: return "×"; case 0xB1: return "±"; case 0xA3: return "≤";
                case 0xB3: return "≥"; case 0xB9: return "≠"; case 0xBB: return "≈"; case 0xAE: return "→";
                case 0xAC: return "←"; case 0xDE: return "⇒"; case 0xA5: return "∞"; case 0xB0: return "°";
                case 0xD6: return "√"; case 0xE5: return "∑"; case 0xF2: return "∫"; case 0xB6: return "∂";
                case 0xD1: return "∇"; case 0xC6: return "∅"; case 0xCE: return "∈"; case 0xC7: return "∩";
                case 0xC8: return "∪"; case 0xA2: return "′"; case 0xB2: return "″"; case 0xBA: return "≡";
                default: return code >= 0x20 && code < 0x7F ? String.valueOf((char) code) : "";
            }
        }
        if (font.contains("wingdings") || font.contains("webdings")) {
            switch (code) {
                case 0xFC: return "✓"; case 0xFB: return "✗"; case 0xFE: return "☑"; case 0xA8: case 0x6F: return "☐";
                case 0xA7: return "▪"; case 0x9F: return "•"; case 0xD8: return "➢"; case 0xE0: case 0xE8: case 0xF0: return "→";
                case 0x4A: return "☺"; case 0x4C: return "☹"; case 0x6C: return "●"; case 0x6E: return "■";
                case 0x71: return "❑"; case 0x76: return "❖"; case 0x77: return "⬥";
                default: return "";
            }
        }
        return code >= 0x20 ? String.valueOf((char) code) : "";
    }

    static void math(X e, StringBuilder o) { for (X c : e.els()) mathEl(c, o); }

    static void arg(X c, String name, StringBuilder o) { X a = c.c(name); if (a != null) math(a, o); }

    static boolean has(X c, String name) { X a = c.c(name); return a != null && !a.text().trim().isEmpty(); }

    static String chr(X pr, String def) {
        if (pr == null) return def;
        X ch = pr.c("chr");
        if (ch == null) return def;
        String v = ch.attr("val");
        return v == null ? "" : v;
    }

    static void mathEl(X c, StringBuilder o) {
        switch (c.n) {
            case "r": { X t = c.c("t"); if (t != null) o.append(Ooxml.esc(t.text())); break; }
            case "f": o.append("<span class=\"frac\"><span>"); arg(c, "num", o); o.append("</span><span>"); arg(c, "den", o); o.append("</span></span>"); break;
            case "sSup": arg(c, "e", o); o.append("<sup>"); arg(c, "sup", o); o.append("</sup>"); break;
            case "sSub": arg(c, "e", o); o.append("<sub>"); arg(c, "sub", o); o.append("</sub>"); break;
            case "sSubSup": arg(c, "e", o); o.append("<sub>"); arg(c, "sub", o); o.append("</sub><sup>"); arg(c, "sup", o); o.append("</sup>"); break;
            case "sPre": o.append("<sub>"); arg(c, "sub", o); o.append("</sub><sup>"); arg(c, "sup", o); o.append("</sup>"); arg(c, "e", o); break;
            case "rad":
                if (has(c, "deg")) { o.append("<sup>"); arg(c, "deg", o); o.append("</sup>"); }
                o.append("√<span class=\"rad\">"); arg(c, "e", o); o.append("</span>");
                break;
            case "nary":
                o.append("<span class=\"nary\">").append(Ooxml.esc(chr(c.c("naryPr"), "∫"))).append("</span>");
                if (has(c, "sub")) { o.append("<sub>"); arg(c, "sub", o); o.append("</sub>"); }
                if (has(c, "sup")) { o.append("<sup>"); arg(c, "sup", o); o.append("</sup>"); }
                arg(c, "e", o);
                break;
            case "d": {
                X pr = c.c("dPr");
                String beg = "(", end = ")", sep = "|";
                if (pr != null) {
                    if (pr.c("begChr") != null) beg = pr.c("begChr").attr("val", "");
                    if (pr.c("endChr") != null) end = pr.c("endChr").attr("val", "");
                    if (pr.c("sepChr") != null) sep = pr.c("sepChr").attr("val", "");
                }
                o.append(Ooxml.esc(beg));
                List<X> es = c.cs("e");
                for (int i = 0; i < es.size(); i++) { if (i > 0) o.append(Ooxml.esc(sep)); math(es.get(i), o); }
                o.append(Ooxml.esc(end));
                break;
            }
            case "func": arg(c, "fName", o); o.append(' '); arg(c, "e", o); break;
            case "acc": arg(c, "e", o); o.append(Ooxml.esc(chr(c.c("accPr"), "̂"))); break;
            case "bar": o.append("<span class=\"rad\">"); arg(c, "e", o); o.append("</span>"); break;
            case "limLow": arg(c, "e", o); o.append("<sub>"); arg(c, "lim", o); o.append("</sub>"); break;
            case "limUpp": arg(c, "e", o); o.append("<sup>"); arg(c, "lim", o); o.append("</sup>"); break;
            case "m": {
                o.append('[');
                List<X> rows = c.cs("mr");
                for (int i = 0; i < rows.size(); i++) {
                    if (i > 0) o.append("; ");
                    List<X> es = rows.get(i).cs("e");
                    for (int j = 0; j < es.size(); j++) { if (j > 0) o.append(", "); math(es.get(j), o); }
                }
                o.append(']');
                break;
            }
            case "eqArr": {
                List<X> es = c.cs("e");
                for (int i = 0; i < es.size(); i++) { if (i > 0) o.append("<br>\n"); math(es.get(i), o); }
                break;
            }
            default:
                if (!c.n.endsWith("Pr")) math(c, o);
                break;
        }
    }
}
