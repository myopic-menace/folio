package com.ev.folio;

import java.util.*;
import java.util.regex.*;

/** Markdown → HTML. CommonMark-ish plus the Obsidian bits (wikilinks, callouts, ==highlights==, tags, tasks). */
public final class Md {
    public static final class Heading { public int level; public String text, id; }

    public final List<Heading> headings = new ArrayList<>();
    public String title;
    final Set<String> ids = new HashSet<>();
    private final Map<String, Integer> again = new HashMap<>();
    /** Nesting depth (lists, quotes). Only top-level headings get fold sections. */
    int depth;
    /** Levels of the fold sections currently open. */
    final Deque<Integer> open = new ArrayDeque<>();

    static final Pattern FENCE = Pattern.compile("^\\s{0,3}(```+|~~~+)\\s*([^`\\s]*).*$");
    static final Pattern ATX = Pattern.compile("^\\s{0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$");
    static final Pattern HR = Pattern.compile("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$");
    static final Pattern LIST = Pattern.compile("^(\\s*)([-*+]|\\d{1,9}[.)])(\\s+|$)(.*)$");
    static final Pattern QUOTE = Pattern.compile("^\\s{0,3}>\\s?(.*)$");
    static final Pattern TABLE_SEP = Pattern.compile("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$");
    static final Pattern CALLOUT = Pattern.compile("^\\[!(\\w+)\\]([+-]?)\\s*(.*)$");

