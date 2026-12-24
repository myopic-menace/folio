package com.ev.folio;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A book's editable details, read from and written to an EPUB's OPF text. Pure Java. */
final class OpfMeta {
    String title = "";
    /** {name, sort name}. */
    final List<String[]> authors = new ArrayList<>();
    String series = "";
    float seriesIndex;
    String year = "", isbn = "", publisher = "", language = "", description = "";
    final List<String> subjects = new ArrayList<>();

    static final int F = Xh.F;
    static final String DC = "(?:[\\w-]+:)?";

    OpfMeta copy() {
        OpfMeta m = new OpfMeta();
        m.title = title; m.series = series; m.seriesIndex = seriesIndex; m.year = year; m.isbn = isbn;
        m.publisher = publisher; m.language = language; m.description = description;
        for (String[] a : authors) m.authors.add(new String[]{a[0], a[1]});
        m.subjects.addAll(subjects);
        return m;
    }

    String authorLine() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < authors.size(); i++) {
            if (i > 0) sb.append(i == authors.size() - 1 ? " & " : ", ");
            sb.append(authors.get(i)[0]);
        }
        return sb.toString();
    }

    String authorSort() {
        StringBuilder sb = new StringBuilder();
        for (String[] a : authors) { if (sb.length() > 0) sb.append(" & "); sb.append(a[1] == null || a[1].isEmpty() ? sortName(a[0]) : a[1]); }
        return sb.toString();
    }

    // ---------------- read ----------------
    static OpfMeta read(String opf) {
        OpfMeta m = new OpfMeta();
        String md = metadataBlock(opf);
        Matcher t = el(md, "title");
        if (t.find()) m.title = clean(t.group(4));
        Matcher c = el(md, "creator");
        while (c.find()) {
            String name = clean(c.group(4));
            if (name.isEmpty()) continue;
            String open = "<x" + c.group(2) + ">";
            String id = Xh.attr(open, "id");
            if (!isAuthor(md, open, id)) continue;   // translators, editors, illustrators…
            String sort = Xh.attr(open, "opf:file-as");
            if (sort == null && id != null) sort = refine(md, id, "file-as");
            m.authors.add(new String[]{name, sort == null ? "" : sort.trim()});
        }
        // series: Calibre first, then an EPUB 3 collection of type series
        Matcher s = meta(md, "name", "calibre:series");
        if (s.find()) {
            String v = Xh.attr(openTag(s.group()), "content");
            if (v != null) m.series = v.trim();
            Matcher si = meta(md, "name", "calibre:series_index");
            if (si.find()) m.seriesIndex = num(Xh.attr(openTag(si.group()), "content"));
        } else {
            // an EPUB 3 collection: one marked "series" wins, otherwise the first collection of any kind ("set", unmarked…)
            Matcher b = meta(md, "property", "belongs-to-collection");
            boolean found = false;
            while (b.find()) {
                String id = Xh.attr(openTag(b.group()), "id");
                String type = id == null ? null : refine(md, id, "collection-type");
                boolean marked = type != null && type.equalsIgnoreCase("series");
                String name = clean(inner(b.group()));
                if (name.isEmpty() || (found && !marked)) continue;
                m.series = name;
                m.seriesIndex = id != null ? num(refine(md, id, "group-position")) : 0;
                found = true;
                if (marked) break;
            }
        }
        // year: the publication date if marked, else the first date that isn't a modification stamp
        Matcher d = el(md, "date");
        String first = null;
        while (d.find()) {
            String ev = Xh.attr("<x" + d.group(2) + ">", "opf:event");
            String v = clean(d.group(4));
            Matcher y = Pattern.compile("(\\d{4})").matcher(v);
            if (!y.find()) continue;
            if (ev != null && ev.toLowerCase(Locale.ROOT).contains("publication")) { first = y.group(1); break; }
            if (ev != null && (ev.equalsIgnoreCase("modification") || ev.equalsIgnoreCase("creation") || ev.equalsIgnoreCase("conversion"))) continue;
            if (first == null) first = y.group(1);
        }
        if (first != null) m.year = first;
        Matcher idn = el(md, "identifier");
        while (idn.find()) {
            String isbn = isbnOf("<x" + idn.group(2) + ">", clean(idn.group(4)));
            if (isbn == null) continue;
            boolean ours = String.valueOf(Xh.attr("<x" + idn.group(2) + ">", "id")).startsWith(ISBN_ID);
            if (m.isbn.isEmpty() || ours) m.isbn = isbn;
            if (ours) break;
        }
        Matcher p = el(md, "publisher");
        if (p.find()) m.publisher = clean(p.group(4));
        Matcher l = el(md, "language");
        if (l.find()) m.language = clean(l.group(4));
        Matcher ds = el(md, "description");
        if (ds.find()) m.description = plain(ds.group(4));
        Matcher sj = el(md, "subject");
        while (sj.find()) { String v = clean(sj.group(4)); if (!v.isEmpty() && !m.subjects.contains(v)) m.subjects.add(v); }
        return m;
    }

    static String metadataBlock(String opf) {
        Matcher m = Pattern.compile("<" + DC + "metadata\\b.*?</" + DC + "metadata\\s*>", F).matcher(opf);
        return m.find() ? m.group() : opf;
    }

    /** The id of an ISBN Folio added because the book's own one is its unique id, which must stay: it is the one that counts. */
    static final String ISBN_ID = "folio-isbn";
    /** Stands where new elements go while the old ones (and what refines them, before or after) are taken out. */
    private static final char HERE = '\uE07F';

    /** Matches <dc:tag attrs>text</dc:tag>; group 1 = qualified name, 2 = attrs, 4 = text. */
    static Matcher el(String s, String tag) {
        return Pattern.compile("<(" + DC + tag + ")\\b([^>]*?)(/>|>(.*?)</\\1\\s*>)", F).matcher(s);
    }

    static Matcher meta(String s, String attr, String value) {
        return Pattern.compile("<" + DC + "meta\\b[^>]*?\\b" + attr + "\\s*=\\s*[\"']" + Pattern.quote(value) + "[\"'][^>]*?(?:/>|>.*?</" + DC + "meta\\s*>)", F).matcher(s);
    }

    static String openTag(String element) { int i = element.indexOf('>'); return i < 0 ? element : element.substring(0, i + 1); }
    static String inner(String element) {
        int a = element.indexOf('>'), b = element.lastIndexOf("</");
        return a < 0 || b <= a ? "" : element.substring(a + 1, b);
    }

    /** Text of the <meta refines="#id" property="prop"> for an element, or null. */
    static String refine(String md, String id, String prop) {
        Matcher m = Pattern.compile("<" + DC + "meta\\b[^>]*?(?:/>|>.*?</" + DC + "meta\\s*>)", F).matcher(md);
        while (m.find()) {
            String open = openTag(m.group());
            if (("#" + id).equals(Xh.attr(open, "refines")) && prop.equals(Xh.attr(open, "property"))) return clean(inner(m.group()));
        }
        return null;
    }

    /** A creator counts as an author when it has no role at all or one of its roles is "aut". */
    static boolean isAuthor(String md, String open, String id) {
        String role = Xh.attr(open, "opf:role");
        if (role != null && !role.trim().isEmpty()) return role.trim().equalsIgnoreCase("aut");
        if (id == null) return true;
        boolean any = false;
        Matcher m = Pattern.compile("<" + DC + "meta\\b[^>]*?(?:/>|>.*?</" + DC + "meta\\s*>)", F).matcher(md);
        while (m.find()) {
            String o = openTag(m.group());
            if (!("#" + id).equals(Xh.attr(o, "refines")) || !"role".equals(Xh.attr(o, "property"))) continue;
            any = true;
            if (clean(inner(m.group())).equalsIgnoreCase("aut")) return true;
        }
        return !any;
    }

    static String isbnOf(String open, String text) {
        String scheme = Xh.attr(open, "opf:scheme");
        String t = text.trim();
        String low = t.toLowerCase(Locale.ROOT);
        boolean marked = (scheme != null && scheme.equalsIgnoreCase("isbn")) || low.startsWith("urn:isbn:") || low.startsWith("isbn:") || low.startsWith("isbn ");
        String digits = t.replaceAll("(?i)^(urn:)?isbn[: ]\\s*", "").replaceAll("[\\s-]", "");
        if (marked && digits.matches("[0-9Xx]{10,13}")) return digits.toUpperCase(Locale.ROOT);
        if (digits.matches("97[89]\\d{10}")) return digits;
        return null;
    }

    static String clean(String s) { return s == null ? "" : Xh.unescape(s.replaceAll("(?s)<!\\[CDATA\\[(.*?)\\]\\]>", "$1")).replaceAll("\\s+", " ").trim(); }

    /** Descriptions often hold escaped HTML; show them as plain paragraphs. */
    static String plain(String s) {
        if (s == null) return "";
        String v = Xh.unescape(s.replaceAll("(?s)<!\\[CDATA\\[(.*?)\\]\\]>", "$1"));
        v = v.replaceAll("(?is)</p\\s*>|<br\\s*/?>|</div\\s*>|</li\\s*>", "\n\n").replaceAll("(?s)<[^>]+>", "");
        v = Xh.unescape(v).replace('\u00A0', ' ');
        return v.replaceAll("[ \\t\\r]+", " ").replaceAll(" ?\\n ?", "\n").replaceAll("\\n{3,}", "\n\n").trim();
    }

    /** A place in a series; 0 when it isn't a number (or is "NaN" or endless, which Java would read as one). */
    static float num(String s) {
        try {
            float f = s == null ? 0 : Float.parseFloat(s.trim());
            return Float.isNaN(f) || Float.isInfinite(f) ? 0 : f;
        } catch (Exception e) { return 0; }
    }

    // ---------------- write ----------------
    /** Applies only what differs between old and now, so untouched parts of the OPF keep their exact bytes. */
    static String write(String opf, OpfMeta old, OpfMeta now) {
        String dc = EpubWriter.dcPrefix(opf);
        boolean v3 = EpubWriter.isV3(opf);
        if (!now.title.trim().isEmpty() && !now.title.trim().equals(old.title)) {
            opf = EpubWriter.setDc(opf, dc, "title", now.title.trim());
            opf = EpubWriter.removeMeta(opf, "name", "calibre:title_sort");
        }
        if (!sameAuthors(old.authors, now.authors)) opf = setAuthors(opf, dc, v3, now.authors);
        if (!now.series.trim().equals(old.series) || now.seriesIndex != old.seriesIndex) opf = setSeries(opf, v3, now.series.trim(), now.seriesIndex, old.series);
        if (!now.year.trim().equals(old.year) && now.year.trim().matches("(\\d{4})?")) opf = setYear(opf, dc, now.year.trim());
        if (!now.isbn.trim().equals(old.isbn)) opf = setIsbn(opf, dc, v3, now.isbn.trim());
        if (!now.publisher.trim().equals(old.publisher)) opf = now.publisher.trim().isEmpty() ? EpubWriter.removeDc(opf, "publisher") : EpubWriter.setDc(opf, dc, "publisher", now.publisher.trim());
        if (!now.language.trim().equals(old.language) && !now.language.trim().isEmpty()) opf = EpubWriter.setDc(opf, dc, "language", now.language.trim());
        if (!now.description.trim().equals(old.description)) opf = now.description.trim().isEmpty() ? EpubWriter.removeDc(opf, "description") : EpubWriter.setDc(opf, dc, "description", now.description.trim());
        if (!old.subjects.equals(now.subjects)) opf = setSubjects(opf, dc, now.subjects);
        return opf;
    }

    static boolean sameAuthors(List<String[]> a, List<String[]> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i)[0].equals(b.get(i)[0]) || !nz(a.get(i)[1]).equals(nz(b.get(i)[1]))) return false;
        return true;
    }

    /** Replaces the author creators (other roles such as translators stay) with the given list. */
    static String setAuthors(String opf, String dc, boolean v3, List<String[]> authors) {
        boolean marked = false;
        // remove existing author creators and what refines them
        while (true) {
            String md = opf;
            Matcher c = el(md, "creator");
            boolean removed = false;
            while (c.find()) {
                String open = "<x" + c.group(2) + ">";
                String id = Xh.attr(open, "id");
                if (!isAuthor(md, open, id)) continue;
                int start = c.start();
                // swallow the indentation before the element
                while (start > 0 && (opf.charAt(start - 1) == ' ' || opf.charAt(start - 1) == '\t')) start--;
                if (start > 0 && opf.charAt(start - 1) == '\n') start--;
                opf = opf.substring(0, start) + (marked ? "" : HERE) + opf.substring(c.end());
                marked = true;
                if (id != null) opf = EpubWriter.removeRefines(opf, id);
                removed = true;
                break;
            }
            if (!removed) break;
        }
        StringBuilder add = new StringBuilder();
        int n = 0;
        for (String[] a : authors) {
            String name = a[0].trim();
            if (name.isEmpty()) continue;
            String sort = a[1] == null || a[1].trim().isEmpty() ? sortName(name) : a[1].trim();
            n++;
            if (v3) {
                String id = EpubWriter.uniqueId(opf + add, "creator-" + n);
                add.append("\n    ").append(open(opf, dc, "creator", " id=\"" + id + "\"")).append(Xh.esc(name)).append("</").append(dc).append("creator>");
                add.append("\n    <meta refines=\"#").append(id).append("\" property=\"file-as\">").append(Xh.esc(sort)).append("</meta>");
                add.append("\n    <meta refines=\"#").append(id).append("\" property=\"role\" scheme=\"marc:relators\">aut</meta>");
            } else {
                boolean opfNs = Pattern.compile("xmlns:opf\\s*=", F).matcher(opf).find();
                String attrs = opfNs ? " opf:role=\"aut\" opf:file-as=\"" + Xh.escA(sort) + "\"" : "";
                add.append("\n    ").append(open(opf, dc, "creator", attrs)).append(Xh.esc(name)).append("</").append(dc).append("creator>");
            }
        }
        if (marked) return opf.replace(String.valueOf(HERE), add);
        return add.length() == 0 ? opf : EpubWriter.insertMeta(opf, add.toString().trim());
    }

    static String open(String opf, String dc, String tag, String attrs) {
        String o = EpubWriter.dcOpen(opf, dc, tag);
        return o.substring(0, o.length() - 1) + attrs + ">";
    }

    /** Sets the series as calibre:series (+ EPUB 3 belongs-to-collection); other collections ("sets") are left alone. */
    static String setSeries(String opf, boolean v3, String series, float index) { return setSeries(opf, v3, series, index, series); }

    /** was = the name the book's series was read as; a collection of any kind with that name is the one being replaced. */
    static String setSeries(String opf, boolean v3, String series, float index, String was) {
        opf = EpubWriter.removeMeta(opf, "name", "calibre:series");
        opf = EpubWriter.removeMeta(opf, "name", "calibre:series_index");
        while (true) {
            Matcher b = meta(opf, "property", "belongs-to-collection");
            boolean removed = false;
            while (b.find()) {
                String id = Xh.attr(openTag(b.group()), "id");
                String type = id == null ? null : refine(opf, id, "collection-type");
                boolean sameName = was != null && !was.isEmpty() && clean(inner(b.group())).equalsIgnoreCase(was);
                if (type != null && !type.equalsIgnoreCase("series") && !sameName) continue;
                int start = b.start();
                while (start > 0 && Character.isWhitespace(opf.charAt(start - 1))) start--;
                opf = opf.substring(0, start) + opf.substring(b.end());
                if (id != null) opf = EpubWriter.removeRefines(opf, id);
                removed = true;
                break;
            }
            if (!removed) break;
        }
        if (series.isEmpty()) return opf;
        String idx = EpubWriter.fmtIndex(index);
        StringBuilder add = new StringBuilder();
        add.append("<meta name=\"calibre:series\" content=\"").append(Xh.escA(series)).append("\"/>");
        if (idx != null) add.append("\n    <meta name=\"calibre:series_index\" content=\"").append(idx).append("\"/>");
        if (v3) {
            String id = EpubWriter.uniqueId(opf, "folio-series");
            add.append("\n    <meta property=\"belongs-to-collection\" id=\"").append(id).append("\">").append(Xh.esc(series)).append("</meta>");
            add.append("\n    <meta refines=\"#").append(id).append("\" property=\"collection-type\">series</meta>");
            if (idx != null) add.append("\n    <meta refines=\"#").append(id).append("\" property=\"group-position\">").append(idx).append("</meta>");
        }
        return EpubWriter.insertMeta(opf, add.toString());
    }

    /** Sets the year; "" takes the date out. */
    static String setYear(String opf, String dc, String year) {
        Matcher d = el(opf, "date");
        int[] pick = null;
        String pickTag = null, pickAttrs = null;
        while (d.find()) {
            String ev = Xh.attr("<x" + d.group(2) + ">", "opf:event");
            boolean pub = ev != null && ev.toLowerCase(Locale.ROOT).contains("publication");
            boolean stamp = ev != null && (ev.equalsIgnoreCase("modification") || ev.equalsIgnoreCase("creation") || ev.equalsIgnoreCase("conversion"));
            if (stamp) continue;
            if (pick == null || pub) { pick = new int[]{d.start(), d.end()}; pickTag = d.group(1); pickAttrs = d.group(2); }
            if (pub) break;
        }
        if (year.isEmpty()) {
            if (pick == null) return opf;
            int start = pick[0];
            while (start > 0 && Character.isWhitespace(opf.charAt(start - 1))) start--;
            String id = Xh.attr("<x" + pickAttrs + ">", "id");
            opf = opf.substring(0, start) + opf.substring(pick[1]);
            return id == null ? opf : EpubWriter.removeRefines(opf, id);
        }
        if (pick != null) return opf.substring(0, pick[0]) + "<" + pickTag + pickAttrs + ">" + year + "</" + pickTag + ">" + opf.substring(pick[1]);
        return EpubWriter.insertMeta(opf, EpubWriter.dcOpen(opf, dc, "date") + year + "</" + dc + "date>");
    }

    static String setIsbn(String opf, String dc, boolean v3, String isbn) {
        String uid = null;
        Matcher pk = Pattern.compile("<" + DC + "package\\b[^>]*>", F).matcher(opf);
        if (pk.find()) uid = Xh.attr(pk.group(), "unique-identifier");
        boolean ours = Pattern.compile("\\bid\\s*=\\s*[\"']" + ISBN_ID, F).matcher(opf).find(), uidFirst = false;
        Matcher idn = el(opf, "identifier");
        while (idn.find()) {
            String open = "<x" + idn.group(2) + ">";
            String text = clean(idn.group(4));
            if (isbnOf(open, text) == null) continue;
            String id = Xh.attr(open, "id");
            if (ours && (id == null || !id.startsWith(ISBN_ID))) continue;
            if (id != null && id.equals(uid)) { uidFirst = true; continue; }        // never rewrite the book's unique id; add a separate ISBN instead
            if (uidFirst) break;                               // the unique id is read first, so the new ISBN is marked as the one that counts
            if (isbn.isEmpty()) {
                int start = idn.start();
                while (start > 0 && Character.isWhitespace(opf.charAt(start - 1))) start--;
                return opf.substring(0, start) + opf.substring(idn.end());
            }
            String low = text.toLowerCase(Locale.ROOT);
            String val = low.startsWith("urn:isbn:") ? "urn:isbn:" + isbn : low.startsWith("isbn:") ? "isbn:" + isbn : isbn;
            return opf.substring(0, idn.start()) + "<" + idn.group(1) + idn.group(2) + ">" + val + "</" + idn.group(1) + ">" + opf.substring(idn.end());
        }
        if (isbn.isEmpty()) return opf;
        boolean opfNs = Pattern.compile("xmlns:opf\\s*=", F).matcher(opf).find();
        String mark = uidFirst ? " id=\"" + EpubWriter.uniqueId(opf, ISBN_ID) + "\"" : "";
        String el = !v3 && opfNs ? open(opf, dc, "identifier", mark + " opf:scheme=\"ISBN\"") + isbn : open(opf, dc, "identifier", mark) + "urn:isbn:" + isbn;
        return EpubWriter.insertMeta(opf, el + "</" + dc + "identifier>");
    }

    static String setSubjects(String opf, String dc, List<String> subjects) {
        boolean marked = false;
        while (true) {
            Matcher s = el(opf, "subject");
            if (!s.find()) break;
            String id = Xh.attr("<x" + s.group(2) + ">", "id");
            int start = s.start();
            while (start > 0 && (opf.charAt(start - 1) == ' ' || opf.charAt(start - 1) == '\t')) start--;
            if (start > 0 && opf.charAt(start - 1) == '\n') start--;
            opf = opf.substring(0, start) + (marked ? "" : HERE) + opf.substring(s.end());
            marked = true;
            if (id != null) opf = EpubWriter.removeRefines(opf, id);
        }
        StringBuilder add = new StringBuilder();
        for (String v : subjects) {
            if (v.trim().isEmpty()) continue;
            add.append("\n    ").append(EpubWriter.dcOpen(opf, dc, "subject")).append(Xh.esc(v.trim())).append("</").append(dc).append("subject>");
        }
        if (marked) return opf.replace(String.valueOf(HERE), add);
        return add.length() == 0 ? opf : EpubWriter.insertMeta(opf, add.toString().trim());
    }

    /** What the editor's subjects line means: commas and semicolons separate, but a subject the book has with a comma in it stays whole. */
    static List<String> splitSubjects(String text, List<String> old) {
        List<String> out = new ArrayList<>();
        int i = 0, n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            if (c == ',' || c == ';' || c == '\n' || Character.isWhitespace(c)) { i++; continue; }
            int end = -1;
            for (String s : old) {
                int e = i + s.length();
                if (e > end && text.startsWith(s, i) && (e == n || ",;\n".indexOf(text.charAt(e)) >= 0)) end = e;
            }
            if (end < 0) { end = i; while (end < n && ",;\n".indexOf(text.charAt(end)) < 0) end++; }
            String v = text.substring(i, end).trim();
            if (!out.contains(v)) out.add(v);
            i = end;
        }
        return out;
    }

    /** A sort name to save: "" while the file has none for this author and the name shown is only the one Folio worked out. */
    static String keepSort(List<String[]> inFile, String name, String sort) {
        String auto = sortName(name);
        if (sort.isEmpty() || sort.equals(auto)) for (String[] a : inFile) if (a[0].equals(name) && nz(a[1]).isEmpty()) return "";
        return sort.isEmpty() ? auto : sort;
    }

    // ---------------- names ----------------
    static final Set<String> PARTICLES = new HashSet<>(Arrays.asList("van", "von", "de", "del", "della", "di", "da", "du", "la", "le", "der", "den", "ter", "ten", "bin", "ibn", "al", "st.", "st", "mac", "los", "las", "dos"));
    static final Set<String> SUFFIX = new HashSet<>(Arrays.asList("jr", "jr.", "sr", "sr.", "ii", "iii", "iv", "phd", "ph.d.", "md", "m.d."));

    /** "Ursula K. Le Guin" → "Le Guin, Ursula K."; names already in "Last, First" form or single names are returned as is. */
    static String sortName(String name) {
        String n = name.trim().replaceAll("\\s+", " ");
        if (n.isEmpty() || n.contains(",")) return n;
        String[] w = n.split(" ");
        if (w.length < 2) return n;
        int end = w.length;
        String suffix = "";
        if (SUFFIX.contains(w[end - 1].toLowerCase(Locale.ROOT)) && end > 2) { suffix = " " + w[end - 1]; end--; }
        int last = end - 1;
        while (last > 1 && PARTICLES.contains(w[last - 1].toLowerCase(Locale.ROOT))) last--;
        StringBuilder sur = new StringBuilder(), giv = new StringBuilder();
        for (int i = last; i < end; i++) { if (sur.length() > 0) sur.append(' '); sur.append(w[i]); }
        for (int i = 0; i < last; i++) { if (giv.length() > 0) giv.append(' '); giv.append(w[i]); }
        return sur + ", " + giv + suffix;
    }

    /** "Shelley, Mary" → "Mary Shelley" (only for a single, simple "Last, First"). */
    static String displayName(String name) {
        String n = name.trim().replaceAll("\\s+", " ");
        int c = n.indexOf(',');
        if (c <= 0 || c != n.lastIndexOf(',')) return n;
        String a = n.substring(0, c).trim(), b = n.substring(c + 1).trim();
        if (a.isEmpty() || b.isEmpty() || a.split(" ").length > 3 || b.split(" ").length > 3) return n;
        if (SUFFIX.contains(b.toLowerCase(Locale.ROOT))) return n;
        return b + " " + a;
    }

    static String nz(String s) { return s == null ? "" : s; }
}
