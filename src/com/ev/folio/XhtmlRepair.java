package com.ev.folio;

import java.util.*;

/**
 * Turns a page that isn't valid XHTML (Word "Save as HTML", hand-made or converter HTML) into well-formed XHTML,
 * the way a browser would read it: unclosed paragraphs and list items are closed, void tags (br, img…) are
 * self-closed, stray end tags are dropped, attributes get quotes, bare & and < are escaped, HTML-only entities
 * become numeric, and Office tags (o:p, v:…, w:…) lose their tags but keep their text.
 * The text of the page stays exactly the same, so reading positions and highlights stay put. Pure Java.
 */
final class XhtmlRepair {
    private XhtmlRepair() {}

    static final String XHTML_NS = "http://www.w3.org/1999/xhtml";

    static final Set<String> VOID = set("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr", "basefont", "frame", "keygen");
    /** Tags whose start closes an open <p> (HTML's rule). */
    static final Set<String> CLOSES_P = set("address", "article", "aside", "blockquote", "center", "details", "dialog", "dir", "div", "dl", "fieldset",
            "figcaption", "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hgroup", "hr", "main", "menu", "nav", "ol", "p",
            "pre", "section", "summary", "table", "ul", "li", "dd", "dt");
    /** Elements that stop the search for an open <p>/<li> (a scope boundary). */
    static final Set<String> SCOPE = set("html", "body", "table", "td", "th", "caption", "object", "applet", "marquee", "template", "svg", "math", "ol", "ul", "dl", "blockquote", "div", "section", "article", "aside", "figure", "nav");
    static final Set<String> RAW = set("script", "style");
    static final Set<String> HEAD = set("title", "meta", "link", "style", "script", "base", "noscript");

    static Set<String> set(String... a) { return new HashSet<>(Arrays.asList(a)); }

