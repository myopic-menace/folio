package com.ev.folio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.*;

/**
 * An EPUB opened for editing. Text files are loaded on demand and only the ones that were changed are rewritten;
 * everything else is copied byte for byte when saving. Pure Java.
 */
final class EpubPkg implements Closeable {
    final ZipFile z;
    final File file;
    String opfPath, opfDir, opf;
    final String opfOriginal;
    boolean v3;
    private final Map<String, String> text = new HashMap<>();
    private final Set<String> dirty = new LinkedHashSet<>();
    private final Map<String, byte[]> bin = new LinkedHashMap<>();
    final Set<String> removed = new LinkedHashSet<>();
    private final List<String> added = new ArrayList<>();

    static final class Item {
        String tag, id, href, type, props, path;
        boolean has(String prop) { return (" " + props + " ").contains(" " + prop + " "); }
        boolean xhtml() { return type.equals("application/xhtml+xml") || path.toLowerCase(Locale.ROOT).matches(".*\\.x?html?$"); }
        boolean image() { return type.startsWith("image/"); }
    }

    EpubPkg(File f) throws IOException {
        file = f;
        z = new ZipFile(f);
        opfPath = EpubWriter.opfPath(z);
        if (z.getEntry(opfPath) == null) throw new IOException("no OPF");
        opfDir = Xh.dirOf(opfPath);
        opf = Xh.decode(raw(opfPath))[0];
        opfOriginal = opf;
        v3 = EpubWriter.isV3(opf);
    }

    @Override public void close() { try { z.close(); } catch (IOException ignored) {} }

    // ---------------- files ----------------
    boolean exists(String path) {
        if (removed.contains(path)) return false;
        return added.contains(path) || z.getEntry(path) != null;
    }

    long size(String path) {
        byte[] b = bin.get(path);
        if (b != null) return b.length;
        ZipEntry e = z.getEntry(path);
        return e == null ? 0 : e.getSize();
    }

    private byte[] raw(String path) throws IOException {
        ZipEntry e = z.getEntry(path);
        if (e == null) throw new FileNotFoundException(path);
        return EpubWriter.bytes(z, e);
    }

    byte[] bytes(String path) throws IOException {
        byte[] b = bin.get(path);
        if (b != null) return b;
        if (text.containsKey(path) && dirty.contains(path)) return Xh.encode(text.get(path));
        return raw(path);
    }

    /** Text of a file (cached), or null when it isn't there. */
    String read(String path) {
        if (removed.contains(path)) return null;
        String s = text.get(path);
        if (s != null) return s;
        try {
            if (z.getEntry(path) == null) return null;
            s = Xh.decode(raw(path))[0];
            text.put(path, s);
            return s;
        } catch (IOException e) { return null; }
    }

    void put(String path, String content) {
        String old = read(path);
        if (old != null && old.equals(content) && !added.contains(path)) return;
        text.put(path, content);
        dirty.add(path);
        if (z.getEntry(path) == null && !added.contains(path)) added.add(path);
        removed.remove(path);
    }

    void putBytes(String path, byte[] data) {
        bin.put(path, data);
        if (z.getEntry(path) == null && !added.contains(path)) added.add(path);
        removed.remove(path);
    }

    void remove(String path) {
        removed.add(path);
        added.remove(path);
        dirty.remove(path);
        bin.remove(path);
    }

    boolean changed() { return !dirty.isEmpty() || !bin.isEmpty() || !removed.isEmpty() || !opf.equals(opfOriginal); }

    List<String> entryNames() {
        List<String> out = new ArrayList<>();
        Enumeration<? extends ZipEntry> en = z.entries();
        while (en.hasMoreElements()) { ZipEntry e = en.nextElement(); if (!e.isDirectory() && !removed.contains(e.getName())) out.add(e.getName()); }
        for (String a : added) if (!out.contains(a)) out.add(a);
        return out;
    }

    // ---------------- OPF model (always parsed from the current text) ----------------
    private String itemsOf;             // the OPF text itemsRead was read from
    private List<Item> itemsRead;

    /** The manifest. Read again only when the OPF text has changed: it is asked for hundreds of times a book. */
    List<Item> items() {
        if (itemsRead == null || itemsOf != opf) {      // the same String object is the same text
            String now = opf;
            itemsRead = readItems();
            itemsOf = now;
        }
        return new ArrayList<>(itemsRead);              // callers get their own list; an Item is never changed once read
    }

    private List<Item> readItems() {
        List<Item> out = new ArrayList<>();
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?item\\b[^>]*>", Xh.F).matcher(manifestBlock());
        while (m.find()) {
            Item it = new Item();
            it.tag = m.group();
            it.id = Xh.attr(it.tag, "id"); it.href = Xh.attr(it.tag, "href");
            it.type = nz(Xh.attr(it.tag, "media-type")).trim().toLowerCase(Locale.ROOT); it.props = nz(Xh.attr(it.tag, "properties"));
            if (it.id == null || it.href == null) continue;
            it.path = EpubWriter.resolve(opfDir, it.href);
            out.add(it);
        }
        return out;
    }

    String manifestBlock() {
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?manifest\\b.*?</(?:[\\w-]+:)?manifest\\s*>", Xh.F).matcher(opf);
        return m.find() ? m.group() : "";
    }

    String spineBlock() {
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?spine\\b.*?</(?:[\\w-]+:)?spine\\s*>", Xh.F).matcher(opf);
        return m.find() ? m.group() : "";
    }

    Item item(String id) { for (Item it : items()) if (it.id.equals(id)) return it; return null; }
    Item itemAt(String path) { for (Item it : items()) if (it.path.equals(path)) return it; return null; }

