package com.ev.folio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.*;

/**
 * Writes edited details and a new cover back into an EPUB, plus the small OPF text helpers the editor and optimizer share.
 * Only what was edited changes; every other byte of the book is copied over.
 * Pure Java so it can be tested off-device.
 */
final class EpubWriter {
    private EpubWriter() {}

    static final class Edit {
        OpfMeta old, now;       // details before and after the edit (null = leave the details alone)
        byte[] cover;           // a JPEG to become the cover (null = leave the cover alone)
    }

    /** Writes edited details and/or a new cover into a copy of the book. */
    static void write(File in, File out, Edit e) throws IOException {
        try (EpubPkg p = new EpubPkg(in)) {
            if (e.now != null) p.opf = OpfMeta.write(p.opf, e.old != null ? e.old : OpfMeta.read(p.opf), e.now);
            if (e.cover != null) swapCover(p, e.cover);
            p.save(out);
        }
    }

    /**
     * Replaces the cover image with the given JPEG: finds it the way reading apps do, converts the file to .jpg,
     * updates every page, stylesheet and manifest reference, fixes the sizes written around it, and makes sure
     * a cover page opens the book.
     */
    static void swapCover(EpubPkg p, byte[] jpeg) throws IOException {
        ImageInfo ni = ImageInfo.of(jpeg);
        EpubPkg.Item old = p.coverItem();
        String path;
        int ow = 0, oh = 0;
        if (old != null && p.exists(old.path)) {
            ImageInfo oi = ImageInfo.of(p.bytes(old.path));
            ow = oi.w; oh = oi.h;
            boolean jpg = (old.type.equals("image/jpeg") || old.type.equals("image/jpg")) && old.path.toLowerCase(Locale.ROOT).matches(".*\\.jpe?g$");
            if (jpg) {
                path = old.path;
                p.putBytes(path, jpeg);
            } else {
                final String from = old.path;
                final String to = p.uniquePath(from.replaceAll("(?i)\\.[a-z0-9]+$", "") + ".jpg");
                path = to;
                p.putBytes(to, jpeg);
                p.remove(from);
                String tag = old.tag.replaceAll("(?i)(\\bhref\\s*=\\s*)(\"[^\"]*\"|'[^']*')", "$1\"" + Matcher.quoteReplacement(Xh.escA(Xh.relative(p.opfDir, to))) + "\"")
                        .replaceAll("(?i)(\\bmedia-type\\s*=\\s*)(\"[^\"]*\"|'[^']*')", "$1\"image/jpeg\"");
                p.opf = p.opf.replace(old.tag, tag);
                EpubOptimizer.remapAll(p, new Xh.Remap() { public String map(String x) { return x.equals(from) ? to : null; } });
            }
            EpubPkg.Item cur = p.item(old.id);
            if (cur != null) EpubOptimizer.markCover(p, cur);
        } else {
            path = p.uniquePath(p.opfDir + "cover.jpg");
            String id = p.uniqueId("cover-image");
            p.putBytes(path, jpeg);
            p.addItem(id, path, "image/jpeg", null);
            EpubOptimizer.markCover(p, p.item(id));
        }
        // the niceties below must never stop the cover itself from being replaced
        String opfBefore = p.opf;
        try { if (ni.w > 0) EpubOptimizer.fixDims(p, path, ow, oh, ni.w, ni.h, true); } catch (Throwable ignored) {}
        try {
            List<EpubOptimizer.Doc> docs = new ArrayList<>();
            if (EpubOptimizer.loadSpine(p, docs, new EpubOptimizer.Report()) == null) EpubOptimizer.ensureCoverPage(p, docs, new EpubOptimizer.Report());
        } catch (Throwable t) { p.opf = opfBefore; }
    }

    // ---------------- metadata helpers ----------------
    static final int F = Pattern.DOTALL | Pattern.CASE_INSENSITIVE;

