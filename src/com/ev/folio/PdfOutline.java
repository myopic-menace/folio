package com.ev.folio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.Inflater;

/**
 * Reads a PDF's table of contents (the outline / bookmarks tree). Android's PdfRenderer doesn't expose it, so this is a
 * small, read-only PDF object parser: classic xref tables and compressed xref streams, object streams, Flate + PNG
 * predictors, named destinations (Dests dict and name trees), and the page tree for page numbers.
 * Anything unexpected just yields an empty list.
 */
public final class PdfOutline {
    public static final class Item { public String title; public int page = -1, depth; }

    static final class Ref { final int num, gen; Ref(int n, int g) { num = n; gen = g; } }
    static final class Name { final String v; Name(String s) { v = s; } public String toString() { return v; } }
    static final class Str { final byte[] b; Str(byte[] b) { this.b = b; } }
    static final class Stream { final Map<String, Object> dict; final byte[] raw; Stream(Map<String, Object> d, byte[] r) { dict = d; raw = r; } }
    static final class Keyword { final String v; Keyword(String s) { v = s; } }

    final RandomAccessFile f;
    final long len;
    final Map<Integer, long[]> xref = new HashMap<>();
    final Map<Integer, Object> cache = new HashMap<>();
    final Map<Integer, Object[]> objStreams = new HashMap<>();
    Map<String, Object> trailer;

    /** The key of a locked file; null when it isn't locked. */
    private PdfLock lock;
    /** Locked, and the password isn't the right one: nothing in it can be read. */
    boolean shut;
    private final String password;

    PdfOutline(RandomAccessFile f, String password) throws IOException { this.f = f; this.len = f.length(); this.password = password == null ? "" : password; }

