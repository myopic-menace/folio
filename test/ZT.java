package com.ev.folio;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageOutputStream;
/**
 * Optimize 2.9: text encodings, JPEG quality, PNG data and lossless packing, drawings, zip repairs and copies,
 * package repairs, the safe steps for books it used to turn away, Kobo markers, Calibre jackets, progress and stop.
 * Run: S=../src/com/ev/folio; javac -d /tmp/zt $S/*.java ... (see README) && java -cp /tmp/zt com.ev.folio.ZT
 */
public class ZT { static int bad = 0;
  static void ok(boolean c, String what) { if (!c) { bad++; System.out.println("FAIL " + what); } else System.out.println("ok   " + what); }
  static final OT.Img IMG = new OT.Img();

  public static void main(String[] a) throws Exception {
    encodings();
    jpegQuality();
    pngs();
    drawings();
    books();
    System.out.println(bad == 0 ? "optimizer 2.9 tests: all ok" : bad + " FAILED");
    if (bad > 0) System.exit(1);
  }

  // =====================================================================================
  static void dec(String what, byte[] b, String text, String cs) {
    String[] d = Xh.decode(b);
    ok(d[0].equals(text) && (cs == null || d[1].equals(cs)), what + " (" + d[1] + ")" + (d[0].equals(text) ? "" : ": " + d[0]));
  }

  static void encodings() throws Exception {
    String fr = "<?xml version=\"1.0\"?><html><body><p>Caf\u00e9 \u201cquoted\u201d \u2014 na\u00efve \u2026</p></body></html>";
    dec("UTF-8 stays UTF-8", fr.getBytes(StandardCharsets.UTF_8), fr, "UTF-8");
    dec("plain ASCII", "<p>plain</p>".getBytes(StandardCharsets.US_ASCII), "<p>plain</p>", "US-ASCII");
    dec("Windows-1252 with nothing declared is read as Windows-1252", fr.getBytes("windows-1252"), fr, "windows-1252");
    String l1 = fr.replace("<?xml version=\"1.0\"?>", "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>");
    dec("says Latin-1 but is UTF-8: read as UTF-8", l1.getBytes(StandardCharsets.UTF_8), l1, "UTF-8");
    dec("says Latin-1, has Windows quotes: read as Windows-1252", l1.getBytes("windows-1252"), l1, "windows-1252");
    byte[] bom = fr.getBytes(StandardCharsets.UTF_16LE), withBom = new byte[bom.length + 2];
    withBom[0] = (byte) 0xFF; withBom[1] = (byte) 0xFE; System.arraycopy(bom, 0, withBom, 2, bom.length);
    dec("UTF-16 with a byte-order mark", withBom, fr, "UTF-16LE");
    dec("UTF-16 without one", fr.getBytes(StandardCharsets.UTF_16BE), fr, "UTF-16BE");
    ByteArrayOutputStream mixed = new ByteArrayOutputStream();
    mixed.write("<p>Caf\u00e9 ".getBytes(StandardCharsets.UTF_8)); mixed.write("\u201cpasted\u201d</p>".getBytes("windows-1252"));
    dec("UTF-8 with pasted Windows-1252 quotes: both read right", mixed.toByteArray(), "<p>Caf\u00e9 \u201cpasted\u201d</p>", "windows-1252");
    String ru = "<p>\u041f\u0440\u0438\u0432\u0435\u0442, \u043a\u0430\u043a \u0434\u0435\u043b\u0430? \u0412\u0441\u0451 \u0445\u043e\u0440\u043e\u0448\u043e.</p>";
    ok(Xh.decode(ru.getBytes("windows-1251"))[1].equals(Xh.UNKNOWN), "Russian in Windows-1251 with nothing declared can't be told: left alone");
    String ruDecl = "<?xml version='1.0' encoding='windows-1251'?>" + ru;
    dec("Russian in Windows-1251, declared", ruDecl.getBytes("windows-1251"), ruDecl, "windows-1251");
    String ruMeta = "<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=windows-1251\"/></head><body>" + ru + "</body></html>";
    dec("meta charset is used when the bytes aren't UTF-8", ruMeta.getBytes("windows-1251"), ruMeta, "windows-1251");
    String metaWrong = ruMeta.replace("windows-1251", "iso-8859-1");
    dec("meta charset is ignored when the bytes are UTF-8", metaWrong.getBytes(StandardCharsets.UTF_8), metaWrong, "UTF-8");
    String enc = new String(Xh.encode("<?xml version=\"1.0\" encoding=\"windows-1252\"?><html><head><meta charset=\"iso-8859-1\"/></head><body><p>charset=latin1</p></body></html>"), StandardCharsets.UTF_8);
    ok(enc.contains("encoding=\"utf-8\"") && enc.contains("<meta charset=\"utf-8\"/>") && enc.contains("<p>charset=latin1</p>"), "written as UTF-8 and saying so (the text itself untouched): " + enc);
    ok(new String(Xh.encode("@charset \"iso-8859-1\";\np { }"), StandardCharsets.UTF_8).startsWith("@charset \"utf-8\";"), "a stylesheet's @charset says utf-8");
  }