    /** Replaces the text of the first dc:<tag>, dropping stale sort keys; adds one if there is none. */
    static String setDc(String opf, String dc, String tag, String value) {
        Matcher m = Pattern.compile("<((?:[\\w-]+:)?" + tag + ")\\b([^>]*?)(/>|>(.*?)</\\1\\s*>)", F).matcher(opf);
        if (m.find()) {
            String attrs = m.group(2).replaceAll("(?i)\\s+(?:[\\w-]+:)?file-as\\s*=\\s*(\"[^\"]*\"|'[^']*')", "");
            String id = attr("<x" + attrs + ">", "id");
            String rep = "<" + m.group(1) + attrs + ">" + esc(value) + "</" + m.group(1) + ">";
            opf = opf.substring(0, m.start()) + rep + opf.substring(m.end());
            if (id != null) opf = removeRefinesProp(opf, id, "file-as");
            return opf;
        }
        return insertMeta(opf, dcOpen(opf, dc, tag) + esc(value) + "</" + dc + tag + ">\n");
    }

    static String removeDc(String opf, String tag) {
        Matcher m = Pattern.compile("\\s*<((?:[\\w-]+:)?" + tag + ")\\b([^>]*?)(/>|>(.*?)</\\1\\s*>)", F).matcher(opf);
        if (!m.find()) return opf;
        String id = attr("<x" + m.group(2) + ">", "id");
        opf = opf.substring(0, m.start()) + opf.substring(m.end());
        if (id != null) opf = removeRefines(opf, id);
        return opf;
    }

    static String dcOpen(String opf, String dc, String tag) {
        boolean declared = Pattern.compile("xmlns:" + Pattern.quote(dc.replace(":", "")) + "\\s*=", F).matcher(opf).find() || dc.isEmpty();
        return "<" + dc + tag + (declared ? "" : " xmlns:dc=\"http://purl.org/dc/elements/1.1/\"") + ">";
    }

    static String dcPrefix(String opf) {
        Matcher m = Pattern.compile("xmlns:([\\w-]+)\\s*=\\s*[\"']http://purl\\.org/dc/elements/1\\.1/?[\"']", F).matcher(opf);
        return m.find() ? m.group(1) + ":" : "dc:";
    }

    static boolean isV3(String opf) {
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?package\\b[^>]*\\bversion\\s*=\\s*[\"']\\s*(\\d)", F).matcher(opf);
        return m.find() && m.group(1).compareTo("3") >= 0;
    }

    static String removeMeta(String opf, String attrName, String value) {
        return Pattern.compile("\\s*<(?:[\\w-]+:)?meta\\b[^>]*?\\b" + attrName + "\\s*=\\s*[\"']" + Pattern.quote(value) + "[\"'][^>]*?(?:/>|>.*?</(?:[\\w-]+:)?meta\\s*>)", F)
                .matcher(opf).replaceAll("");
    }

    /** Removes everything that refines #id, and whatever refined those in turn. */
    static String removeRefines(String opf, String id) {
        Pattern pm = Pattern.compile("\\s*<(?:[\\w-]+:)?(?:meta|link)\\b[^>]*?\\brefines\\s*=\\s*[\"']#" + Pattern.quote(id) + "[\"'][^>]*?(?:/>|>[^<]*</(?:[\\w-]+:)?(?:meta|link)\\s*>)", F);
        List<String> inner = new ArrayList<>();
        Matcher m = pm.matcher(opf);
        while (m.find()) {
            String own = Xh.attr(m.group().substring(0, m.group().indexOf('>') + 1), "id");
            if (own != null && !own.equals(id)) inner.add(own);
        }
        opf = pm.matcher(opf).replaceAll("");
        for (String x : inner) opf = removeRefines(opf, x);
        return opf;
    }