    /** {idref, linear ("yes"/"no")} in reading order. */
    List<String[]> spine() {
        List<String[]> out = new ArrayList<>();
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?itemref\\b[^>]*>", Xh.F).matcher(spineBlock());
        while (m.find()) {
            String id = Xh.attr(m.group(), "idref");
            if (id == null) continue;
            String lin = Xh.attr(m.group(), "linear");
            out.add(new String[]{id, lin == null ? "yes" : lin});
        }
        return out;
    }

    Item navItem() { for (Item it : items()) if (it.has("nav")) return it; return null; }

    Item ncxItem() {
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?spine\\b[^>]*>", Xh.F).matcher(opf);
        if (m.find()) { String id = Xh.attr(m.group(), "toc"); if (id != null) { Item it = item(id); if (it != null) return it; } }
        for (Item it : items()) if (it.type.equals("application/x-dtbncx+xml")) return it;
        return null;
    }

    Item coverItem() {
        List<Item> items = items();
        for (Item it : items) if (it.has("cover-image")) return it;
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?meta\\b[^>]*\\bname\\s*=\\s*[\"']cover[\"'][^>]*>", Xh.F).matcher(opf);
        if (m.find()) {
            String id = Xh.attr(m.group(), "content");
            for (Item it : items) if (it.id.equals(id) && it.image()) return it;
        }
        for (Item it : items) if (it.id.toLowerCase(Locale.ROOT).contains("cover") && it.image()) return it;
        return null;
    }

    void removeItem(String id) {
        opf = Pattern.compile("[ \\t]*<(?:[\\w-]+:)?item\\b(?=[^>]*\\bid\\s*=\\s*[\"']" + Pattern.quote(id) + "[\"'])[^>]*?(?:/>|>\\s*</(?:[\\w-]+:)?item\\s*>)[ \\t]*\\r?\\n?", Xh.F).matcher(opf).replaceFirst("");
        opf = Pattern.compile("[ \\t]*<(?:[\\w-]+:)?itemref\\b(?=[^>]*\\bidref\\s*=\\s*[\"']" + Pattern.quote(id) + "[\"'])[^>]*?(?:/>|>\\s*</(?:[\\w-]+:)?itemref\\s*>)[ \\t]*\\r?\\n?", Xh.F).matcher(opf).replaceAll("");
    }

    void addItem(String id, String path, String type, String props) {
        String tag = "<item id=\"" + id + "\" href=\"" + Xh.escA(Xh.relative(opfDir, path)) + "\" media-type=\"" + type + "\"" + (props == null || props.isEmpty() ? "" : " properties=\"" + props + "\"") + "/>";
        Matcher mm = Pattern.compile("([ \\t]*)</(?:[\\w-]+:)?manifest\\s*>", Xh.F).matcher(opf);
        if (!mm.find()) throw new IllegalStateException("no <manifest> in OPF");
        opf = opf.substring(0, mm.start()) + indent() + tag + "\n" + opf.substring(mm.start());
    }

    void addSpineFirst(String id) {
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?spine\\b[^>]*>", Xh.F).matcher(opf);
        if (!m.find()) throw new IllegalStateException("no <spine> in OPF");
        opf = opf.substring(0, m.end()) + "\n" + indent() + "<itemref idref=\"" + id + "\"/>" + opf.substring(m.end());
    }

    /** Moves an existing itemref to the front of the spine. */
    void moveSpineFirst(String id) {
        Matcher m = Pattern.compile("[ \\t]*<(?:[\\w-]+:)?itemref\\b(?=[^>]*\\bidref\\s*=\\s*[\"']" + Pattern.quote(id) + "[\"'])[^>]*?(?:/>|>\\s*</(?:[\\w-]+:)?itemref\\s*>)[ \\t]*\\r?\\n?", Xh.F).matcher(opf);
        if (m.find()) opf = opf.substring(0, m.start()) + opf.substring(m.end());
        addSpineFirst(id);
    }

    String indent() {
        Matcher m = Pattern.compile("\\n([ \\t]+)<(?:[\\w-]+:)?item\\b").matcher(opf);
        return m.find() ? m.group(1) : "    ";
    }

    String uniqueId(String base) { return EpubWriter.uniqueId(opf, base); }

    String uniquePath(String path) {
        if (!exists(path) && z.getEntry(path) == null) return path;
        int dot = path.lastIndexOf('.');
        for (int i = 2; ; i++) {
            String p = path.substring(0, dot) + "-" + i + path.substring(dot);
            if (!exists(p) && z.getEntry(p) == null) return p;
        }
    }

    // ---------------- save ----------------
    void save(File out) throws IOException {
        try (ZipOutputStream zo = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
            zo.setLevel(9);                     // smallest file; costs a little time once, nothing when reading
            Set<String> done = new HashSet<>();
            byte[] mt = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
            EpubWriter.stored(zo, "mimetype", mt);
            done.add("mimetype");
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                String n = ze.getName();
                if (ze.isDirectory() || removed.contains(n) || !done.add(n)) continue;
                boolean mod = n.equals(opfPath) || dirty.contains(n) || bin.containsKey(n);
                byte[] data = n.equals(opfPath) ? Xh.encode(opf) : bytes(n);
                ZipEntry o = new ZipEntry(n);
                if (!mod && ze.getTime() > 0) o.setTime(ze.getTime());
                zo.putNextEntry(o);
                zo.write(data);
                zo.closeEntry();
            }
            for (String n : added) {
                if (removed.contains(n) || !done.add(n)) continue;
                zo.putNextEntry(new ZipEntry(n));
                zo.write(bytes(n));
                zo.closeEntry();
            }
        }
    }

    static String nz(String s) { return s == null ? "" : s; }
}
