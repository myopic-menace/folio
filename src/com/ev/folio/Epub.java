package com.ev.folio;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;
import java.io.*;
import java.net.URLDecoder;
import java.util.*;
import java.util.zip.*;

/** Small EPUB 2/3 reader: metadata, spine, table of contents, cover. */
public final class Epub implements Closeable {
    public static final class Chapter { public String path; public long size; }
    public static final class Toc { public String title, path, frag; public int depth, spine = -1; }

    public final ZipFile zip;
    public String title = "", author = "", coverPath, opfDir = "";
    public String series;
    public float seriesIndex;
    /** dc:subject tags (genres, Calibre tags, BISAC). */
    public final List<String> subjects = new ArrayList<>();
    public final List<Chapter> spine = new ArrayList<>();
    public final List<Toc> toc = new ArrayList<>();
    public long totalSize;
    final Map<String, String[]> manifest = new LinkedHashMap<>(); // id -> href(abs), type, props
    String ncxId, coverId, epub3Series, epub3SeriesId;
    final Map<String, Float> positions = new HashMap<>();

    public Epub(File f) throws Exception {
        zip = openZip(f);
        boolean ok = false;
        try { read(); ok = true; }
        finally { if (!ok) close(); }
    }

    /** A zip whose file names aren't UTF-8 is refused by Java; read letter for letter it opens, and its other files are fine. */
    static ZipFile openZip(File f) throws IOException {
        try { return new ZipFile(f); }
        catch (ZipException | IllegalArgumentException e) {
            try { return new ZipFile(f, java.nio.charset.StandardCharsets.ISO_8859_1); } catch (ZipException | IllegalArgumentException e2) { throw e; }
        }
    }

