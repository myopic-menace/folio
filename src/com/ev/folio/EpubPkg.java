package com.ev.folio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.*;

/**
 * An EPUB opened for editing. Text files are loaded on demand and only the ones that were changed are rewritten;
 * everything else is copied byte for byte when saving (2.9: without unpacking it). Pure Java.
 *
 * Files are known by the name the book's pages use for them. A zip made on Windows may spell folders with
 * backslashes, and a book may lack its META-INF/container.xml: both are put right when the book is saved.
 */
final class EpubPkg implements Closeable {
    final ZipFile z;
    final File file;
    String opfPath, opfDir, opf;
    final String opfOriginal;
    boolean v3;
    /** Zip entries by the name the book uses for them (backslashes made slashes, no leading slash). */
    private final Map<String, ZipEntry> entries = new LinkedHashMap<>();
    private final Map<String, String> text = new HashMap<>();
    private final Map<String, String> charsets = new HashMap<>();
    private final Set<String> dirty = new LinkedHashSet<>();
    private final Map<String, byte[]> bin = new LinkedHashMap<>();
    /** New pictures kept in files instead of memory once {@link #MEM_BUDGET} is used up (huge comics). */
    private final Map<String, File> spilled = new HashMap<>();
    private long binBytes;
    final Set<String> removed = new LinkedHashSet<>();
    private final List<String> added = new ArrayList<>();
    /** Repairs made while opening: entries whose zip names used backslashes; a missing or wrong container.xml. */
    int fixedNames;
    boolean containerFixed;
    /** Pages that couldn't be repaired: left exactly as they are, apart from links to files that were renamed. */
    final Set<String> frozen = new LinkedHashSet<>();
    private Map<String, String> lower;

    /** Bytes of new pictures kept in memory before the rest go to files (a test lowers it). */
    static long MEM_BUDGET = 48L * 1024 * 1024;
    static final String CONTAINER = "META-INF/container.xml";

    static final class Item {
        String tag, id, href, type, props, path;
        boolean has(String prop) { return (" " + props + " ").contains(" " + prop + " "); }
        boolean xhtml() { return type.equals("application/xhtml+xml") || path.toLowerCase(Locale.ROOT).matches(".*\\.x?html?$"); }
        boolean image() { return type.startsWith("image/"); }
    }