    /** Repaired page, or null when it can't be made well-formed. */
    static String repair(String src) {
        try {
            String out = run(src);
            return Xh.wellFormed(out) == null ? out : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------------------------------
    static final class El { String name; boolean foreign; El(String n, boolean f) { name = n; foreign = f; } }

    static String run(String s) {
        s = Xh.stripBom(s);
        StringBuilder out = new StringBuilder(s.length() + s.length() / 8);
        Deque<El> open = new ArrayDeque<>();
        Set<String> prefixes = declaredPrefixes(s);
        boolean sawRoot = false;
        int i = 0, n = s.length();
        out.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        while (i < n) {
            char c = s.charAt(i);
            if (c != '<') {
                int j = s.indexOf('<', i);
                if (j < 0) j = n;
                String text = s.substring(i, j);
                if (!open.isEmpty()) out.append(text(text));
                else if (!text.trim().isEmpty() && !sawRoot) {   // text before <html>: give it a body to live in
                    sawRoot = true;
                    out.append("<html xmlns=\"" + XHTML_NS + "\"><head><title></title></head><body>");
                    open.push(new El("html", false)); open.push(new El("body", false));
                    out.append(text(text));
                }
                i = j;
                continue;
            }
            if (s.startsWith("<!--", i)) {
                int j = s.indexOf("-->", i + 4);
                j = j < 0 ? n : j + 3;
                String body = s.substring(i + 4, Math.max(i + 4, j - 3)).replace("--", "- -");
                if (body.endsWith("-")) body += " ";
                if (!open.isEmpty()) out.append("<!--").append(body).append("-->");
                i = j;
                continue;
            }
            if (s.startsWith("<![CDATA[", i)) {
                int j = s.indexOf("]]>", i);
                j = j < 0 ? n : j + 3;
                if (!open.isEmpty()) out.append(s, i, j);
                i = j;
                continue;
            }
            if (s.startsWith("<!", i) || s.startsWith("<?", i)) {      // doctype, XML declaration, Office conditionals: dropped
                int j = s.indexOf('>', i);
                i = j < 0 ? n : j + 1;
                continue;
            }
            boolean end = i + 1 < n && s.charAt(i + 1) == '/';
            int ns = i + (end ? 2 : 1);
            if (ns >= n || !Character.isLetter(s.charAt(ns))) {      // a lone "<" in the text
                if (!open.isEmpty()) out.append("&lt;");
                i++;
                continue;
            }
            int ne = ns;
            while (ne < n && isNameChar(s.charAt(ne))) ne++;
            String raw = s.substring(ns, ne);
            int close = tagEnd(s, ne);
            String inner = s.substring(ne, close < 0 ? n : close);
            i = close < 0 ? n : s.charAt(close) == '<' ? close : close + 1;
            boolean foreign = inForeign(open) || raw.equalsIgnoreCase("svg") || raw.equalsIgnoreCase("math");
            String name = foreign ? raw : raw.toLowerCase(Locale.ROOT);
            if (name.indexOf(':') > 0 && !prefixes.contains(name.substring(0, name.indexOf(':')))) continue;   // <o:p>, <v:shape>…: drop the tag, keep the text
            if (end) {
                endTag(out, open, name);
                continue;
            }
            boolean selfClosed = inner.trim().endsWith("/");
            if (name.equals("html")) {
                if (sawRoot) continue;
                sawRoot = true;
                Map<String, String> at = attrs(inner, false, prefixes);
                at.put("xmlns", XHTML_NS);
                out.append('<').append("html").append(attrString(at)).append('>');
                open.push(new El("html", false));
                continue;
            }
            if (!sawRoot) {
                sawRoot = true;
                out.append("<html xmlns=\"" + XHTML_NS + "\">");
                open.push(new El("html", false));
                if (!name.equals("head") && !name.equals("body")) {
                    out.append("<head><title></title></head><body>");
                    open.push(new El("body", false));
                }
            }
            if (open.isEmpty()) continue;                              // after </html>: nothing more belongs to the page
            if (!foreign && !open.isEmpty() && open.peek().name.equals("head") && !HEAD.contains(name)) {
                out.append("</head>"); open.pop();
                if (!name.equals("body")) { out.append("<body>"); open.push(new El("body", false)); }
            }
            if (!foreign) impliedEnds(out, open, name);
            Map<String, String> at = attrs(inner, foreign, prefixes);
            out.append('<').append(name).append(attrString(at));
            if (VOID.contains(name) && !foreign) { out.append("/>"); continue; }
            if (selfClosed && (foreign || name.equals("a") || name.equals("span") || name.equals("div") || name.equals("p") || name.equals("script"))) {
                out.append("/>");
                continue;
            }
            out.append('>');
            if (RAW.contains(name) && !foreign) {
                int j = indexOfIgnoreCase(s, "</" + name, i);
                if (j < 0) j = n;
                String body = s.substring(i, j);
                if (name.equals("style")) out.append(text(body));
                else if (!body.trim().isEmpty()) out.append("<![CDATA[").append(body.replace("]]>", "]]]]><![CDATA[>")).append("]]>");
                out.append("</").append(name).append('>');
                int k = s.indexOf('>', j);
                i = k < 0 ? n : k + 1;
                continue;
            }
            open.push(new El(name, foreign));
        }
        while (!open.isEmpty()) out.append("</").append(open.pop().name).append('>');
        if (!sawRoot) out.append("<html xmlns=\"" + XHTML_NS + "\"><head><title></title></head><body></body></html>");
        return ensureHeadBody(out.toString());
    }

    static boolean isNameChar(char c) { return Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == ':' || c == '.'; }

    /**
     * Index of the '>' that ends a tag, skipping quoted attribute values. A quote only opens a value right after
     * "=", the way attrs() reads them: a stray one (<p class="a"">, href=it's) is left alone, or the tag would run
     * on to the next quote on the page and take the words in between with it.
     */
    static int tagEnd(String s, int i) {
        char q = 0, before = 0;
        for (int n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if (q != 0) { if (c == q) q = 0; }
            else if ((c == '"' || c == '\'') && before == '=') q = c;
            else if (c == '>') return i;
            else if (c == '<') return i;          // a new tag starts: this one was never closed
            if (!Character.isWhitespace(c)) before = c;
        }
        return -1;
    }

    static int indexOfIgnoreCase(String s, String what, int from) {
        int n = s.length() - what.length();
        for (int i = Math.max(0, from); i <= n; i++) if (s.regionMatches(true, i, what, 0, what.length())) return i;
        return -1;
    }

    static boolean inForeign(Deque<El> open) { return !open.isEmpty() && open.peek().foreign; }

    static void endTag(StringBuilder out, Deque<El> open, String name) {
        if (VOID.contains(name)) return;
        boolean found = false;
        for (El e : open) {
            if (e.name.equals(name)) { found = true; break; }
            if (!name.equals("p") && SCOPE.contains(e.name) && !e.name.equals(name) && blocksEnd(name, e.name)) break;
        }
        if (!found) return;                       // stray end tag
        if (name.equals("html") || name.equals("body")) return;   // closed at the very end
        while (!open.isEmpty()) {
            El e = open.pop();
            out.append("</").append(e.name).append('>');
            if (e.name.equals(name)) break;
        }
    }

    /** An end tag for an inline element can't reach through a table cell or block container. */
    static boolean blocksEnd(String name, String boundary) {
        return !(name.equals("div") || name.equals("section") || name.equals("table") || name.equals("blockquote") || name.equals("ul") || name.equals("ol") || name.equals("dl") || name.equals("figure") || name.equals("article") || name.equals("aside") || name.equals("nav") || name.equals("body") || name.equals("html"));
    }

    static void impliedEnds(StringBuilder out, Deque<El> open, String name) {
        if (CLOSES_P.contains(name)) closeIfOpen(out, open, "p");
        if (name.equals("li")) closeIfOpen(out, open, "li");
        if (name.equals("dd") || name.equals("dt")) { closeIfOpen(out, open, "dd"); closeIfOpen(out, open, "dt"); }
        if (name.equals("tr")) { closeIfOpen(out, open, "td"); closeIfOpen(out, open, "th"); closeIfOpen(out, open, "tr"); }
        if (name.equals("td") || name.equals("th")) { closeIfOpen(out, open, "td"); closeIfOpen(out, open, "th"); }
        if (name.equals("option")) closeIfOpen(out, open, "option");
        if (name.equals("head")) return;
        if (name.equals("body")) closeIfOpen(out, open, "head");
    }

    /** Closes the named element (and anything open inside it) when it is open within the current scope. */
    static void closeIfOpen(StringBuilder out, Deque<El> open, String name) {
        boolean found = false;
        for (El e : open) {
            if (e.name.equals(name)) { found = true; break; }
            if (SCOPE.contains(e.name) || e.foreign) return;
            if ((name.equals("li") || name.equals("dd") || name.equals("dt")) && !isInline(e.name)) {
                if (!e.name.equals("p")) return;
            }
        }
        if (!found) return;
        while (!open.isEmpty()) {
            El e = open.pop();
            out.append("</").append(e.name).append('>');
            if (e.name.equals(name)) break;
        }
    }

    static final Set<String> INLINE = set("a", "abbr", "b", "bdi", "bdo", "big", "cite", "code", "dfn", "em", "font", "i", "kbd", "mark", "q", "s", "samp", "small", "span", "strike", "strong", "sub", "sup", "tt", "u", "var");
    static boolean isInline(String n) { return INLINE.contains(n); }

    // ---------------- attributes ----------------
    static Map<String, String> attrs(String s, boolean foreign, Set<String> prefixes) {
        Map<String, String> m = new LinkedHashMap<>();
        int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || c == '/') { i++; continue; }
            int a = i;
            while (i < n && !Character.isWhitespace(s.charAt(i)) && s.charAt(i) != '=' && s.charAt(i) != '/' && s.charAt(i) != '>') i++;
            String name = s.substring(a, i);
            // A stray '>' where a name should start (a doubled quote, <p class="a"">, makes the tag run on past
            // its own end): step over it. Without this the loop never moved on and Optimize never finished.
            if (i == a && s.charAt(i) == '>') { i++; continue; }
            while (i < n && Character.isWhitespace(s.charAt(i))) i++;
            String val = null;
            if (i < n && s.charAt(i) == '=') {
                i++;
                while (i < n && Character.isWhitespace(s.charAt(i))) i++;
                if (i < n && (s.charAt(i) == '"' || s.charAt(i) == '\'')) {
                    char q = s.charAt(i);
                    int e = s.indexOf(q, i + 1);
                    if (e < 0) e = n;
                    val = s.substring(i + 1, e);
                    i = Math.min(n, e + 1);
                } else {
                    int b = i;
                    while (i < n && !Character.isWhitespace(s.charAt(i))) i++;
                    val = s.substring(b, i);
                }
            }
            if (name.isEmpty() || !validName(name)) continue;
            if (!foreign) name = name.toLowerCase(Locale.ROOT);
            int colon = name.indexOf(':');
            if (colon > 0) {
                String px = name.substring(0, colon);
                if (!px.equals("xml") && !px.equals("xmlns") && !prefixes.contains(px)) continue;
            }
            if (name.equals("xmlns") && !foreign) continue;          // set on <html> only
            if (m.containsKey(name)) continue;
            m.put(name, val == null ? name : val);
        }
        // Word's style soup: drop mso-* declarations; an emptied style goes
        String st = m.get("style");
        if (st != null && st.toLowerCase(Locale.ROOT).contains("mso-")) {
            String clean = st.replaceAll("(?i)(^|;)\\s*mso-[^;]*", "$1").replaceAll(";\\s*;+", ";").replaceAll("^\\s*;\\s*|\\s*;\\s*$", "").trim();
            if (clean.isEmpty()) m.remove("style"); else m.put("style", clean);
        }
        return m;
    }