    /** The title in the document's properties, or null when there is none or the password is wrong. */
    public static String title(File file, String password) {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            return new PdfOutline(raf, password).infoTitle();
        } catch (Throwable t) {
            return null;
        }
    }

    String infoTitle() throws IOException {
        readXref();
        unlock();
        if (trailer == null || shut) return null;
        root();
        Map<String, Object> info = dict(resolve(trailer.get("Info")));
        Object t = info == null ? null : resolve(info.get("Title"));
        return t instanceof Str ? text(((Str) t).b).replaceAll("[\\x00-\\x20\u00a0]+", " ").trim() : null;
    }

    /** Number of the page object to number of the page, and the places that have a name: filled in by prepare(). */
    final Map<Integer, Integer> pages = new HashMap<>();
    final Map<String, Object> named = new HashMap<>();
    int pageCount;
    private Map<String, Object> root;

    void prepare() throws IOException {
        if (root != null) return;
        readXref();
        unlock();
        if (trailer == null || shut) return;
        root = root();
        if (root == null) return;
        int[] n = {0};
        collectPages(root.get("Pages"), pages, n, 0, new HashSet<Integer>());
        pageCount = n[0];
        Map<String, Object> dests = dict(resolve(root.get("Dests")));
        if (dests != null) named.putAll(dests);
        Map<String, Object> names = dict(resolve(root.get("Names")));
        if (names != null) collectNameTree(resolve(names.get("Dests")), named, 0, new HashSet<Object>());
    }

    List<Item> outline() throws IOException {
        prepare();
        List<Item> out = new ArrayList<>();
        Map<String, Object> outlines = root == null ? null : dict(resolve(root.get("Outlines")));
        if (outlines != null) walk(outlines.get("First"), 0, out, new HashSet<Integer>());
        return out;
    }

    private void unlock() throws IOException {
        if (trailer == null || lock != null || trailer.get("Encrypt") == null) return;
        Map<String, Object> d = dict(resolve(trailer.get("Encrypt")));
        lock = d == null ? null : PdfLock.open(this, d, PdfLock.id(this, trailer.get("ID")), password);
        shut = lock == null;
        cache.clear(); objStreams.clear();      // what was read before had no key
    }

    /** The words in an object of a locked file, made readable. */
    @SuppressWarnings("unchecked")
    private Object open(Object o, int num, int gen, int deep) {
        if (deep > 60) return o;
        if (o instanceof Str) return new Str(lock.string(((Str) o).b, num, gen));
        if (o instanceof List) { List<Object> l = (List<Object>) o; for (int i = 0; i < l.size(); i++) l.set(i, open(l.get(i), num, gen, deep + 1)); }
        if (o instanceof Map) for (Map.Entry<String, Object> e : ((Map<String, Object>) o).entrySet()) e.setValue(open(e.getValue(), num, gen, deep + 1));
        return o;
    }

    /** The document's root. When the table leads somewhere else (letters before %PDF, a table that wasn't kept up), the objects are looked for one by one. */
    Map<String, Object> root() throws IOException {
        Map<String, Object> r = dict(resolve(trailer.get("Root")));
        if (r != null && r.get("Pages") != null) return r;
        Map<String, Object> was = trailer;
        xref.clear(); cache.clear(); objStreams.clear();
        trailer = null;
        scanObjects();
        if (trailer == null) trailer = was;
        return dict(resolve(trailer.get("Root")));
    }

    void walk(Object itemRef, int depth, List<Item> out, Set<Integer> seen) throws IOException {
        while (itemRef != null && out.size() < 5000 && depth < 12) {
            if (itemRef instanceof Ref && !seen.add(((Ref) itemRef).num)) return;
            Map<String, Object> it = dict(resolve(itemRef));
            if (it == null) return;
            Item i = new Item();
            Object t = resolve(it.get("Title"));
            i.title = t instanceof Str ? text(((Str) t).b).trim() : "";
            i.depth = depth;
            Object dest = resolve(it.get("Dest"));
            if (dest == null) {
                Map<String, Object> a = dict(resolve(it.get("A")));
                if (a != null && "GoTo".equals(str(a.get("S")))) dest = resolve(a.get("D"));
            }
            i.page = destPage(dest);
            if (!i.title.isEmpty()) out.add(i);
            Object first = it.get("First");
            if (first != null) walk(first, depth + 1, out, seen);
            itemRef = it.get("Next");
        }
    }

    /** A destination in full, [page how numbers...]; empty when it can't be found. */
    List<?> dest(Object dest) throws IOException {
        for (int hop = 0; hop < 4 && dest != null; hop++) {
            if (dest instanceof Str || dest instanceof Name) {
                String key = dest instanceof Str ? new String(((Str) dest).b, StandardCharsets.ISO_8859_1) : ((Name) dest).v;
                dest = resolve(named.get(key));
                continue;
            }
            if (dest instanceof Map) { dest = resolve(((Map<?, ?>) dest).get("D")); continue; }
            return dest instanceof List ? (List<?>) dest : Collections.emptyList();
        }
        return Collections.emptyList();
    }

    int destPage(Object dest) throws IOException {
        List<?> l = dest(dest);
        Object p = l.isEmpty() ? null : l.get(0);
        if (p instanceof Ref) { Integer idx = pages.get(((Ref) p).num); return idx == null ? -1 : idx; }
        return p instanceof Number ? ((Number) p).intValue() : -1;
    }

    void collectPages(Object node, Map<Integer, Integer> out, int[] counter, int depth, Set<Integer> seen) throws IOException {
        if (depth > 40 || node == null) return;
        if (node instanceof Ref && !seen.add(((Ref) node).num)) return;
        Map<String, Object> d = dict(resolve(node));
        if (d == null) return;
        Object kids = resolve(d.get("Kids"));
        String type = str(d.get("Type"));
        if (kids instanceof List && !"Page".equals(type)) {
            for (Object k : (List<?>) kids) collectPages(k, out, counter, depth + 1, seen);
        } else if (node instanceof Ref) {
            out.put(((Ref) node).num, counter[0]++);
        } else counter[0]++;
    }

    void collectNameTree(Object node, Map<String, Object> out, int depth, Set<Object> seen) throws IOException {
        if (depth > 30 || node == null || out.size() > 200000) return;
        Map<String, Object> d = dict(node);
        if (d == null || !seen.add(d)) return;
        Object names = resolve(d.get("Names"));
        if (names instanceof List) {
            List<?> l = (List<?>) names;
            for (int i = 0; i + 1 < l.size(); i += 2) {
                Object k = resolve(l.get(i));
                if (k instanceof Str) out.put(new String(((Str) k).b, StandardCharsets.ISO_8859_1), l.get(i + 1));
            }
        }
        Object kids = resolve(d.get("Kids"));
        if (kids instanceof List) for (Object k : (List<?>) kids) collectNameTree(resolve(k), out, depth + 1, seen);
    }

    // ------------------------------------------------------------------ xref
    void readXref() throws IOException {
        int tail = (int) Math.min(len, 4096);
        byte[] end = read(len - tail, tail);
        String s = new String(end, StandardCharsets.ISO_8859_1);
        int k = s.lastIndexOf("startxref");
        if (k < 0) { scanObjects(); return; }
        Lex lx = new Lex(end, k + 9, end.length);
        Object o = lx.next();
        long off = o instanceof Number ? ((Number) o).longValue() : -1;
        Set<Long> seen = new HashSet<>();
        try {
            while (off >= 0 && off < len && seen.add(off)) {
                Map<String, Object> t = readXrefSection(off);
                if (t == null) break;
                if (trailer == null) trailer = t;
                Object xs = t.get("XRefStm");
                if (xs instanceof Number) readXrefSection(((Number) xs).longValue());
                Object prev = t.get("Prev");
                off = prev instanceof Number ? ((Number) prev).longValue() : -1;
            }
        } catch (Exception e) {
            // damaged xref: fall back to scanning for "n g obj"
        }
        if (trailer == null || xref.isEmpty()) scanObjects();
    }

    Map<String, Object> readXrefSection(long off) throws IOException {
        byte[] head = read(off, (int) Math.min(len - off, 64));
        String hs = new String(head, StandardCharsets.ISO_8859_1).trim();
        if (hs.startsWith("xref")) return readXrefTable(off);
        // xref stream object
        Object o = parseObjectAt(off, -1);
        if (!(o instanceof Stream)) return null;
        Stream st = (Stream) o;
        byte[] data = decode(st);
        List<?> w = (List<?>) resolve(st.dict.get("W"));
        int w0 = ((Number) w.get(0)).intValue(), w1 = ((Number) w.get(1)).intValue(), w2 = ((Number) w.get(2)).intValue();
        List<?> index = (List<?>) resolve(st.dict.get("Index"));
        if (index == null) index = Arrays.asList(0, ((Number) resolve(st.dict.get("Size"))).intValue());
        int pos = 0, rec = w0 + w1 + w2;
        for (int i = 0; i + 1 < index.size(); i += 2) {
            int start = ((Number) index.get(i)).intValue(), count = ((Number) index.get(i + 1)).intValue();
            for (int n = 0; n < count && pos + rec <= data.length; n++, pos += rec) {
                long type = w0 == 0 ? 1 : field(data, pos, w0);
                long a = field(data, pos + w0, w1), b = field(data, pos + w0 + w1, w2);
                int num = start + n;
                if (!xref.containsKey(num) && (type == 1 || type == 2)) xref.put(num, new long[]{type, a, b});
            }
        }
        return st.dict;
    }

    static long field(byte[] d, int p, int w) {
        long v = 0;
        for (int i = 0; i < w; i++) v = (v << 8) | (d[p + i] & 0xff);
        return v;
    }

    Map<String, Object> readXrefTable(long off) throws IOException {
        int size = (int) Math.min(len - off, 8 * 1024 * 1024);
        byte[] b = read(off, size);
        Lex lx = new Lex(b, 4, b.length);
        while (true) {
            lx.skipWs();
            if (lx.peekWord("trailer")) { lx.p += 7; Object t = lx.next(); return dict(t); }
            Object s0 = lx.next(), c0 = lx.next();
            if (!(s0 instanceof Number) || !(c0 instanceof Number)) return null;
            int start = ((Number) s0).intValue(), count = ((Number) c0).intValue();
            for (int i = 0; i < count; i++) {
                lx.skipWs();
                if (lx.p + 18 > b.length) return null;
                String e = new String(b, lx.p, 18, StandardCharsets.ISO_8859_1);
                lx.p += 18;
                long o = Long.parseLong(e.substring(0, 10).trim());
                char kind = e.charAt(17);
                int num = start + i;
                if (kind == 'n' && !xref.containsKey(num)) xref.put(num, new long[]{1, o, 0});
                else if (!xref.containsKey(num)) xref.put(num, new long[]{0, 0, 0});
            }
        }
    }

    /** Last resort for broken files: find every "n g obj" and the last trailer. */
    void scanObjects() throws IOException {
        if (len > 64L * 1024 * 1024) return;
        byte[] all = read(0, (int) len);
        String s = new String(all, StandardCharsets.ISO_8859_1);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,9})\\s+(\\d+)\\s+obj\\b").matcher(s);
        while (m.find()) {
            int start = m.start();
            if (start > 0 && Character.isDigit(s.charAt(start - 1))) continue;
            xref.put(Integer.parseInt(m.group(1)), new long[]{1, start, 0});
        }
        int t = s.lastIndexOf("trailer");
        if (t >= 0) trailer = dict(new Lex(all, t + 7, all.length).next());
        if (trailer == null || trailer.get("Root") == null) {
            // newer files have no trailer, and keep many objects packed inside others
            for (Integer num : new ArrayList<>(xref.keySet())) {
                Object o = resolve(new Ref(num, 0));
                if (!(o instanceof Stream)) continue;
                if ("XRef".equals(str(((Stream) o).dict.get("Type"))) && ((Stream) o).dict.containsKey("Root")) { trailer = ((Stream) o).dict; continue; }
                if (!"ObjStm".equals(str(((Stream) o).dict.get("Type")))) continue;
                try {
                    fromObjStream(num, 0, -1);
                    Object[] parsed = objStreams.get(num);
                    int[] nums = parsed == null ? new int[0] : (int[]) parsed[1];
                    for (int i = 0; i < nums.length; i++) if (!xref.containsKey(nums[i])) xref.put(nums[i], new long[]{2, num, i});
                } catch (Exception ignored) {}
            }
            cache.clear();
        }
        if (trailer == null || trailer.get("Root") == null) {
            // the catalog is whatever object has /Type /Catalog
            for (Integer num : new ArrayList<>(xref.keySet())) {
                Map<String, Object> d = dict(resolve(new Ref(num, 0)));
                if (d != null && "Catalog".equals(str(d.get("Type")))) { trailer = new HashMap<>(); trailer.put("Root", new Ref(num, 0)); break; }
            }
        }
    }

    // ------------------------------------------------------------------ objects
    Object resolve(Object o) throws IOException {
        for (int i = 0; i < 16 && o instanceof Ref; i++) o = load(((Ref) o).num);
        return o;
    }

    Object load(int num) throws IOException {
        if (cache.containsKey(num)) return cache.get(num);
        cache.put(num, null);   // cycle guard
        long[] e = xref.get(num);
        Object v = null;
        if (e != null) {
            try {
                if (e[0] == 1) v = parseObjectAt(e[1], num);
                else if (e[0] == 2) v = fromObjStream((int) e[1], (int) e[2], num);
            } catch (Exception ex) { v = null; }
        }
        cache.put(num, v);
        return v;
    }

    Object fromObjStream(int stmNum, int index, int num) throws IOException {
        Object[] parsed = objStreams.get(stmNum);
        if (parsed == null) {
            Object s = load(stmNum);
            if (!(s instanceof Stream)) return null;
            Stream st = (Stream) s;
            byte[] data = decode(st);
            int n = ((Number) resolve(st.dict.get("N"))).intValue();
            int first = ((Number) resolve(st.dict.get("First"))).intValue();
            Lex hdr = new Lex(data, 0, first);
            int[] nums = new int[n], offs = new int[n];
            for (int i = 0; i < n; i++) {
                nums[i] = ((Number) hdr.nextRaw()).intValue();
                offs[i] = ((Number) hdr.nextRaw()).intValue();
            }
            parsed = new Object[]{data, nums, offs, first};
            objStreams.put(stmNum, parsed);
        }
        byte[] data = (byte[]) parsed[0];
        int[] nums = (int[]) parsed[1], offs = (int[]) parsed[2];
        int first = (Integer) parsed[3];
        int i = index < nums.length && nums[index] == num ? index : -1;
        if (i < 0) for (int k = 0; k < nums.length; k++) if (nums[k] == num) { i = k; break; }
        if (i < 0) return null;
        return new Lex(data, first + offs[i], data.length).next();
    }

    /** num: the object that should be there, or -1 for any. */
    Object parseObjectAt(long off, int num) throws IOException {
        // most objects are short; the page list or the names of a big document can run to megabytes
        for (int window = 256 * 1024; ; window *= 8) {
            Lex lx = new Lex(read(off, (int) Math.min(len - off, window)), 0, (int) Math.min(len - off, window));
            Object o = parseObject(lx, off, num);
            if (lx.p < lx.end - 8 || window >= len - off || window > 16 * 1024 * 1024) return o;
        }
    }

    private Object parseObject(Lex lx, long off, int num) throws IOException {
        byte[] b = lx.b;
        Object n = lx.nextRaw(), g = lx.nextRaw();      // "n g"
        if (num >= 0 && !(n instanceof Long && (Long) n == num)) return null;
        Object kw = lx.nextRaw();               // obj
        if (!(kw instanceof Keyword) || !"obj".equals(((Keyword) kw).v)) return null;
        Object o = lx.next();
        boolean keyed = lock != null && n instanceof Long && g instanceof Long;
        int own = keyed ? (int) (long) (Long) n : 0, gen = keyed ? (int) (long) (Long) g : 0;
        if (keyed) o = open(o, own, gen, 0);
        lx.skipWs();
        if (o instanceof Map && lx.peekWord("stream")) {
            lx.p += 6;
            if (lx.p < b.length && b[lx.p] == '\r') lx.p++;
            if (lx.p < b.length && b[lx.p] == '\n') lx.p++;
            @SuppressWarnings("unchecked") Map<String, Object> d = (Map<String, Object>) o;
            Object l = resolve(d.get("Length"));
            int length = l instanceof Number ? ((Number) l).intValue() : -1;
            long dataStart = off + lx.p;
            if (length < 0 || dataStart + length > len) {
                // find "endstream"
                String rest = new String(b, lx.p, b.length - lx.p, StandardCharsets.ISO_8859_1);
                int e = rest.indexOf("endstream");
                length = e < 0 ? b.length - lx.p : e;
            }
            byte[] raw = read(dataStart, length);
            if (keyed && !"XRef".equals(str(d.get("Type")))) raw = lock.stream(raw, own, gen);
            return new Stream(d, raw);
        }
        return o;
    }

    byte[] read(long off, int n) throws IOException {
        n = (int) Math.max(0, Math.min(n, len - off));
        byte[] b = new byte[n];
        f.seek(off);
        f.readFully(b);
        return b;
    }

    // ------------------------------------------------------------------ stream filters
    byte[] decode(Stream st) throws IOException {
        Object filter = resolve(st.dict.get("Filter"));
        Object parms = resolve(st.dict.get("DecodeParms"));
        List<Object> filters = new ArrayList<>(), ps = new ArrayList<>();
        if (filter instanceof List) filters.addAll((List<?>) filter); else if (filter != null) filters.add(filter);
        if (parms instanceof List) ps.addAll((List<?>) parms); else ps.add(parms);
        byte[] d = st.raw;
        for (int i = 0; i < filters.size(); i++) {
            String fn = str(filters.get(i));
            if ("FlateDecode".equals(fn) || "Fl".equals(fn)) {
                d = inflate(d);
                Map<String, Object> p = dict(resolve(i < ps.size() ? ps.get(i) : null));
                if (p != null) d = unpredict(d, p);
            } else if (fn != null) throw new IOException("unsupported filter " + fn);
        }
        return d;
    }

    static byte[] inflate(byte[] in) {
        Inflater inf = new Inflater();
        inf.setInput(in);
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length * 3);
        byte[] buf = new byte[16384];
        try {
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) { if (inf.needsInput() || inf.needsDictionary()) break; }
                out.write(buf, 0, n);
            }
        } catch (Exception ignored) {
        } finally { inf.end(); }
        return out.toByteArray();
    }

    byte[] unpredict(byte[] d, Map<String, Object> p) throws IOException {
        Object pr = resolve(p.get("Predictor"));
        int pred = pr instanceof Number ? ((Number) pr).intValue() : 1;
        if (pred < 10) return d;
        Object co = resolve(p.get("Columns"));
        int cols = co instanceof Number ? ((Number) co).intValue() : 1;
        Object cl = resolve(p.get("Colors"));
        Object bp = resolve(p.get("BitsPerComponent"));
        int bpp = Math.max(1, ((cl instanceof Number ? ((Number) cl).intValue() : 1) * (bp instanceof Number ? ((Number) bp).intValue() : 8) + 7) / 8);
        int row = (cols * (cl instanceof Number ? ((Number) cl).intValue() : 1) * (bp instanceof Number ? ((Number) bp).intValue() : 8) + 7) / 8;
        ByteArrayOutputStream out = new ByteArrayOutputStream(d.length);
        byte[] prev = new byte[row], cur = new byte[row];
        for (int pos = 0; pos + 1 + row <= d.length; pos += 1 + row) {
            int type = d[pos] & 0xff;
            System.arraycopy(d, pos + 1, cur, 0, row);
            for (int i = 0; i < row; i++) {
                int a = i >= bpp ? cur[i - bpp] & 0xff : 0, b = prev[i] & 0xff, c = i >= bpp ? prev[i - bpp] & 0xff : 0;
                int x = cur[i] & 0xff;
                switch (type) {
                    case 1: x += a; break;
                    case 2: x += b; break;
                    case 3: x += (a + b) / 2; break;
                    case 4: { int pp = a + b - c, pa = Math.abs(pp - a), pb = Math.abs(pp - b), pc = Math.abs(pp - c);
                        x += pa <= pb && pa <= pc ? a : pb <= pc ? b : c; break; }
                }
                cur[i] = (byte) x;
            }
            out.write(cur, 0, row);
            byte[] t = prev; prev = cur; cur = t;
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------ helpers
    @SuppressWarnings("unchecked")
    static Map<String, Object> dict(Object o) {
        if (o instanceof Map) return (Map<String, Object>) o;
        if (o instanceof Stream) return ((Stream) o).dict;
        return null;
    }

    static String str(Object o) { return o instanceof Name ? ((Name) o).v : null; }

    /** PDF text string: UTF-16BE with BOM, UTF-8 with BOM, else PDFDocEncoding. */
    static String text(byte[] b) {
        if (b.length >= 2 && (b[0] & 0xff) == 0xFE && (b[1] & 0xff) == 0xFF) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE);
        if (b.length >= 3 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB && (b[2] & 0xff) == 0xBF) return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(b.length);
        for (byte x : b) {
            int c = x & 0xff;
            sb.append(c >= 0x80 && c <= 0x9F ? PDFDOC.charAt(c - 0x80) : (char) c);
        }
        return sb.toString();
    }

    static final String PDFDOC = "•†‡…—–ƒ⁄‹›−‰„“”‘"
            + "’‚™ﬁﬂŁŒŠŸŽıłœšž�";

    /** Tokenizer / object parser over a byte window. */
    static final class Lex {
        final byte[] b;
        int p;
        final int end;
        Lex(byte[] b, int p, int end) { this.b = b; this.p = p; this.end = Math.min(end, b.length); }

        boolean ws(int c) { return c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32; }
        boolean delim(int c) { return c == '(' || c == ')' || c == '<' || c == '>' || c == '[' || c == ']' || c == '{' || c == '}' || c == '/' || c == '%'; }

        void skipWs() {
            while (p < end) {
                int c = b[p] & 0xff;
                if (ws(c)) p++;
                else if (c == '%') { while (p < end && b[p] != '\n' && b[p] != '\r') p++; }
                else break;
            }
        }

        boolean peekWord(String w) {
            if (p + w.length() > end) return false;
            for (int i = 0; i < w.length(); i++) if (b[p + i] != w.charAt(i)) return false;
            return true;
        }

        /** Next object, turning "n g R" into a Ref. */
        Object next() {
            Object o = nextRaw();
            if (o instanceof Long) {
                int save = p;
                skipWs();
                // only a digit can go on to a Ref: reading a list twice at each of its levels would never end in a damaged file
                Object g = p < end && b[p] >= '0' && b[p] <= '9' ? nextRaw() : null;
                if (g instanceof Long) {
                    int save2 = p;
                    skipWs();
                    Object r = p < end && b[p] == 'R' ? nextRaw() : null;
                    if (r instanceof Keyword && "R".equals(((Keyword) r).v)) return new Ref((int) (long) (Long) o, (int) (long) (Long) g);
                    p = save2;
                }
                p = save;
            }
            return o;
        }

        Object nextRaw() {
            skipWs();
            if (p >= end) return null;
            int c = b[p] & 0xff;
            if (c == '<' && p + 1 < end && b[p + 1] == '<') {
                p += 2;
                Map<String, Object> d = new LinkedHashMap<>();
                while (true) {
                    skipWs();
                    if (p >= end) return d;
                    if (b[p] == '>' && p + 1 < end && b[p + 1] == '>') { p += 2; return d; }
                    Object k = nextRaw();
                    if (!(k instanceof Name)) { if (k == null) return d; continue; }
                    Object v = next();
                    d.put(((Name) k).v, v);
                }
            }
            if (c == '[') {
                p++;
                List<Object> l = new ArrayList<>();
                while (true) {
                    skipWs();
                    if (p >= end) return l;
                    if (b[p] == ']') { p++; return l; }
                    Object v = next();
                    if (v == null && p >= end) return l;
                    l.add(v);
                }
            }
            if (c == '(') return literal();
            if (c == '<') return hex();
            if (c == '/') {
                p++;
                StringBuilder sb = new StringBuilder();
                while (p < end && !ws(b[p] & 0xff) && !delim(b[p] & 0xff)) {
                    if (b[p] == '#' && p + 2 < end) {
                        try { sb.append((char) Integer.parseInt(new String(b, p + 1, 2, StandardCharsets.ISO_8859_1), 16)); p += 3; continue; }
                        catch (NumberFormatException ignored) {}
                    }
                    sb.append((char) (b[p++] & 0xff));
                }
                return new Name(sb.toString());
            }
            if (c == ']' || c == '>' || c == ')' || c == '}' || c == '{') { p++; return nextRaw(); }
            int s = p;
            while (p < end && !ws(b[p] & 0xff) && !delim(b[p] & 0xff)) p++;
            String tok = new String(b, s, p - s, StandardCharsets.ISO_8859_1);
            if (tok.isEmpty()) { p++; return null; }
            char f0 = tok.charAt(0);
            if (Character.isDigit(f0) || f0 == '-' || f0 == '+' || f0 == '.') {
                try {
                    if (tok.indexOf('.') >= 0) return Double.parseDouble(tok);
                    return Long.parseLong(tok);
                } catch (NumberFormatException e) { return 0L; }
            }
            if (tok.equals("true")) return Boolean.TRUE;
            if (tok.equals("false")) return Boolean.FALSE;
            if (tok.equals("null")) return null;
            return new Keyword(tok);
        }

        Str literal() {
            p++;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int depth = 1;
            while (p < end) {
                int c = b[p++] & 0xff;
                if (c == '\\' && p < end) {
                    int e = b[p++] & 0xff;
                    switch (e) {
                        case 'n': out.write('\n'); break;
                        case 'r': out.write('\r'); break;
                        case 't': out.write('\t'); break;
                        case 'b': out.write('\b'); break;
                        case 'f': out.write('\f'); break;
                        case '\r': if (p < end && b[p] == '\n') p++; break;
                        case '\n': break;
                        default:
                            if (e >= '0' && e <= '7') {
                                int v = e - '0';
                                for (int k = 0; k < 2 && p < end && b[p] >= '0' && b[p] <= '7'; k++) v = v * 8 + (b[p++] - '0');
                                out.write(v & 0xff);
                            } else out.write(e);
                    }
                    continue;
                }
                if (c == '(') depth++;
                else if (c == ')' && --depth == 0) break;
                out.write(c);
            }
            return new Str(out.toByteArray());
        }

        Str hex() {
            p++;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int hi = -1;
            while (p < end) {
                int c = b[p++] & 0xff;
                if (c == '>') break;
                int v = Character.digit(c, 16);
                if (v < 0) continue;
                if (hi < 0) hi = v; else { out.write(hi * 16 + v); hi = -1; }
            }
            if (hi >= 0) out.write(hi * 16);
            return new Str(out.toByteArray());
        }
    }
}