    EpubPkg(File f) throws IOException {
        file = f;
        z = new ZipFile(f);
        try {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = clean(e.getName());
                if (e.isDirectory() || n.isEmpty() || n.endsWith("/") || entries.containsKey(n)) continue;
                if (!n.equals(e.getName())) fixedNames++;
                entries.put(n, e);
            }
            opfPath = findOpf();
            if (opfPath == null) throw new IOException("no OPF");
            opfDir = Xh.dirOf(opfPath);
            opf = Xh.decode(raw(opfPath))[0];
            opfOriginal = opf;
            v3 = EpubWriter.isV3(opf);
        } catch (IOException | RuntimeException ex) {
            try { z.close(); } catch (IOException ignored) {}
            throw ex;
        }
    }

    /** A zip name as the book refers to it: forward slashes, nothing in front. */
    static String clean(String name) {
        String n = name.replace('\\', '/');
        while (n.startsWith("/") || n.startsWith("./")) n = n.substring(n.startsWith("/") ? 1 : 2);
        return n;
    }

    static final Pattern ROOTFILE = Pattern.compile("<(?:[\\w-]+:)?rootfile\\b[^>]*>", Xh.F);

    /** The package file: where container.xml points, or else the one .opf in the book. */
    private String findOpf() {
        String key = findCase(CONTAINER);
        if (key != null && !key.equals(CONTAINER)) containerFixed = true;
        String c = null;
        if (key != null) try { c = Xh.decode(raw(key))[0]; } catch (IOException ignored) {}
        if (c != null) {
            Matcher m = ROOTFILE.matcher(c);
            while (m.find()) {
                String p = EpubWriter.attr(m.group(), "full-path");
                String t = EpubWriter.attr(m.group(), "media-type");
                if (p == null || (t != null && !t.toLowerCase(Locale.ROOT).contains("oebps"))) continue;
                p = clean(EpubWriter.decode(p.trim()));
                if (entries.containsKey(p)) return p;
                String ci = findCase(p);
                if (ci != null) { containerFixed = true; return ci; }
            }
        }
        // no container, or it points nowhere: the package file is the .opf that has a reading order
        String best = null;
        for (String n : entries.keySet()) {
            if (!n.toLowerCase(Locale.ROOT).endsWith(".opf")) continue;
            if (best == null) best = n;
            try { if (Xh.decode(raw(n))[0].contains("itemref")) { best = n; break; } } catch (IOException ignored) {}
        }
        if (best != null) containerFixed = true;
        return best;
    }

    @Override public void close() {
        for (File f : spilled.values()) f.delete();
        spilled.clear();
        try { z.close(); } catch (IOException ignored) {}
    }

    // ---------------- files ----------------
    boolean exists(String path) {
        if (removed.contains(path)) return false;
        return added.contains(path) || entries.containsKey(path);
    }

    /** The name of a file that exists under this name in another case ("Text/Ch1.xhtml" for "text/ch1.xhtml"), or null. */
    String findCase(String path) {
        if (path == null) return null;
        if (lower == null) {
            lower = new HashMap<>();
            for (String n : entries.keySet()) { String k = n.toLowerCase(Locale.ROOT); if (!lower.containsKey(k)) lower.put(k, n); }
        }
        String n = lower.get(path.toLowerCase(Locale.ROOT));
        if (n != null && !removed.contains(n)) return n;
        for (String a : added) if (a.equalsIgnoreCase(path) && !removed.contains(a)) return a;
        return null;
    }

    long size(String path) {
        byte[] b = bin.get(path);
        if (b != null) return b.length;
        File s = spilled.get(path);
        if (s != null) return s.length();
        if (dirty.contains(path) && text.containsKey(path)) return Xh.encode(text.get(path)).length;
        ZipEntry e = entries.get(path);
        return e == null ? 0 : e.getSize();
    }

    private byte[] raw(String path) throws IOException {
        ZipEntry e = entries.get(path);
        if (e == null) throw new FileNotFoundException(path);
        return EpubWriter.bytes(z, e);
    }

    byte[] bytes(String path) throws IOException {
        byte[] b = bin.get(path);
        if (b != null) return b;
        File s = spilled.get(path);
        if (s != null) return readFile(s);
        if (text.containsKey(path) && dirty.contains(path)) return Xh.encode(text.get(path));
        return raw(path);
    }

    /** Text of a file (cached), or null when it isn't there. */
    String read(String path) {
        if (removed.contains(path)) return null;
        String s = text.get(path);
        if (s != null) return s;
        try {
            if (!entries.containsKey(path)) return null;
            String[] d = Xh.decode(raw(path));
            text.put(path, d[0]);
            charsets.put(path, d[1]);
            return d[0];
        } catch (IOException e) { return null; }
    }

    private final Map<String, Object[]> refCache = new HashMap<>();

    /** Every local file this file refers to ({@link Xh#refs}), remembered until its text changes. */
    @SuppressWarnings("unchecked")
    Set<String> refs(String path) {
        String s = read(path);
        if (s == null) return Collections.emptySet();
        Object[] c = refCache.get(path);
        if (c != null && c[0] == s) return (Set<String>) c[1];          // the same String object is the same text
        // a drawing's path data can't hold a link: leaving it out makes a book of big drawings much quicker to read
        String scan = path.toLowerCase(Locale.ROOT).endsWith(".svg") ? Svg.light(s) : s;
        Set<String> r = Collections.unmodifiableSet(Xh.refs(scan, Xh.dirOf(path)));
        refCache.put(path, new Object[]{s, r});
        return r;
    }

    /** The text encoding a file was read in ("UTF-8", "windows-1252"…), or null when it was never read from the zip. */
    String charset(String path) { read(path); return charsets.get(path); }

    void put(String path, String content) {
        String old = read(path);
        if (old != null && old.equals(content) && !added.contains(path)) return;
        text.put(path, content);
        dirty.add(path);
        if (!entries.containsKey(path) && !added.contains(path)) added.add(path);
        removed.remove(path);
    }

    /** Writes a text file again as it is (as UTF-8), for a file that was read in another encoding. */
    void rewrite(String path) {
        if (read(path) != null) dirty.add(path);
    }

    void putBytes(String path, byte[] data) {
        dropBin(path);
        boolean spill = binBytes + data.length > MEM_BUDGET && data.length >= 64 * 1024;
        File t = null;
        if (spill) {
            try {
                t = File.createTempFile("folio-opt-", ".bin", spillDir());
                try (OutputStream o = new FileOutputStream(t)) { o.write(data); }
            } catch (IOException e) {
                if (t != null) t.delete();
                t = null;
            }
        }
        if (t != null) spilled.put(path, t);
        else { bin.put(path, data); binBytes += data.length; }
        if (!entries.containsKey(path) && !added.contains(path)) added.add(path);
        removed.remove(path);
    }

    private void dropBin(String path) {
        byte[] prev = bin.remove(path);
        if (prev != null) binBytes -= prev.length;
        File s = spilled.remove(path);
        if (s != null) s.delete();
    }

    private File spillDir() {
        File d = file.getAbsoluteFile().getParentFile();
        return d != null && d.canWrite() ? d : new File(System.getProperty("java.io.tmpdir"));
    }

    void remove(String path) {
        removed.add(path);
        added.remove(path);
        dirty.remove(path);
        dropBin(path);
    }

    boolean changed() {
        return !dirty.isEmpty() || !bin.isEmpty() || !spilled.isEmpty() || !removed.isEmpty() || !opf.equals(opfOriginal) || fixedNames > 0 || containerFixed;
    }

    boolean modified(String path) { return dirty.contains(path) || bin.containsKey(path) || spilled.containsKey(path); }

    List<String> entryNames() {
        List<String> out = new ArrayList<>();
        for (String n : entries.keySet()) if (!removed.contains(n)) out.add(n);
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
        if (!exists(path) && !entries.containsKey(path) && findCase(path) == null) return path;
        int dot = path.lastIndexOf('.');
        if (dot <= path.lastIndexOf('/')) dot = path.length();
        for (int i = 2; ; i++) {
            String p = path.substring(0, dot) + "-" + i + path.substring(dot);
            if (!exists(p) && !entries.containsKey(p) && findCase(p) == null) return p;
        }
    }

    // ---------------- save ----------------
    static final Pattern PACKED = Pattern.compile("(?i).*\\.(jpe?g|png|gif|webp|woff2?|mp3|m4a|mp4|m4v|ogg|oga|webm|opus|aac|zip)$");

    static String containerXml(String opfPath) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">\n"
                + "  <rootfiles>\n    <rootfile full-path=\"" + Xh.escA(opfPath) + "\" media-type=\"application/oebps-package+xml\"/>\n  </rootfiles>\n</container>\n";
    }

    /**
     * Writes the book: mimetype first and uncompressed, then every file in its old order and new ones last.
     * Files that didn't change are copied in their compressed form; changed text is packed at the highest level;
     * pictures that are already compressed are stored as they are unless packing gains something.
     */
    void save(File out) throws IOException {
        Map<String, ZipIo.Raw> raws = ZipIo.read(file);
        Map<String, String> rawName = new HashMap<>();
        if (raws != null) for (Map.Entry<String, ZipEntry> e : entries.entrySet()) rawName.put(e.getKey(), e.getValue().getName());
        try (ZipIo.Out zo = new ZipIo.Out(out); RandomAccessFile src = raws == null ? null : new RandomAccessFile(file, "r")) {
            long now = System.currentTimeMillis();
            Set<String> done = new HashSet<>();
            zo.stored("mimetype", "application/epub+zip".getBytes(StandardCharsets.US_ASCII), now);
            done.add("mimetype");
            if (containerFixed) {
                zo.deflated(CONTAINER, containerXml(opfPath).getBytes(StandardCharsets.UTF_8), 9, now);
                done.add(CONTAINER);
                for (String n : entries.keySet()) if (n.equalsIgnoreCase(CONTAINER)) done.add(n);
            }
            for (Map.Entry<String, ZipEntry> en : entries.entrySet()) {
                String n = en.getKey();
                if (removed.contains(n) || !done.add(n)) continue;
                boolean packed = PACKED.matcher(n).matches();
                if (n.equals(opfPath)) { zo.deflated(n, Xh.encode(opf), 9, now); continue; }
                if (modified(n)) { zo.deflated(n, bytes(n), packed ? 1 : 9, now); continue; }
                ZipIo.Raw x = raws == null ? null : raws.get(rawName.get(n));
                boolean copy = x != null && (x.method == 8 || (x.method == 0 && packed)) && x.usize == en.getValue().getSize() && ZipIo.locate(src, x);
                long when = en.getValue().getTime();
                if (copy) zo.raw(n, x, src);
                else zo.deflated(n, bytes(n), packed ? 1 : 9, when > 0 ? when : now);
            }
            for (String n : added) {
                if (removed.contains(n) || !done.add(n)) continue;
                zo.deflated(n, bytes(n), PACKED.matcher(n).matches() ? 1 : 9, now);
            }
        }
    }

    static byte[] readFile(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream((int) Math.min(f.length(), Integer.MAX_VALUE - 16));
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            return o.toByteArray();
        }
    }

    static String nz(String s) { return s == null ? "" : s; }
}