    public static Md parse(String src, List<String> outHtml) {
        Md m = new Md();
        src = src.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ");
        List<String> lines = new ArrayList<>(Arrays.asList(src.split("\n", -1)));
        // YAML front matter
        if (!lines.isEmpty() && lines.get(0).trim().equals("---")) {
            for (int i = 1; i < lines.size(); i++) {
                String t = lines.get(i).trim();
                if (t.equals("---") || t.equals("...")) {
                    for (int j = 1; j < i; j++) {
                        String l = lines.get(j);
                        if (l.startsWith("title:")) m.title = l.substring(6).trim().replaceAll("^[\"']|[\"']$", "");
                    }
                    lines = new ArrayList<>(lines.subList(i + 1, lines.size()));
                    break;
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        m.blocks(lines, sb);
        while (!m.open.isEmpty()) { sb.append("</div></section>\n"); m.open.pop(); }
        outHtml.add(sb.toString());
        return m;
    }

    void blocks(List<String> L, StringBuilder out) {
        int i = 0, n = L.size();
        while (i < n) {
            String line = L.get(i);
            if (line.trim().isEmpty()) { i++; continue; }
            Matcher fm = FENCE.matcher(line);
            if (fm.matches()) {
                String fence = fm.group(1);
                String lang = fm.group(2);
                StringBuilder code = new StringBuilder();
                i++;
                while (i < n && !L.get(i).trim().startsWith(fence)) { code.append(L.get(i)).append('\n'); i++; }
                i++;
                out.append("<pre><code").append(lang.isEmpty() ? "" : " class=\"lang-" + esc(lang) + "\"").append('>')
                        .append(esc(code.toString())).append("</code></pre>\n");
                continue;
            }
            Matcher am = ATX.matcher(line);
            if (am.matches()) {
                heading(am.group(1).length(), am.group(2), out);
                i++; continue;
            }
            if (HR.matcher(line).matches()) { out.append("<hr>\n"); i++; continue; }
            if (QUOTE.matcher(line).matches()) {
                List<String> q = new ArrayList<>();
                while (i < n) {
                    Matcher qm = QUOTE.matcher(L.get(i));
                    if (qm.matches()) q.add(qm.group(1));
                    else if (!L.get(i).trim().isEmpty() && !q.isEmpty() && !q.get(q.size() - 1).trim().isEmpty()) q.add(L.get(i)); // lazy continuation
                    else break;
                    i++;
                }
                Matcher cm = q.isEmpty() ? null : CALLOUT.matcher(q.get(0).trim());
                if (cm != null && cm.matches()) {
                    String type = cm.group(1).toLowerCase(Locale.ROOT);
                    String title = cm.group(3).isEmpty() ? Character.toUpperCase(type.charAt(0)) + type.substring(1) : cm.group(3);
                    out.append("<div class=\"callout callout-").append(esc(type)).append("\"><div class=\"callout-title\">")
                            .append(inline(title)).append("</div>");
                    nested(q.subList(1, q.size()), out);
                    out.append("</div>\n");
                } else {
                    out.append("<blockquote>");
                    nested(q, out);
                    out.append("</blockquote>\n");
                }
                continue;
            }
            Matcher lm = LIST.matcher(line);
            if (lm.matches()) {
                List<String> block = new ArrayList<>();
                int baseIndent = lm.group(1).length();
                while (i < n) {
                    String l = L.get(i);
                    if (l.trim().isEmpty()) {
                        // keep blank if list continues
                        int j = i + 1;
                        while (j < n && L.get(j).trim().isEmpty()) j++;
                        if (j < n && (LIST.matcher(L.get(j)).matches() && indent(L.get(j)) >= baseIndent || indent(L.get(j)) > baseIndent + 1)) {
                            block.add(""); i++; continue;
                        }
                        break;
                    }
                    Matcher lm2 = LIST.matcher(l);
                    if (!block.isEmpty() && lm2.matches() && lm2.group(1).length() <= baseIndent
                            && Character.isDigit(lm2.group(2).charAt(0)) != Character.isDigit(lm.group(2).charAt(0))) break;
                    if (block.isEmpty() || lm2.matches() || indent(l) > baseIndent || !startsBlock(l)) { block.add(l); i++; }
                    else break;
                }
                list(block, out);
                continue;
            }
            if (line.contains("|") && i + 1 < n && TABLE_SEP.matcher(L.get(i + 1)).matches()) {
                List<String> head = cells(line);
                List<String> aligns = new ArrayList<>();
                for (String c : cells(L.get(i + 1))) {
                    c = c.trim();
                    aligns.add(c.startsWith(":") && c.endsWith(":") ? "center" : c.endsWith(":") ? "right" : "");
                }
                i += 2;
                out.append("<div class=\"table\"><table><thead><tr>");
                for (int k = 0; k < head.size(); k++) out.append(td("th", head.get(k), aligns, k));
                out.append("</tr></thead><tbody>");
                while (i < n && L.get(i).contains("|") && !L.get(i).trim().isEmpty()) {
                    out.append("<tr>");
                    List<String> row = cells(L.get(i));
                    for (int k = 0; k < head.size(); k++) out.append(td("td", k < row.size() ? row.get(k) : "", aligns, k));
                    out.append("</tr>");
                    i++;
                }
                out.append("</tbody></table></div>\n");
                continue;
            }
            // paragraph (+ setext heading)
            StringBuilder para = new StringBuilder();
            while (i < n && !L.get(i).trim().isEmpty()) {
                String l = L.get(i);
                if (para.length() > 0) {
                    String t = l.trim();
                    if (t.matches("=+")) { heading(1, para.toString(), out); para.setLength(0); i++; break; }
                    if (t.matches("-+") ) { heading(2, para.toString(), out); para.setLength(0); i++; break; }
                    if (startsBlock(l)) break;
                    para.append('\n');
                }
                para.append(l.trim());
                i++;
            }
            if (para.length() > 0) out.append("<p>").append(inline(para.toString()).replace("\n", "<br>\n")).append("</p>\n");
        }
    }

    static String td(String tag, String c, List<String> aligns, int k) {
        String a = k < aligns.size() ? aligns.get(k) : "";
        return "<" + tag + (a.isEmpty() ? "" : " style=\"text-align:" + a + "\"") + ">" + inline(c.trim()) + "</" + tag + ">";
    }

    static List<String> cells(String row) {
        String r = row.trim();
        if (r.startsWith("|")) r = r.substring(1);
        if (r.endsWith("|") && !r.endsWith("\\|")) r = r.substring(0, r.length() - 1);
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean code = false;
        for (int i = 0; i < r.length(); i++) {
            char ch = r.charAt(i);
            if (ch == '`') code = !code;
            if (ch == '\\' && i + 1 < r.length() && r.charAt(i + 1) == '|') { cur.append('|'); i++; continue; }
            if (ch == '|' && !code) { out.add(cur.toString()); cur.setLength(0); continue; }
            cur.append(ch);
        }
        out.add(cur.toString());
        return out;
    }

    boolean startsBlock(String l) {
        return FENCE.matcher(l).matches() || ATX.matcher(l).matches() || HR.matcher(l).matches()
                || QUOTE.matcher(l).matches() || LIST.matcher(l).matches();
    }

    static int indent(String l) { int k = 0; while (k < l.length() && l.charAt(k) == ' ') k++; return k; }

    void nested(List<String> L, StringBuilder out) { depth++; try { blocks(L, out); } finally { depth--; } }

    void heading(int level, String raw, StringBuilder out) {
        String text = raw.trim();
        String plain = text.replaceAll("[*_`=~\\[\\]]", "").trim();
        String id = plain.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "-").replaceAll("^-|-$", "");
        if (id.isEmpty()) id = "h";
        String base = id;
        int k = again.containsKey(base) ? again.get(base) : 2;       // where counting got to, for a note with the same heading thousands of times
        while (ids.contains(id)) id = base + "-" + k++;
        again.put(base, k);
        ids.add(id);
        Heading h = new Heading(); h.level = level; h.text = plain; h.id = id;
        headings.add(h);
        if (title == null && level == 1) title = plain;
        if (depth == 0) {
            // Obsidian-style folding: a heading owns everything until the next heading of the same or higher level.
            while (!open.isEmpty() && open.peek() >= level) { out.append("</div></section>\n"); open.pop(); }
            out.append("<section class=\"fold\" data-level=\"").append(level).append("\">");
            out.append("<h").append(level).append(" id=\"").append(id).append("\" class=\"fh\">").append(inline(text)).append("</h").append(level).append(">");
            out.append("<div class=\"fold-body\">\n");
            open.push(level);
        } else {
            out.append("<h").append(level).append(" id=\"").append(id).append("\">").append(inline(text)).append("</h").append(level).append(">\n");
        }
    }

    void list(List<String> block, StringBuilder out) {
        // split into items at the smallest marker indent
        int base = Integer.MAX_VALUE;
        for (String l : block) { Matcher m = LIST.matcher(l); if (m.matches()) base = Math.min(base, m.group(1).length()); }
        List<List<String>> items = new ArrayList<>();
        List<String> markers = new ArrayList<>();
        boolean loose = false;
        for (String l : block) {
            Matcher m = LIST.matcher(l);
            // a first item indented more than the ones after it is an item too (it was dropped)
            if (m.matches() && (m.group(1).length() == base || items.isEmpty())) {
                List<String> it = new ArrayList<>();
                it.add(m.group(4));
                items.add(it);
                markers.add(m.group(2));
                continue;
            }
            if (items.isEmpty()) continue;
            List<String> it = items.get(items.size() - 1);
            if (l.isEmpty()) { it.add(""); continue; }
            int cut = Math.min(indent(l), base + markers.get(markers.size() - 1).length() + 1);
            it.add(l.substring(cut));
        }
        for (List<String> it : items) {
            for (int k = 0; k < it.size() - 1; k++) if (it.get(k).isEmpty() && !it.get(k + 1).isEmpty() && !LIST.matcher(it.get(k + 1)).matches()) loose = true;
        }
        boolean ordered = Character.isDigit(markers.get(0).charAt(0));
        String start = ordered ? markers.get(0).replaceAll("\\D", "") : "1";
        out.append(ordered ? ("<ol" + (start.equals("1") ? "" : " start=\"" + start + "\"") + ">") : "<ul>");
        for (List<String> it : items) {
            while (!it.isEmpty() && it.get(it.size() - 1).isEmpty()) it.remove(it.size() - 1);
            String first = it.isEmpty() ? "" : it.get(0);
            String cls = "";
            String box = "";
            Matcher tm = Pattern.compile("^\\[([ xX/-])\\]\\s+(.*)$").matcher(first);
            if (tm.matches()) {
                boolean done = !tm.group(1).equals(" ");
                cls = done ? " class=\"task done\"" : " class=\"task\"";
                box = "<span class=\"box\">" + (done ? "✓" : "") + "</span>";
                it.set(0, tm.group(2));
            }
            out.append("<li").append(cls).append('>').append(box);
            StringBuilder inner = new StringBuilder();
            nested(it, inner);
            String s = inner.toString().trim();
            if (!loose && s.startsWith("<p>")) {
                int e = s.indexOf("</p>");
                s = s.substring(3, e) + s.substring(e + 4);
            }
            out.append(s).append("</li>\n");
        }
        out.append(ordered ? "</ol>\n" : "</ul>\n");
    }

    // ---------- inline ----------
    static final Pattern CODE = Pattern.compile("(`+)(.+?)\\1");
    /** An address, which may hold brackets of its own: .../Mercury_(planet) */
    static final String URL = "[^()\\s]*(?:\\([^()\\s]*\\)[^()\\s]*)+|[^)\\s]+";
    static final Pattern BR = Pattern.compile("(?<!\\\\)&lt;br\\s*/?&gt;", Pattern.CASE_INSENSITIVE);
    static final Pattern IMG = Pattern.compile("!\\[([^\\]]*)\\]\\((" + URL + ")(?:\\s+&quot;[^&]*&quot;)?\\)");
    static final Pattern LINK = Pattern.compile("\\[([^\\]]+)\\]\\((" + URL + ")(?:\\s+&quot;[^&]*&quot;)?\\)");
    static final Pattern WIKI = Pattern.compile("(!?)\\[\\[([^\\]|#]*)(#[^\\]|]*)?(?:\\|([^\\]]*))?\\]\\]");
    static final Pattern AUTO = Pattern.compile("&lt;(https?://[^&\\s]+)&gt;|(?<![\"'=(/])\\b(https?://[^\\s<]+[^\\s<.,;:!?)\\]'\"])");
    static final Pattern BOLD = Pattern.compile("(\\*\\*|__)(?=\\S)(.+?)(?<=\\S)\\1");
    static final Pattern ITAL = Pattern.compile("(?<![\\w*])\\*(?=\\S)(.+?)(?<=\\S)\\*(?!\\*)|(?<![\\w_])_(?=\\S)(.+?)(?<=\\S)_(?![\\w_])");
    static final Pattern STRIKE = Pattern.compile("~~(?=\\S)(.+?)(?<=\\S)~~");
    static final Pattern MARK = Pattern.compile("==(?=\\S)(.+?)(?<=\\S)==");
    static final Pattern TAG = Pattern.compile("(^|\\s)#([\\p{L}_][\\p{L}\\p{N}_/-]*)");
    static final Pattern ESCAPED = Pattern.compile("\\\\([\\\\`*_{}\\[\\]()#+\\-.!|~=>])");

    static String inline(String s) {
        List<String> keep = new ArrayList<>();
        // backslash escapes -> placeholders
        Matcher em = ESCAPED.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (em.find()) { keep.add(esc(em.group(1))); em.appendReplacement(sb, "\u0001" + (keep.size() - 1) + "\u0002"); }
        em.appendTail(sb);
        s = esc(sb.toString());
        s = protect(s, CODE, keep, new Fn() { public String f(Matcher m) { return "<code>" + m.group(2).trim() + "</code>"; } });
        s = protect(s, BR, keep, new Fn() { public String f(Matcher m) { return "<br>"; } });
        s = protect(s, IMG, keep, new Fn() { public String f(Matcher m) {
            return "<img src=\"" + m.group(2) + "\" alt=\"" + m.group(1) + "\">"; } });
        s = protect(s, WIKI, keep, new Fn() { public String f(Matcher m) {
            String target = m.group(2), alias = m.group(4);
            String label = alias != null ? alias : target + (m.group(3) != null && target.isEmpty() ? m.group(3).substring(1) : "");
            if (label.isEmpty() && m.group(3) != null) label = m.group(3).substring(1);
            return "<span class=\"wikilink\">" + (m.group(1).isEmpty() ? "" : "↳ ") + label + "</span>"; } });
        s = protect(s, LINK, keep, new Fn() { public String f(Matcher m) {
            return "<a href=\"" + m.group(2) + "\">" + m.group(1) + "</a>"; } });
        s = protect(s, AUTO, keep, new Fn() { public String f(Matcher m) {
            String u = m.group(1) != null ? m.group(1) : m.group(2);
            return "<a href=\"" + u + "\">" + u + "</a>"; } });
        s = BOLD.matcher(s).replaceAll("<strong>$2</strong>");
        Matcher im = ITAL.matcher(s);
        sb = new StringBuffer();
        while (im.find()) im.appendReplacement(sb, Matcher.quoteReplacement("<em>" + (im.group(1) != null ? im.group(1) : im.group(2)) + "</em>"));
        im.appendTail(sb);
        s = sb.toString();
        s = STRIKE.matcher(s).replaceAll("<del>$1</del>");
        s = MARK.matcher(s).replaceAll("<mark>$1</mark>");
        s = TAG.matcher(s).replaceAll("$1<span class=\"tag\">#$2</span>");
        // restore placeholders (may nest: restore repeatedly)
        for (int pass = 0; pass < 3 && s.indexOf('\u0001') >= 0; pass++) {
            Matcher pm = Pattern.compile("\u0001(\\d+)\u0002").matcher(s);
            sb = new StringBuffer();
            while (pm.find()) pm.appendReplacement(sb, Matcher.quoteReplacement(keep.get(Integer.parseInt(pm.group(1)))));
            pm.appendTail(sb);
            s = sb.toString();
        }
        return s;
    }

    interface Fn { String f(Matcher m); }

    static String protect(String s, Pattern p, List<String> keep, Fn fn) {
        Matcher m = p.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            keep.add(fn.f(m));
            m.appendReplacement(sb, "\u0001" + (keep.size() - 1) + "\u0002");
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static String esc(String s) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '&': b.append("&amp;"); break;
                case '"': b.append("&quot;"); break;
                default: b.append(c);
            }
        }
        return b.toString();
    }
}