    static boolean validName(String n) {
        if (!(Character.isLetter(n.charAt(0)) || n.charAt(0) == '_')) return false;
        for (int i = 1; i < n.length(); i++) if (!isNameChar(n.charAt(i))) return false;
        return n.indexOf(':') == n.lastIndexOf(':');
    }

    static String attrString(Map<String, String> m) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet())
            sb.append(' ').append(e.getKey()).append("=\"").append(text(e.getValue()).replace("\"", "&quot;")).append('"');
        return sb.toString();
    }

    // ---------------- text ----------------
    /** Escapes bare & and <, and turns HTML-only entities into numeric ones. */
    static String text(String t) {
        if (t.indexOf('&') < 0 && t.indexOf('<') < 0 && t.indexOf('>') < 0) return t;
        StringBuilder sb = new StringBuilder(t.length() + 16);
        int n = t.length();
        for (int i = 0; i < n; i++) {
            char c = t.charAt(i);
            if (c == '<') { sb.append("&lt;"); continue; }
            if (c == '>') { sb.append("&gt;"); continue; }
            if (c != '&') { sb.append(c); continue; }
            int semi = t.indexOf(';', i);
            String ent = semi > i + 1 && semi - i <= 12 ? t.substring(i + 1, semi) : null;
            if (ent != null && ent.matches("#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}")) {
                int cp;
                try { cp = ent.charAt(1) == 'x' || ent.charAt(1) == 'X' ? Integer.parseInt(ent.substring(2), 16) : Integer.parseInt(ent.substring(1)); }
                catch (NumberFormatException e) { cp = -1; }
                if (xmlChar(cp)) { sb.append('&').append(ent).append(';'); i = semi; continue; }
                sb.append("&amp;"); continue;
            }
            if (ent != null && (ent.equals("amp") || ent.equals("lt") || ent.equals("gt") || ent.equals("quot") || ent.equals("apos"))) { sb.append('&').append(ent).append(';'); i = semi; continue; }
            Integer cp = ent == null ? null : Xh.ENT.get(ent);
            if (cp != null) { sb.append("&#").append(cp).append(';'); i = semi; continue; }
            sb.append("&amp;");
        }
        return sb.toString();
    }

    static boolean xmlChar(int c) { return c == 9 || c == 10 || c == 13 || (c >= 0x20 && c <= 0xD7FF) || (c >= 0xE000 && c <= 0xFFFD) || (c >= 0x10000 && c <= 0x10FFFF); }

    static Set<String> declaredPrefixes(String s) {
        Set<String> p = new HashSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("xmlns:([A-Za-z_][\\w.-]*)\\s*=\\s*[\"']([^\"']*)[\"']").matcher(s);
        while (m.find()) {
            String uri = m.group(2);
            // Office namespaces are dropped with their tags
            if (uri.contains("schemas-microsoft-com") || uri.contains("schemas.microsoft.com") || uri.contains("schemas.openxmlformats")) continue;
            p.add(m.group(1));
        }
        return p;
    }

    /** Makes sure the page has a head with a title and a body (XHTML needs both). */
    static String ensureHeadBody(String x) {
        if (!x.contains("<head")) x = x.replaceFirst("(<html\\b[^>]*>)", "$1<head><title></title></head>");
        else if (!java.util.regex.Pattern.compile("<title\\b").matcher(x).find()) x = x.replaceFirst("(<head\\b[^>]*>)", "$1<title></title>");
        if (!x.contains("<body")) {
            int h = x.indexOf("</head>");
            int e = x.lastIndexOf("</html>");
            if (h > 0 && e > h) x = x.substring(0, h + 7) + "<body>" + x.substring(h + 7, e) + "</body>" + x.substring(e);
        }
        return x;
    }

    /** The words of a page, read loosely (a bare "<" in the text stays text), without spaces: for checking that repair kept every word. */
    static String words(String html) {
        String b = html.replaceAll("(?is)<head\\b.*?</head\\s*>", " ");
        b = b.replaceAll("(?is)<(script|style|title)\\b.*?</\\1\\s*>", " ");
        b = b.replaceAll("(?s)<!--.*?-->", " ");
        b = b.replaceAll("<!\\[CDATA\\[|\\]\\]>", "");
        b = b.replaceAll("<[!?][^>]*>", " ");
        b = b.replaceAll("</?[A-Za-z][^<>]*(?=<)", " ");          // a tag that never closed
        b = b.replaceAll("</?[A-Za-z][^<>]*>", " ");
        return Xh.unescape(b).replace('\u00A0', ' ').replaceAll("\\s+", "");
    }
}