    /** The package file: named in container.xml, or, when that is missing or damaged, the one the zip holds. */
    private String opfPath() throws IOException {
        try {
            XmlPullParser p = parser(entry("META-INF/container.xml"));
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                if (p.getEventType() != XmlPullParser.START_TAG || !local(p.getName()).equals("rootfile")) continue;
                String full = attr(p, "full-path");
                if (full != null && !full.isEmpty()) return full.startsWith("/") ? full.substring(1) : full;
            }
        } catch (Exception ignored) {}
        for (Enumeration<? extends ZipEntry> en = zip.entries(); en.hasMoreElements(); ) {
            String n = en.nextElement().getName();
            if (n.toLowerCase(Locale.ROOT).endsWith(".opf")) return n.replace('\\', '/');
        }
        throw new IOException("No OPF");
    }

    private void read() throws Exception {
        String opf = opfPath();
        opfDir = opf.contains("/") ? opf.substring(0, opf.lastIndexOf('/') + 1) : "";
        parseOpf(opf);
        for (Chapter c : spine) totalSize += c.size;
        if (totalSize == 0) totalSize = 1;
        try { parseToc(); } catch (Exception e) { e.printStackTrace(); }
        if (toc.isEmpty()) {
            for (int i = 0; i < spine.size(); i++) {
                Toc t = new Toc();
                t.title = "Section " + (i + 1); t.path = spine.get(i).path; t.spine = i;
                toc.add(t);
            }
        }
    }

    public InputStream entry(String path) throws IOException {
        ZipEntry e = zip.getEntry(path);
        if (e == null) {
            // case-insensitive fallback; some books are sloppy
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry z = en.nextElement();
                // also names written with Windows slashes, or with the % codes of a link still in them
                String n = z.getName().replace('\\', '/');
                if (n.equalsIgnoreCase(path) || n.indexOf('%') >= 0 && resolve("", n).equalsIgnoreCase(path)) { e = z; break; }
            }
        }
        if (e == null) throw new FileNotFoundException(path);
        return zip.getInputStream(e);
    }

    public int spineIndexOf(String path) {
        for (int i = 0; i < spine.size(); i++) if (spine.get(i).path.equals(path)) return i;
        // some books write a link in other capitals than the file it leads to
        for (int i = 0; i < spine.size(); i++) if (spine.get(i).path.equalsIgnoreCase(path)) return i;
        return -1;
    }

    void parseOpf(String opf) throws Exception {
        XmlPullParser p = parser(entry(opf));
        List<String> idrefs = new ArrayList<>();
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            int ev = p.getEventType();
            if (ev != XmlPullParser.START_TAG) continue;
            String n = local(p.getName());
            switch (n) {
                case "title":
                    if (title.isEmpty()) title = clean(collectText(p));
                    break;
                case "creator":
                    if (author.isEmpty()) author = clean(collectText(p));
                    break;
                case "subject":
                case "type": {
                    String v = clean(collectText(p));
                    if (!v.isEmpty() && subjects.size() < 40) subjects.add(v);
                    break;
                }
                case "meta": {
                    String name = attr(p, "name"), prop = attr(p, "property");
                    if ("cover".equals(name)) coverId = attr(p, "content");
                    else if ("calibre:series".equals(name)) { if (series == null) series = clean(attr(p, "content")); }
                    else if ("calibre:series_index".equals(name)) seriesIndex = OpfMeta.num(attr(p, "content"));
                    else if ("belongs-to-collection".equals(prop)) {
                        String id = attr(p, "id");
                        String v = clean(collectText(p));
                        if (!v.isEmpty() && epub3Series == null) { epub3Series = v; epub3SeriesId = id; }
                    } else if ("group-position".equals(prop)) {
                        String ref = attr(p, "refines");
                        String v = clean(collectText(p));
                        if (ref != null) positions.put(ref.replace("#", ""), OpfMeta.num(v));
                    }
                    break;
                }
                case "item": {
                    String id = attr(p, "id"), href = attr(p, "href");
                    if (id != null && href != null)
                        manifest.put(id, new String[]{resolve(opfDir, href), str(attr(p, "media-type")), str(attr(p, "properties"))});
                    break;
                }
                case "spine": ncxId = attr(p, "toc"); break;
                case "itemref": idrefs.add(attr(p, "idref")); break;
            }
        }
        if (series == null && epub3Series != null) {
            series = epub3Series;
            Float pos = epub3SeriesId == null ? null : positions.get(epub3SeriesId);
            if (pos != null) seriesIndex = pos;
        }
        if (series != null && series.isEmpty()) series = null;
        for (String id : idrefs) {
            String[] m = manifest.get(id);
            if (m == null) continue;
            Chapter c = new Chapter();
            c.path = m[0];
            ZipEntry e = zip.getEntry(c.path);
            c.size = e == null ? 1000 : Math.max(200, e.getSize());
            spine.add(c);
        }
        // cover
        for (String[] m : manifest.values()) if (m[2].contains("cover-image")) { coverPath = m[0]; break; }
        if (coverPath == null && coverId != null && manifest.containsKey(coverId)) {
            String[] m = manifest.get(coverId);
            if (m[1].startsWith("image")) coverPath = m[0];
        }
        if (coverPath == null) for (Map.Entry<String, String[]> e : manifest.entrySet()) {
            if (e.getKey().toLowerCase(Locale.ROOT).contains("cover") && e.getValue()[1].startsWith("image")) { coverPath = e.getValue()[0]; break; }
        }
    }

    void parseToc() throws Exception {
        String navPath = null;
        for (String[] m : manifest.values()) if ((" " + m[2] + " ").contains(" nav ")) navPath = m[0];
        if (navPath != null) {
            try { parseNav(navPath); } catch (Exception e) { e.printStackTrace(); toc.clear(); }
        }
        if (toc.isEmpty() && ncxId != null && manifest.containsKey(ncxId)) parseNcx(manifest.get(ncxId)[0]);
        if (toc.isEmpty()) for (String[] m : manifest.values()) if (m[1].contains("ncx")) { parseNcx(m[0]); break; }
        for (Toc t : toc) t.spine = spineIndexOf(t.path);
    }

    void parseNav(String navPath) throws Exception {
        String dir = navPath.contains("/") ? navPath.substring(0, navPath.lastIndexOf('/') + 1) : "";
        XmlPullParser p = parser(entry(navPath));
        boolean inToc = false;
        int olDepth = 0;
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            int ev = p.getEventType();
            if (ev == XmlPullParser.START_TAG) {
                String n = local(p.getName());
                if (n.equals("nav")) {
                    String type = typeAttr(p);
                    if (type.contains("toc")) inToc = true;
                } else if (inToc && n.equals("ol")) olDepth++;
                else if (inToc && n.equals("a")) {
                    String href = attr(p, "href");
                    String text = clean(collectText(p));
                    if (href != null && !text.isEmpty()) add(dir, href, text, Math.max(0, olDepth - 1));
                }
            } else if (ev == XmlPullParser.END_TAG) {
                String n = local(p.getName());
                if (n.equals("nav")) inToc = false;
                else if (inToc && n.equals("ol")) olDepth--;
            }
        }
    }

    void parseNcx(String path) throws Exception {
        String dir = path.contains("/") ? path.substring(0, path.lastIndexOf('/') + 1) : "";
        XmlPullParser p = parser(entry(path));
        int depth = 0;
        String label = null;
        boolean inNavMap = false;
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            int ev = p.getEventType();
            if (ev == XmlPullParser.START_TAG) {
                String n = local(p.getName());
                if (n.equals("navMap")) inNavMap = true;
                else if (!inNavMap) continue;
                else if (n.equals("navPoint")) { depth++; label = null; }
                else if (n.equals("text") && label == null) label = clean(collectText(p));
                else if (n.equals("content")) {
                    String src = attr(p, "src");
                    if (src != null) add(dir, src, label == null ? "Untitled" : label, depth - 1);
                }
            } else if (ev == XmlPullParser.END_TAG) {
                String n = local(p.getName());
                if (n.equals("navPoint")) depth--;
                else if (n.equals("navMap")) inNavMap = false;
            }
        }
    }

    void add(String dir, String href, String title, int depth) {
        Toc t = new Toc();
        int h = href.indexOf('#');
        t.path = resolve(dir, h >= 0 ? href.substring(0, h) : href);
        t.frag = h >= 0 ? href.substring(h + 1) : null;
        t.title = title; t.depth = Math.min(depth, 4);
        toc.add(t);
    }

    static String typeAttr(XmlPullParser p) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            if (local(p.getAttributeName(i)).equals("type")) return p.getAttributeValue(i);
        }
        return "";
    }

    static String collectText(XmlPullParser p) throws Exception {
        StringBuilder sb = new StringBuilder();
        int depth = 1;
        while (depth > 0) {
            int ev = p.next();
            if (ev == XmlPullParser.START_TAG) { depth++; if ("br".equalsIgnoreCase(local(p.getName()))) sb.append(' '); }
            else if (ev == XmlPullParser.END_TAG) depth--;
            else if (ev == XmlPullParser.TEXT) sb.append(p.getText());
            else if (ev == XmlPullParser.END_DOCUMENT) break;
        }
        return sb.toString();
    }

    public static String resolve(String base, String href) {
        try { href = URLDecoder.decode(href.replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) {}
        if (href.startsWith("/")) { base = ""; href = href.substring(1); }
        Deque<String> parts = new ArrayDeque<>();
        for (String s : (base + href).split("/")) {
            if (s.isEmpty() || s.equals(".")) continue;
            if (s.equals("..")) { if (!parts.isEmpty()) parts.removeLast(); }
            else parts.addLast(s);
        }
        StringBuilder sb = new StringBuilder();
        for (String s : parts) { if (sb.length() > 0) sb.append('/'); sb.append(s); }
        return sb.toString();
    }

    static XmlPullParser parser(InputStream in) throws Exception {
        XmlPullParserFactory f = XmlPullParserFactory.newInstance();
        f.setNamespaceAware(false);
        XmlPullParser p = f.newPullParser();
        try { p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true); } catch (Exception ignored) {}
        p.setInput(new ByteArrayInputStream(Store.readAll(in)), null);
        in.close();
        return p;
    }

    static String local(String n) { int i = n.indexOf(':'); return i >= 0 ? n.substring(i + 1) : n; }

    static String attr(XmlPullParser p, String name) {
        for (int i = 0; i < p.getAttributeCount(); i++) if (local(p.getAttributeName(i)).equals(name)) return p.getAttributeValue(i);
        return null;
    }

    static String str(String s) { return s == null ? "" : s; }
    static String clean(String s) { return s == null ? "" : s.replaceAll("\\s+", " ").trim(); }

    @Override public void close() { try { zip.close(); } catch (IOException ignored) {} }
}