  // =====================================================================================
  static byte[] jpeg(BufferedImage im, int q) throws IOException {
    ByteArrayOutputStream bo = new ByteArrayOutputStream();
    ImageWriter wr = ImageIO.getImageWritersByFormatName("jpeg").next();
    ImageWriteParam pa = wr.getDefaultWriteParam(); pa.setCompressionMode(ImageWriteParam.MODE_EXPLICIT); pa.setCompressionQuality(q / 100f);
    wr.setOutput(new MemoryCacheImageOutputStream(bo)); wr.write(null, new IIOImage(im, null, null), pa); wr.dispose();
    return bo.toByteArray();
  }

  static BufferedImage photo(int w, int h, long seed) {
    BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    Random r = new Random(seed);
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
      int v = (x * 255 / w + r.nextInt(40)) & 255, g = (y * 255 / h + r.nextInt(40)) & 255;
      im.setRGB(x, y, (v << 16) | (g << 8) | ((v + g) / 2));
    }
    return im;
  }

  static void jpegQuality() throws Exception {
    BufferedImage im = photo(64, 64, 1);
    StringBuilder got = new StringBuilder();
    boolean all = true;
    for (int q : new int[]{30, 50, 75, 85, 90, 95}) {
      int e = EpubTune.jpegQuality(jpeg(im, q));
      got.append(q).append("→").append(e).append(' ');
      if (Math.abs(e - q) > 2) all = false;
    }
    ok(all, "JPEG quality read back within 2: " + got);
    ok(EpubTune.jpegQuality(new byte[]{1, 2, 3}) == 100, "not a JPEG: assume the best quality");
  }

  // =====================================================================================
  static byte[] png(BufferedImage im) throws IOException { ByteArrayOutputStream bo = new ByteArrayOutputStream(); ImageIO.write(im, "png", bo); return bo.toByteArray(); }

  static byte[] withChunk(byte[] png, String type, byte[] data) {
    ByteArrayOutputStream o = new ByteArrayOutputStream();
    o.write(png, 0, 33);                        // signature and IHDR
    Png.chunk(o, Png.type(type), data);
    o.write(png, 33, png.length - 33);
    return o.toByteArray();
  }

  static boolean samePixels(byte[] x, byte[] y) {
    int[] a = new int[2], b = new int[2];
    int[] p = IMG.pixels(x, a), q = IMG.pixels(y, b);
    if (p == null || q == null || a[0] != b[0] || a[1] != b[1]) return false;
    for (int i = 0; i < p.length; i++) {
      int u = p[i] >>> 24 == 0 ? 0 : p[i], v = q[i] >>> 24 == 0 ? 0 : q[i];
      if (u != v) return false;
    }
    return true;
  }

  static int colourType(byte[] png) { return png[25] & 255; }
  static int depth(byte[] png) { return png[24] & 255; }

  static void pngs() throws Exception {
    // data that isn't the picture
    byte[] small = png(photo(40, 30, 2));
    byte[] text = withChunk(small, "tEXt", "Comment\0made with a camera".getBytes(StandardCharsets.ISO_8859_1));
    byte[] st = Png.strip(text);
    ok(st != null && st.length == small.length && samePixels(st, small), "text chunk dropped, picture kept");
    ok(Png.strip(st) == null, "nothing more to drop the second time");
    byte[] anim = withChunk(small, "acTL", new byte[8]);
    ok(Png.animated(anim) && !Png.animated(small) && Png.pack(anim, IMG) == null, "an animated PNG is never re-packed");
    ok(Png.pack(withChunk(small, "iCCP", new byte[20]), IMG) == null, "a PNG with a colour profile is never re-packed");

    // every format the packer writes decodes to the same pixels
    Random r = new Random(3);
    int w = 37, h = 23;
    int[][] sets = {{0xFF000000, 0xFFFFFFFF}, {0xFF000000, 0xFF555555, 0xFFAAAAAA, 0xFFFFFFFF}, null, null};
    boolean all = true;
    StringBuilder which = new StringBuilder();
    for (int depthP : new int[]{1, 2, 4, 8}) {
      int k = depthP == 8 ? 200 : 1 << depthP;
      int[] px = new int[w * h];
      for (int i = 0; i < px.length; i++) { int c = r.nextInt(k); px[i] = i % 7 == 0 ? (c * 997) & 0x7FFFFFFF : 0xFF000000 | (c * 0x10101 * 3 + c * 7) & 0xFFFFFF; if (px[i] >>> 24 == 0) px[i] = 0; }
      Png.IntIndex pal = new Png.IntIndex();
      for (int c : px) pal.add(c);
      if (pal.size() > 256) continue;
      byte[] out = Png.palette(px, w, h, pal, false, (byte) 0);
      if (!samePixelsAs(out, px, w, h)) { all = false; which.append("palette ").append(depthP).append(' '); }
    }
    for (int gd : new int[]{1, 2, 4, 8}) {
      int step = gd == 1 ? 255 : gd == 2 ? 85 : gd == 4 ? 17 : 1, levels = 255 / step + 1;
      int[] px = new int[w * h];
      for (int i = 0; i < px.length; i++) { int v = r.nextInt(levels) * step; px[i] = 0xFF000000 | v * 0x10101; }
      if (Png.greyDepth(px, px.length) != gd) { all = false; which.append("greyDepth ").append(gd).append(' '); }
      byte[] out = Png.plain(px, w, h, 0, gd, false, (byte) 0);
      if (!samePixelsAs(out, px, w, h)) { all = false; which.append("grey ").append(gd).append(' '); }
    }
    for (int ct : new int[]{4, 2, 6}) {
      int[] px = new int[w * h];
      for (int i = 0; i < px.length; i++) {
        int v = r.nextInt(256), al = ct == 2 ? 255 : r.nextInt(256);
        px[i] = ct == 4 ? (al << 24) | v * 0x10101 : (al << 24) | r.nextInt(0x1000000);
        if (px[i] >>> 24 == 0) px[i] = 0;
      }
      byte[] out = Png.plain(px, w, h, ct, 8, ct == 6, (byte) 0);
      if (!samePixelsAs(out, px, w, h)) { all = false; which.append("type ").append(ct).append(' '); }
    }
    ok(all, "palette (1, 2, 4, 8 bits), grey (1, 2, 4, 8 bits), grey+alpha, RGB and RGBA decode to the same pixels " + which);

    // real gains: few colours stored as RGB, grey stored as RGB, see-through pixels full of colour noise
    BufferedImage three = new BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB);
    int[] cols = {0xC03030, 0x3060C0, 0xF0F0E0};
    for (int y = 0; y < 300; y++) for (int x = 0; x < 400; x++) three.setRGB(x, y, cols[(x / 3 + y / 5 + r.nextInt(2)) % 3]);
    byte[] t3 = png(three), p3 = Png.pack(t3, IMG);
    ok(p3 != null && colourType(p3) == 3 && depth(p3) == 2 && samePixels(p3, t3) && p3.length < t3.length, "three colours: a 2-bit palette, same pixels (" + t3.length + " → " + (p3 == null ? "-" : "" + p3.length) + ")");
    BufferedImage grey = new BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB);
    for (int y = 0; y < 300; y++) for (int x = 0; x < 300; x++) { int v = Math.min(255, (x + y) * 255 / 600 + r.nextInt(9)); grey.setRGB(x, y, v * 0x10101); }
    byte[] tg = png(grey), pg = Png.pack(tg, IMG);
    ok(pg != null && (colourType(pg) == 0 || colourType(pg) == 3) && samePixels(pg, tg), "grey stored as colour: grey, same pixels (" + tg.length + " → " + (pg == null ? "-" : "" + pg.length) + ")");
    BufferedImage see = new BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB);
    for (int y = 0; y < 200; y++) for (int x = 0; x < 300; x++) see.setRGB(x, y, x < 150 ? r.nextInt(0x1000000) : (r.nextInt(2) == 0 ? 0xFF202020 : 0x80202020));
    byte[] ts = png(see), ps = Png.pack(ts, IMG);
    ok(ps != null && samePixels(ps, ts) && ps.length * 4 < ts.length, "invisible colour noise goes, the visible pixels stay (" + ts.length + " → " + (ps == null ? "-" : "" + ps.length) + ")");
    ok(p3 != null && Png.pack(p3, IMG) == null && Png.strip(p3) == null, "a packed PNG isn't packed again");
    BufferedImage noise = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
    for (int y = 0; y < 200; y++) for (int x = 0; x < 200; x++) noise.setRGB(x, y, r.nextInt(0x1000000));
    ok(Png.pack(png(noise), IMG) == null, "a picture that can't get 5% smaller is left as it is");
  }

  static boolean samePixelsAs(byte[] png, int[] px, int w, int h) {
    int[] wh = new int[2];
    int[] got = IMG.pixels(png, wh);
    if (got == null || wh[0] != w || wh[1] != h) return false;
    for (int i = 0; i < px.length; i++) { int u = got[i] >>> 24 == 0 ? 0 : got[i]; if (u != px[i]) return false; }
    return true;
  }

  // =====================================================================================
  static void drawings() throws Exception {
    String d = "M 10.500 20.000 L 30 40 L 50.25 -60.5 l 0.5 0.25 l -0.5 -0.25 Z m 1 1 c 0.1 0.2 0.3 0.4 0.5 0.6 c 1 1 1 1 1 1 z";
    String m = Svg.path(d);
    ok("M10.5 20L30 40 50.25-60.5l.5.25-.5-.25Zm1 1c.1.2.3.4.5.6 1 1 1 1 1 1z".equals(m), "path data in the fewest characters: " + m);
    ok(Svg.path("M0 0 A 5 5 0 0 1 10 10") == null, "arcs are left alone");
    ok(Svg.path("L 1 2") == null && Svg.path("M 1 2 L 3") == null && Svg.path("M 1 2 x 3") == null, "broken path data is left alone");
    String e = Svg.path("M 1e-5 2E3 L .5 .5 L -0.0 +3");
    ok(e != null && Svg.sameDrawing("M 1e-5 2E3 L .5 .5 L -0.0 +3", e), "exponents, signs and bare dots: " + e);
    ok("10 20.5 30-40.25".equals(Svg.points("10.0,20.50 30,-40.250")), "point lists too: " + Svg.points("10.0,20.50 30,-40.250"));
    // made-up paths: always the same drawing, or left alone
    Random r = new Random(29);
    String cmds = "MmLlHhVvCcSsQqTtZz";
    int tried = 0, shortened = 0;
    String first = "";
    for (; tried < 20000 && first.isEmpty(); tried++) {
      StringBuilder sb = new StringBuilder("M" + num(r) + " " + num(r));
      int n = 1 + r.nextInt(8);
      for (int i = 0; i < n; i++) {
        char c = cmds.charAt(r.nextInt(cmds.length()));
        sb.append(r.nextBoolean() ? " " : "").append(c);
        int k = Svg.arity(c) * (1 + r.nextInt(2));
        for (int j = 0; j < k; j++) sb.append(r.nextBoolean() ? " " : ",").append(num(r));
      }
      String in = sb.toString(), out = Svg.path(in);
      if (out == null) continue;
      shortened++;
      if (!Svg.sameDrawing(in, out)) first = in + " → " + out;
    }
    ok(first.isEmpty() && shortened > tried / 2, "made-up paths draw the same after shortening (" + shortened + " of " + tried + ") " + first);

    String svg = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!-- Generator: Adobe Illustrator 27.0.0 -->\n"
        + "<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" xmlns:sodipodi=\"http://sodipodi.sourceforge.net/DTD/sodipodi-0.dtd\" xmlns:inkscape=\"http://www.inkscape.org/namespaces/inkscape\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" inkscape:version=\"1.3\" viewBox=\"0 0 100 100\">\n"
        + "  <sodipodi:namedview id=\"nv\" pagecolor=\"#ffffff\"><inkscape:grid type=\"xygrid\"/></sodipodi:namedview>\n"
        + "  <metadata><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"><dc:title>x</dc:title></rdf:RDF></metadata>\n"
        + "  <defs><path id=\"a\" d=\"M 0.000 0.000 L 10.000 10.000 L 20.000 0.000 Z\"/></defs>\n"
        + "  <g inkscape:label=\"Layer 1\" inkscape:groupmode=\"layer\">\n    <use xlink:href=\"#a\"/>\n    <polygon points=\"1.0,2.0 3.0,4.0 5.0,6.0\"/>\n  </g>\n</svg>\n";
    StringBuilder big = new StringBuilder(svg);
    for (int i = 0; i < 40; i++) big.insert(big.indexOf("</g>"), "    <path d=\"M " + i + ".500 1.000 L 2.250 3.000 L 4.000 5.500 L 6.000 7.000 Z\" sodipodi:nodetypes=\"cccc\"/>\n");
    String t = Svg.tidy(big.toString());
    ok(t != null && Xh.wellFormed(t) == null && !t.contains("sodipodi") && !t.contains("inkscape") && !t.contains("<!--") && !t.contains("metadata") && !t.contains("xmlns:dc")
        && t.contains("xmlns:xlink") && t.contains("xlink:href=\"#a\"") && t.contains("d=\"M0 0L10 10 20 0Z\"") && t.contains("points=\"1 2 3 4 5 6\""),
        "editor data, comments and unused namespaces go; links and every point stay: " + t);
    String withText = "<svg xmlns=\"http://www.w3.org/2000/svg\"><!-- a comment that is long enough to matter for the size of this small file --><text x=\"1\" y=\"2\">A <tspan>B</tspan> C</text>\n  <path d=\"M 1.000 2.000 L 3.000 4.000\"/></svg>";
    String tt = Svg.tidy(withText);
    ok(tt != null && tt.contains("A <tspan>B</tspan> C") && tt.contains("</text>\n  <path"), "text keeps its spaces (no squeezing between tags)");
    ok(Svg.tidy("<svg xmlns=\"http://www.w3.org/2000/svg\"><path d=\"M0 0L1 1\"/></svg>") == null, "nothing to gain: left alone");
    String cdata = "<svg xmlns=\"http://www.w3.org/2000/svg\"><style><![CDATA[ /* <!-- not a comment --> */ ]]></style><!-- keep --><path d=\"M 1.000 2.000 L 3.000 4.000 L 5.000 6.000\"/></svg>";
    String tc = Svg.tidy(cdata);
    ok(tc != null && tc.contains("<!-- not a comment -->") && tc.contains("<!-- keep -->"), "with CDATA in the file, comments are left in");
  }

  static String num(Random r) {
    switch (r.nextInt(6)) {
      case 0: return String.valueOf(r.nextInt(100));
      case 1: return "-" + r.nextInt(100) + "." + r.nextInt(1000);
      case 2: return "0." + String.format("%03d", r.nextInt(1000));
      case 3: return "." + r.nextInt(100) + "0";
      case 4: return "-0." + r.nextInt(10);
      default: return r.nextInt(10) + "e" + (r.nextBoolean() ? "-" : "") + r.nextInt(3);
    }
  }

  // =====================================================================================
  static final String NCX_NS = "http://www.daisy.org/z3986/2005/ncx/";

  /** A zip with these entries in this order: name, then text (String) or bytes; "mimetype" is stored unless named "mimetype~". */
  static File zip(File f, Object... e) throws IOException {
    try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
      for (int i = 0; i < e.length; i += 2) {
        String n = (String) e[i];
        byte[] b = e[i + 1] instanceof String ? ((String) e[i + 1]).getBytes(StandardCharsets.UTF_8) : (byte[]) e[i + 1];
        ZipEntry ze = new ZipEntry(n.equals("mimetype~") ? "mimetype" : n);
        if (n.equals("mimetype")) { ze.setMethod(ZipEntry.STORED); ze.setSize(b.length); ze.setCompressedSize(b.length); CRC32 c = new CRC32(); c.update(b); ze.setCrc(c.getValue()); }
        z.putNextEntry(ze); z.write(b); z.closeEntry();
      }
    }
    return f;
  }

  static String container(String opf) { return "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"" + opf + "\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>"; }

  static String opf(String manifest, String spine, String extraMeta) {
    return "<?xml version=\"1.0\" encoding=\"utf-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>Test Book</dc:title><dc:creator>Ann Writer</dc:creator><dc:identifier id=\"id\">urn:x:1</dc:identifier><dc:language>en</dc:language><meta property=\"dcterms:modified\">2026-01-01T00:00:00Z</meta>" + extraMeta + "</metadata>"
        + "<manifest>" + manifest + "</manifest><spine toc=\"ncx\">" + spine + "</spine></package>";
  }

  static String page(String title, String body) {
    return "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>" + title + "</title></head><body><section><h1>" + title + "</h1>" + body + "</section></body></html>";
  }

  static String words(int n, String w) { StringBuilder sb = new StringBuilder(); for (int i = 0; i < n; i++) sb.append("<p>").append(w).append(' ').append(i).append(" and some more words to read here.</p>"); return sb.toString(); }

  static String ncx(String... targets) {
    StringBuilder sb = new StringBuilder("<?xml version=\"1.0\"?><ncx xmlns=\"" + NCX_NS + "\" version=\"2005-1\"><head><meta name=\"dtb:uid\" content=\"urn:x:1\"/></head><docTitle><text>Test Book</text></docTitle><navMap>");
    for (int i = 0; i < targets.length; i++) sb.append("<navPoint id=\"n").append(i).append("\" playOrder=\"").append(i + 1).append("\"><navLabel><text>Chapter ").append(i + 1).append("</text></navLabel><content src=\"").append(targets[i]).append("\"/></navPoint>");
    return sb.append("</navMap></ncx>").toString();
  }

  static EpubOptimizer.Report opt(File in, File out) {
    EpubOptimizer.Options o = new EpubOptimizer.Options(); o.fileName = in.getName(); o.force = true;
    return EpubOptimizer.run(in, out, o, IMG);
  }

  static boolean has(EpubOptimizer.Report r, String text) { for (String l : r.lines()) if (l.contains(text)) return true; return false; }

  static byte[] entry(File f, String name) throws IOException {
    try (ZipFile z = new ZipFile(f)) { ZipEntry e = z.getEntry(name); if (e == null) return null; try (InputStream in = z.getInputStream(e)) { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); return o.toByteArray(); } }
  }

  static List<String> names(File f) throws IOException {
    List<String> l = new ArrayList<>();
    try (ZipFile z = new ZipFile(f)) { Enumeration<? extends ZipEntry> en = z.entries(); while (en.hasMoreElements()) l.add(en.nextElement().getName()); }
    return l;
  }

  static void books() throws Exception {
    File dir = new File(System.getProperty("java.io.tmpdir"), "zt-" + System.nanoTime()); dir.mkdirs();
    String man = "<item id=\"c1\" href=\"text/ch1.xhtml\" media-type=\"application/xhtml+xml\"/><item id=\"c2\" href=\"text/ch2.xhtml\" media-type=\"application/xhtml+xml\"/><item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>";
    String spine = "<itemref idref=\"c1\"/><itemref idref=\"c2\"/>";
    String ch1 = page("Chapter 1", words(40, "One")), ch2 = page("Chapter 2", words(40, "Two"));
    String toc = ncx("text/ch1.xhtml", "text/ch2.xhtml");
    byte[] gif = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7");

    // ---- a zip from Windows: backslashes, no container, mimetype last and packed
    File win = zip(new File(dir, "windows.epub"), "OEBPS\\content.opf", opf(man + "<item id=\"g\" href=\"pic.gif\" media-type=\"image/gif\"/>", spine, ""), "OEBPS\\text\\ch1.xhtml", ch1.replace("</section>", "<img src=\"../pic.gif\" alt=\"\"/></section>"),
        "OEBPS\\text\\ch2.xhtml", ch2, "OEBPS\\toc.ncx", toc, "OEBPS\\pic.gif", gif, "mimetype~", "application/epub+zip");
    File wout = new File(dir, "windows-out.epub");
    EpubOptimizer.Report r = opt(win, wout);
    List<String> wn = names(wout);
    ok(r.changed && r.container && r.names == 5 && has(r, "Windows backslashes") && has(r, "where the book starts"), "Windows zip repaired: " + r.lines());
    ok(wn.get(0).equals("mimetype") && wn.contains("META-INF/container.xml") && wn.contains("OEBPS/text/ch1.xhtml") && !String.valueOf(wn).contains("\\"), "mimetype first, a container, forward slashes: " + wn);
    try (ZipFile z = new ZipFile(wout)) { ok(z.getEntry("mimetype").getMethod() == ZipEntry.STORED, "mimetype stored as the EPUB rules want"); }
    try (EpubPkg p = new EpubPkg(wout)) { ok(!p.containerFixed && p.fixedNames == 0 && p.opfPath.equals("OEBPS/content.opf"), "the result needs no repairs"); }
    ok(Arrays.equals(entry(wout, "OEBPS/pic.gif"), gif), "an untouched picture keeps its bytes");
    EpubOptimizer.Report again = opt(wout, new File(dir, "windows-again.epub"));
    ok(!again.changed, "a second run finds nothing more: " + again.lines());

    // ---- unchanged files are copied as they are, compressed bytes and all
    File plain = zip(new File(dir, "plain.epub"), "mimetype", "application/epub+zip", "META-INF/container.xml", container("OEBPS/content.opf"),
        "OEBPS/content.opf", opf(man + "<item id=\"g\" href=\"pic.gif\" media-type=\"image/gif\"/><item id=\"css\" href=\"s.css\" media-type=\"text/css\"/>", spine, ""),
        "OEBPS/text/ch1.xhtml", ch1.replace("</section>", "<img src=\"../pic.gif\" alt=\"\"/></section>").replace("</head>", "<link rel=\"stylesheet\" href=\"../s.css\" type=\"text/css\"/></head>"), "OEBPS/text/ch2.xhtml", ch2, "OEBPS/toc.ncx", toc, "OEBPS/pic.gif", gif,
        "OEBPS/s.css", "p { text-indent: 1em; margin: 0 }\n" + new String(new char[2000]).replace('\0', ' '));
    File pout = new File(dir, "plain-out.epub");
    r = opt(plain, pout);
    Map<String, ZipIo.Raw> ri = ZipIo.read(plain), ro = ZipIo.read(pout);
    ZipIo.Raw a1 = ri.get("OEBPS/s.css"), b1 = ro == null ? null : ro.get("OEBPS/s.css");
    ok(r.changed && b1 != null && a1.crc == b1.crc && a1.csize == b1.csize && a1.method == b1.method, "an unchanged stylesheet is copied in its packed form (" + (b1 == null ? "missing" : b1.csize + " bytes") + ")");

    // ---- package repairs: wrong capitals, a missing page, a picture in the reading order, vague file types
    BufferedImage im = photo(300, 200, 5);
    byte[] jpg = jpeg(im, 80);
    BufferedImage few = new BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB);
    for (int y = 0; y < 300; y++) for (int x = 0; x < 300; x++) few.setRGB(x, y, ((x / 7 + y / 11) & 1) == 0 ? 0x204080 : 0xFFFFFF);
    byte[] fewPng = png(few);
    String man2 = "<item id=\"c1\" href=\"Text/Ch1.xhtml\" media-type=\"text/html\"/><item id=\"c2\" href=\"text/ch2.xhtml\" media-type=\"application/xhtml+xml\"/><item id=\"gone\" href=\"text/gone.xhtml\" media-type=\"application/xhtml+xml\"/>"
        + "<item id=\"plate\" href=\"images/plate.jpg\" media-type=\"image/jpeg\"/><item id=\"fig\" href=\"images/fig.png\" media-type=\"application/octet-stream\"/><item id=\"css\" href=\"s.css\" media-type=\"text/plain\"/><item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>";
    String spine2 = "<itemref idref=\"c1\"/><itemref idref=\"gone\"/><itemref idref=\"plate\"/><itemref idref=\"c2\"/>";
    File messy = zip(new File(dir, "messy.epub"), "mimetype", "application/epub+zip", "META-INF/container.xml", container("OEBPS/content.opf"), "OEBPS/content.opf", opf(man2, spine2, ""),
        "OEBPS/text/ch1.xhtml", ch1.replace("</head>", "<link rel=\"stylesheet\" href=\"../S.css\" type=\"text/css\"/></head>"), "OEBPS/text/ch2.xhtml", ch2.replace("</section>", "<img src=\"../images/fig.png\" alt=\"figure\"/></section>"),
        "OEBPS/toc.ncx", ncx("Text/Ch1.xhtml", "images/plate.jpg", "text/ch2.xhtml"), "OEBPS/images/plate.jpg", jpg, "OEBPS/images/fig.png", fewPng, "OEBPS/s.css", "p { margin: 0 }");
    File mout = new File(dir, "messy-out.epub");
    r = opt(messy, mout);
    ok(r.changed && r.caseFixed >= 2 && r.missing == 1 && r.pictPages == 1 && r.types >= 3, "capitals, missing page, picture page, file types: " + r.lines());
    try (EpubPkg p = new EpubPkg(mout)) {
      String o = p.opf;
      ok(o.contains("href=\"text/ch1.xhtml\"") && !o.contains("gone.xhtml") && o.contains("media-type=\"text/css\"") && o.contains("media-type=\"image/png\""), "the package list is put right");
      List<String[]> sp = p.spine();
      EpubPkg.Item second = sp.size() == 3 ? p.item(sp.get(1)[0]) : null;
      ok(second != null && second.xhtml() && p.read(second.path).contains("plate.jpg"), "the picture has a page of its own in its place in the reading order");
      ok(p.read("OEBPS/text/ch1.xhtml").contains("href=\"../s.css\""), "a link with the wrong capitals points at the real file");
      String nx = p.read("OEBPS/toc.ncx");
      ok(nx.contains("text/ch1.xhtml") && !nx.contains("images/plate.jpg\""), "the contents entry for the picture opens its page");
      ok(r.packed == 1 && colourType(p.bytes("OEBPS/images/fig.png")) == 3 && samePixels(p.bytes("OEBPS/images/fig.png"), fewPng), "the picture listed as octet-stream is seen and packed, same pixels");
    }

    // ---- encodings: a Windows-1252 page is written as UTF-8; a page in an encoding that can't be told is left alone
    String fr = page("Chapter 1", words(30, "Caf\u00e9 \u201cquoted\u201d").replace("<p>", "<p>\u2014 "));
    String ru = page("Chapter 2", words(30, "\u041f\u0440\u0438\u0432\u0435\u0442 \u0432\u0441\u0435\u043c \u0434\u0440\u0443\u0437\u044c\u044f\u043c")).replace("<?xml version=\"1.0\" encoding=\"utf-8\"?>", "");
    byte[] ruBytes = ru.getBytes("windows-1251");
    File encs = zip(new File(dir, "encodings.epub"), "mimetype", "application/epub+zip", "META-INF/container.xml", container("OEBPS/content.opf"), "OEBPS/content.opf", opf(man, spine, ""),
        "OEBPS/text/ch1.xhtml", fr.replace(" encoding=\"utf-8\"", "").getBytes("windows-1252"), "OEBPS/text/ch2.xhtml", ruBytes, "OEBPS/toc.ncx", toc);
    File eout = new File(dir, "encodings-out.epub");
    r = opt(encs, eout);
    String fixed = new String(entry(eout, "OEBPS/text/ch1.xhtml"), StandardCharsets.UTF_8);
    ok(r.changed && r.encodings == 1 && fixed.contains("Caf\u00e9 \u201cquoted\u201d"), "a Windows-1252 page is now UTF-8 with its accents and quotes: " + r.lines());
    ok(Arrays.equals(entry(eout, "OEBPS/text/ch2.xhtml"), ruBytes) && has(r, "text encoding Folio can't recognise"), "a page in an unknown encoding stays byte for byte");

    // ---- books 2.8 turned away now get the safe steps
    String damaged = page("Chapter 2", "<!-- an unfinished comment " + words(30, "Broken"));
    File broken = zip(new File(dir, "broken.epub"), "mimetype", "application/epub+zip", "META-INF/container.xml", container("OEBPS/content.opf"), "OEBPS/content.opf", opf(man, spine, ""),
        "OEBPS/text/ch1.xhtml", ch1.replace("<p>One 1 ", "<p><span>One</span> 1 "), "OEBPS/text/ch2.xhtml", damaged, "OEBPS/toc.ncx", toc);
    File bout = new File(dir, "broken-out.epub");
    r = opt(broken, bout);
    ok(r.changed && r.attention == null && has(r, "too damaged to repair safely") && new String(entry(bout, "OEBPS/text/ch2.xhtml"), StandardCharsets.UTF_8).equals(damaged), "a page that can't be repaired stays as it was; the rest is optimized: " + r.lines());
    try (EpubPkg p = new EpubPkg(bout)) { ok(p.spine().size() == 2, "the reading order keeps it"); }

    File noToc = zip(new File(dir, "notoc.epub"), "mimetype", "application/epub+zip", "META-INF/container.xml", container("OEBPS/content.opf"),
        "OEBPS/content.opf", opf(man.replace("<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>", ""), spine, "").replace(" toc=\"ncx\"", ""),
        "OEBPS/text/ch1.xhtml", ch1.replace("<p>One 1 ", "<p><span>One</span> 1 "), "OEBPS/text/ch2.xhtml", ch2);
    r = opt(noToc, new File(dir, "notoc-out.epub"));
    ok(r.changed && r.attention == null && has(r, "it has no contents list"), "a book without contents: optimized, and the report says it has none: " + r.lines());

    String fixedOpf = opf(man + "<item id=\"plate\" href=\"images/plate.jpg\" media-type=\"image/jpeg\"/>", spine, "<meta property=\"rendition:layout\">pre-paginated</meta>");
    BufferedImage huge = photo(2400, 3000, 9);
    File fxl = zip(new File(dir, "fixed.epub"), "mimetype", "application/epub+zip", "META-INF/container.xml", container("OEBPS/content.opf"), "OEBPS/content.opf", fixedOpf,
        "OEBPS/text/ch1.xhtml", ch1.replace("</section>", "<img src=\"../images/plate.jpg\" alt=\"\" width=\"2400\" height=\"3000\"/></section>"), "OEBPS/text/ch2.xhtml", ch2, "OEBPS/toc.ncx", toc, "OEBPS/images/plate.jpg", jpeg(huge, 97));
    File fout = new File(dir, "fixed-out.epub");
    r = opt(fxl, fout);
    ImageInfo pi = ImageInfo.of(entry(fout, "OEBPS/images/plate.jpg"));
    ok(r.changed && r.attention == null && has(r, "fixed-layout book") && pi.w == 2400 && pi.h == 3000, "a fixed-layout book is optimized and its pictures keep their size: " + r.lines());

    // the cover swap still refuses a broken page (it must not leave a book half done)
    List<EpubOptimizer.Doc> docs = new ArrayList<>();
    try (EpubPkg p = new EpubPkg(broken)) { ok(EpubOptimizer.loadSpine(p, docs, new EpubOptimizer.Report()) != null, "without a frozen set, a broken page still stops the work"); }

    // ---- Kobo's sentence markers and scripts, a Calibre jacket
    String kp = page("Chapter 1", "<p><span class=\"koboSpan\" id=\"kobo.1.1\">One sentence.</span> <span class=\"koboSpan\" id=\"kobo.1.2\">Two sentences.</span></p>" + words(30, "One"))
        .replace("</head>", "<script type=\"text/javascript\" src=\"../js/kobo.js\"></script></head>");
    String jacket = page("Test Book", "<div class=\"calibre_jacket\"><p>Ann Writer</p><p>Published 2020</p><table class=\"cbj_banner\"><tr><td>Tags: fiction</td></tr></table></div>");
    String kman = man + "<item id=\"js\" href=\"js/kobo.js\" media-type=\"application/javascript\"/><item id=\"jk\" href=\"text/jacket.xhtml\" media-type=\"application/xhtml+xml\"/>";
    File kobo = zip(new File(dir, "kobo.epub"), "mimetype", "application/epub+zip", "META-INF/container.xml", container("OEBPS/content.opf"), "OEBPS/content.opf", opf(kman, "<itemref idref=\"jk\"/>" + spine, ""),
        "OEBPS/text/ch1.xhtml", kp, "OEBPS/text/ch2.xhtml", ch2, "OEBPS/text/jacket.xhtml", jacket, "OEBPS/js/kobo.js", "var k = 1;", "OEBPS/toc.ncx", toc);
    File kout = new File(dir, "kobo-out.epub");
    r = opt(kobo, kout);
    String kpage = new String(entry(kout, "OEBPS/text/ch1.xhtml"), StandardCharsets.UTF_8);
    ok(r.kobo == 2 && !kpage.contains("koboSpan") && !kpage.contains("kobo.js") && kpage.contains("<p>One sentence. Two sentences.</p>") && entry(kout, "OEBPS/js/kobo.js") == null, "Kobo's markers and script go, the words stay: " + r.lines());
    ok(entry(kout, "OEBPS/text/jacket.xhtml") == null && r.pages.contains("Calibre jacket"), "the Calibre jacket page goes");
    File kobo2 = zip(new File(dir, "kobo2.epub"), "mimetype", "application/epub+zip", "META-INF/container.xml", container("OEBPS/content.opf"), "OEBPS/content.opf", opf(man, spine, ""),
        "OEBPS/text/ch1.xhtml", kp.replace("<script type=\"text/javascript\" src=\"../js/kobo.js\"></script>", ""), "OEBPS/text/ch2.xhtml", ch2.replace("</section>", "<p><a href=\"ch1.xhtml#kobo.1.2\">back</a></p></section>"), "OEBPS/toc.ncx", toc);
    r = opt(kobo2, new File(dir, "kobo2-out.epub"));
    ok(r.kobo == 0, "markers something links to stay");

    // ---- progress, stop, and new pictures kept in files on a tight memory budget
    final List<Float> seen = new ArrayList<>();
    EpubOptimizer.Options o = new EpubOptimizer.Options(); o.force = true;
    o.progress = new EpubOptimizer.Progress() { public void at(String what, float done) { seen.add(done); } public boolean stopped() { return false; } };
    r = EpubOptimizer.run(messy, new File(dir, "progress.epub"), o, IMG);
    boolean rising = !seen.isEmpty();
    for (int i = 1; i < seen.size(); i++) if (seen.get(i) < seen.get(i - 1)) rising = false;
    ok(r.changed && rising && seen.get(seen.size() - 1) >= 0.9f, "progress only goes forward, to the end: " + seen);
    final int[] calls = {0};
    o.progress = new EpubOptimizer.Progress() { public void at(String what, float done) { calls[0]++; } public boolean stopped() { return calls[0] >= 3; } };
    File stopped = new File(dir, "stopped.epub");
    r = EpubOptimizer.run(messy, stopped, o, IMG);
    ok(r.stopped && !r.changed && !stopped.exists() && r.lines().get(0).startsWith("Stopped"), "Stop leaves no file behind: " + r.lines());
    long saved = EpubPkg.MEM_BUDGET;
    EpubPkg.MEM_BUDGET = 1;
    File spill = new File(dir, "spill"); spill.mkdirs();
    File sin = zip(new File(spill, "big.epub"), "mimetype", "application/epub+zip", "META-INF/container.xml", container("OEBPS/content.opf"), "OEBPS/content.opf", opf(man + "<item id=\"plate\" href=\"images/plate.jpg\" media-type=\"image/jpeg\"/>", spine, ""),
        "OEBPS/text/ch1.xhtml", ch1.replace("</section>", "<img src=\"../images/plate.jpg\" alt=\"\"/></section>"), "OEBPS/text/ch2.xhtml", ch2, "OEBPS/toc.ncx", toc, "OEBPS/images/plate.jpg", jpeg(huge, 97));
    File sout = new File(dir, "big-out.epub");
    r = opt(sin, sout);
    EpubPkg.MEM_BUDGET = saved;
    ImageInfo si = ImageInfo.of(entry(sout, "OEBPS/images/plate.jpg"));
    ok(r.changed && r.images == 1 && si.w == 1600 && si.h == 2000, "a picture kept in a file on the way is saved whole (" + si.w + "×" + si.h + ")");
    ok(spill.list().length == 1, "no leftover files next to the book: " + Arrays.toString(spill.list()));
  }
}