    static String removeRefinesProp(String opf, String id, String prop) {
        Matcher m = Pattern.compile("\\s*<(?:[\\w-]+:)?meta\\b[^>]*?(?:/>|>.*?</(?:[\\w-]+:)?meta\\s*>)", F).matcher(opf);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String t = m.group();
            String open = t.substring(0, t.indexOf('>') + 1);
            boolean hit = ("#" + id).equals(attr(open, "refines")) && prop.equals(attr(open, "property"));
            m.appendReplacement(sb, hit ? "" : Matcher.quoteReplacement(t));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Inserts before </metadata>. */
    static String insertMeta(String opf, String xml) {
        Matcher m = Pattern.compile("(\\s*)</(?:[\\w-]+:)?metadata\\s*>", F).matcher(opf);
        if (!m.find()) throw new IllegalStateException("no <metadata> in OPF");
        return opf.substring(0, m.start()) + "\n    " + xml.trim() + opf.substring(m.start());
    }

    static String fmtIndex(float f) {
        if (f <= 0) return null;
        return f == (int) f ? String.valueOf((int) f) : String.valueOf(f);
    }

    static String uniqueId(String opf, String base) {
        String id = base;
        for (int i = 2; Pattern.compile("\\bid\\s*=\\s*[\"']" + Pattern.quote(id) + "[\"']").matcher(opf).find(); i++) id = base + "-" + i;
        return id;
    }

    // ---------------- zip / text helpers ----------------
    static String opfPath(ZipFile z) throws IOException {
        String c = text(z, "META-INF/container.xml");
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?rootfile\\b[^>]*>", F).matcher(c);
        while (m.find()) {
            String p = attr(m.group(), "full-path");
            String t = attr(m.group(), "media-type");
            if (p != null && (t == null || t.contains("oebps"))) return decode(p);
        }
        throw new IOException("no OPF");
    }

    static String text(ZipFile z, String name) throws IOException {
        ZipEntry e = z.getEntry(name);
        if (e == null) throw new IOException("missing " + name);
        byte[] b = bytes(z, e);
        int off = b.length >= 3 && (b[0] & 255) == 0xEF && (b[1] & 255) == 0xBB && (b[2] & 255) == 0xBF ? 3 : 0;
        return new String(b, off, b.length - off, StandardCharsets.UTF_8);
    }

    static byte[] bytes(ZipFile z, ZipEntry e) throws IOException {
        try (InputStream in = z.getInputStream(e)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream(Math.max(1024, (int) Math.min(e.getSize(), 1 << 24)));
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            return o.toByteArray();
        }
    }

    static void stored(ZipOutputStream zo, String name, byte[] data) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setMethod(ZipEntry.STORED);
        e.setSize(data.length);
        e.setCompressedSize(data.length);
        CRC32 crc = new CRC32();
        crc.update(data);
        e.setCrc(crc.getValue());
        zo.putNextEntry(e);
        zo.write(data);
        zo.closeEntry();
    }

    static String attr(String tag, String name) {
        Matcher m = Pattern.compile("[\\s<](?:[\\w-]+:)?" + Pattern.quote(name) + "\\s*=\\s*(\"([^\"]*)\"|'([^']*)')", Pattern.CASE_INSENSITIVE).matcher(tag);
        if (!m.find()) return null;
        String v = m.group(2) != null ? m.group(2) : m.group(3);
        return unesc(v);
    }

    static String dirOf(String p) { int i = p.lastIndexOf('/'); return i < 0 ? "" : p.substring(0, i + 1); }

    static String resolve(String base, String href) {
        href = decode(href);
        if (href.startsWith("/")) { base = ""; href = href.substring(1); }
        Deque<String> parts = new ArrayDeque<>();
        for (String s : (base + href).split("/")) {
            if (s.isEmpty() || s.equals(".")) continue;
            if (s.equals("..")) { if (!parts.isEmpty()) parts.removeLast(); } else parts.addLast(s);
        }
        StringBuilder sb = new StringBuilder();
        for (String s : parts) { if (sb.length() > 0) sb.append('/'); sb.append(s); }
        return sb.toString();
    }

    /** %xx decoding only ('+' stays a plus, as in URLs inside EPUBs). */
    static String decode(String s) {
        if (s.indexOf('%') < 0) return s;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                try { o.write(Integer.parseInt(s.substring(i + 1, i + 3), 16)); i += 2; continue; } catch (Exception ignored) {}
            }
            byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            o.write(b, 0, b.length);
        }
        return new String(o.toByteArray(), StandardCharsets.UTF_8);
    }

    static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }
    static String escA(String s) { return esc(s).replace("\"", "&quot;"); }
    static String unesc(String s) {
        return s.replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }
    static String nz(String s) { return s == null ? "" : s; }
}
