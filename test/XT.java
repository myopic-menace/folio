package com.ev.folio;
import java.util.*;
import java.io.*;
import java.util.zip.*;
/**
 * Optimize 2.6 pieces: page repair, fixed sizes, idle spans, dark line drawings, JPEG data, version marker.
 * Run: S=../src/com/ev/folio; javac -d /tmp/xt $S/Xh.java $S/OpfMeta.java $S/EpubPkg.java $S/EpubWriter.java $S/ImageInfo.java $S/Genre.java $S/XhtmlRepair.java $S/EpubTune.java $S/EpubOptimizer.java XT.java && java -cp /tmp/xt com.ev.folio.XT
 */
public class XT { static int bad = 0;
  static void ok(boolean c, String what) { if (!c) { bad++; System.out.println("FAIL " + what); } else System.out.println("ok   " + what); }
  static String words(String html) { return Xh.text(html).replaceAll("\\s+", ""); }

  static void repair(String name, String in) {
    String out = XhtmlRepair.repair(in);
    ok(out != null && Xh.wellFormed(out) == null, name + ": well-formed");
    ok(out != null && XhtmlRepair.words(out).equals(XhtmlRepair.words(in)), name + ": same words");
  }

  public static void main(String[] a) throws Exception {
    // ---- repair: what Word, converters and hand-made pages do
    repair("unclosed p and br", "<html><head><title>x</title></head><body><p>One<p>Two<br>three</body></html>");
    repair("Word page", "<html xmlns:o=\"urn:schemas-microsoft-com:office:office\"><head><meta http-equiv=Content-Type content=\"text/html; charset=utf-8\"></head>"
        + "<body lang=EN-US><div class=WordSection1><P class=MsoNormal style='mso-margin-top-alt:auto;text-indent:.25in'>Smith & Sons &copy; 1818<o:p></o:p></p>"
        + "<![if !supportLists]><p class=MsoListParagraph>Item &nbsp; &bogus; a < b</p><![endif]></div></body></html>");
    repair("lists and tables", "<html><body><ul><li>a<li>b<ul><li>c</ul><li>d</ul><table><tr><td>1<td>2<tr><td>3</table></body></html>");
    repair("misnested inline", "<html><body><p><b>bold <i>both</b> italic</i> plain</p></body></html>");
    repair("stray end tags", "<html><body></span><p>text</div></p></em></body></html>");
    repair("no html/body", "<p>Just a <em>fragment</em> & more");
    repair("unquoted, duplicate and boolean attributes", "<html><body><p id=a id=b class=x hidden>t</p><img src=pic.jpg alt=A></body></html>");
    repair("svg keeps its case", "<html><body><svg viewBox='0 0 10 10'><linearGradient id=g></linearGradient><rect width=10 height=10/></svg><p>after</body></html>");
    repair("script and style", "<html><head><style>p > a { color: red }</style><script>if (a < b && c) {}</script></head><body><p>x</p></body></html>");
    repair("unterminated tag", "<html><body><p class=\"a\"<b>bold</b></p></body></html>");
    // 2.6.1: an odd number of quotes makes a tag run on past its own '>'; this used to loop forever
    repair("doubled quote in a tag", "<html><body><p class=\"a\"\">One</p><p>Two <a href=\"x\">link</a></p></body></html>");
    repair("stray > among attributes", "<html><body><svg viewBox='0 0 1 1'><path d=\"M0 0\" alt=\"\"\"/></svg><p>after</p></body></html>");
    repair("apostrophe in an unquoted value", "<html><body><p><a href=it's>link</a> and 'more' text</p></body></html>");
    String svg = XhtmlRepair.repair("<html><body><svg viewBox='0 0 10 10'><linearGradient id=g/></svg></body></html>");
    ok(svg != null && svg.contains("<linearGradient") && svg.contains("viewBox="), "svg element and attribute names keep their case");
    String word = XhtmlRepair.repair("<html><body><p style='mso-bidi-font-family:Arial;color:red'>x</p><span style='mso-ansi-language:EN'>y</span></body></html>");
    ok(word != null && word.contains("style=\"color:red\"") && !word.contains("mso-"), "Word's mso- declarations are dropped");
    ok(XhtmlRepair.repair("<html><body><p>&#0;&#xD800;</p></body></html>") != null, "invalid character references don't break the page");

    // ---- fixed sizes
    int[] n = {0};
    String css = EpubTune.relSizes("p { font-size: 12pt; line-height: 18px } h1 { font: bold 24pt/30pt Garamond } .x { margin: 5pt; font-size: 1.2em }", n);
    ok(css.contains("font-size: 1rem") && css.contains("line-height: 1.125rem") && css.contains("font: bold 2rem/2.5rem Garamond") && css.contains("margin: 5pt"), "pt/px sizes become rem, margins untouched: " + css);
    ok(n[0] == 4, "four sizes counted");
    n[0] = 0;
    ok(EpubTune.outsidePage("@page { font-size: 10pt } p { font-size: 9pt }", n).equals("@page { font-size: 10pt } p { font-size: .75rem }"), "@page left alone");

    // ---- idle spans
    Set<String> used = new HashSet<>(Arrays.asList("c1", "c2", "c3", "c4"));
    Set<String> idle = EpubTune.idleClasses(".c1 { font-size: 1em } .c2 { font-weight: bold } p .c3 { color: red }", used);
    ok(idle.contains("c1") && !idle.contains("c2") && !idle.contains("c3") && idle.contains("c4"), "no-op and unknown classes are idle, styled ones aren't");
    ok(EpubTune.idleClasses("p > span { color: red }", used) == null, "span styled by type: leave every span");
    ok(EpubTune.idle(" class=\"c1 c4\"", idle) && !EpubTune.idle(" class=\"c1\" id=\"x\"", idle) && !EpubTune.idle(" lang=\"fr\"", idle) && EpubTune.idle("", idle), "which spans can go");

    // ---- dark line drawings
    ok(EpubTune.svgInk("<svg><path d='M0 0'/></svg>"), "SVG with default black fill is ink");
    ok(EpubTune.svgInk("<svg><path fill='#222' stroke='black' d='M0 0'/></svg>"), "SVG in dark grey is ink");
    ok(!EpubTune.svgInk("<svg><rect fill='#fff' width='10' height='10'/><path d='M0 0'/></svg>"), "SVG with a white background isn't");
    ok(!EpubTune.svgInk("<svg><path fill='#c00' d='M0 0'/></svg>"), "coloured SVG isn't");
    ok(!EpubTune.svgInk("<svg><image href='a.jpg'/></svg>"), "SVG wrapping a picture isn't");
    int[] px = new int[100];
    for (int i = 0; i < 100; i++) px[i] = i < 60 ? 0x00000000 : 0xFF101010;
    ok(EpubTune.inkLook(EpubTune.look(px)), "transparent PNG with black lines is ink");
    for (int i = 0; i < 100; i++) px[i] = i < 60 ? 0x00000000 : 0xFFE04040;
    ok(!EpubTune.inkLook(EpubTune.look(px)), "transparent PNG in red isn't");
    for (int i = 0; i < 100; i++) px[i] = 0xFF101010;
    ok(!EpubTune.inkLook(EpubTune.look(px)), "opaque PNG isn't");

    // ---- JPEG data
    byte[] jfif = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 4, 1, 2, (byte) 0xFF, (byte) 0xE1, 0, 8, 'X', 'M', 'P', 0, 0, 0,
        (byte) 0xFF, (byte) 0xFE, 0, 4, 'h', 'i', (byte) 0xFF, (byte) 0xDA, 0, 2, 9, 9, (byte) 0xFF, (byte) 0xD9};
    byte[] st = EpubTune.stripJpeg(jfif);
    ok(st != null && st.length == jfif.length - 10 - 6 && st[2] == (byte) 0xFF && st[3] == (byte) 0xE0 && st[st.length - 1] == (byte) 0xD9, "APP1 and comment dropped, JFIF and picture kept");
    ok(EpubTune.stripJpeg(st) == null, "nothing more to drop the second time");
    // EXIF saying "turned 90°": left alone
    byte[] exif = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0,
        (byte) 0xFF, (byte) 0xDA, 0, 2, (byte) 0xFF, (byte) 0xD9};
    ok(EpubTune.orientation(exif) == 6, "EXIF orientation read");
    ok(EpubTune.stripJpeg(exif) == null, "a turned JPEG keeps its EXIF");

    // ---- version marker
    ok(EpubOptimizer.marker("<metadata></metadata>") == 0, "no marker: 0");
    ok(EpubOptimizer.marker("<meta name=\"folio:optimized\" content=\"1\"/>") == 1, "1.8 marker: 1");
    ok(EpubOptimizer.marker("<meta name=\"folio:optimized\" content=\"2\"/>") == 2, "2.6 marker: 2");

    // ---- whole book: a 2.5-optimized Word page book gets repaired, marked 2, and a second run changes nothing
    File dir = new File(System.getProperty("java.io.tmpdir"), "xt-" + System.nanoTime()); dir.mkdirs();
    StringBuilder body = new StringBuilder();
    for (int i = 0; i < 60; i++) body.append("<P class=MsoNormal><span class=c1>Paragraph ").append(i).append(" of a long chapter, with words & more words.</span><br>");
    File in = new File(dir, "in.epub"), out = new File(dir, "out.epub"), again = new File(dir, "again.epub");
    try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(in))) {
      byte[] mt = "application/epub+zip".getBytes("US-ASCII");
      ZipEntry e = new ZipEntry("mimetype"); e.setMethod(ZipEntry.STORED); e.setSize(mt.length); e.setCompressedSize(mt.length); CRC32 c = new CRC32(); c.update(mt); e.setCrc(c.getValue());
      z.putNextEntry(e); z.write(mt); z.closeEntry();
      put(z, "META-INF/container.xml", "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
      put(z, "content.opf", "<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"id\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>Test</dc:title><dc:creator>A Writer</dc:creator><dc:identifier id=\"id\">x1</dc:identifier><dc:language>en</dc:language><meta name=\"folio:optimized\" content=\"1\"/></metadata>"
          + "<manifest><item id=\"p\" href=\"p.html\" media-type=\"application/xhtml+xml\"/><item id=\"q\" href=\"q.html\" media-type=\"application/xhtml+xml\"/><item id=\"css\" href=\"s.css\" media-type=\"text/css\"/><item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/></manifest><spine toc=\"ncx\"><itemref idref=\"p\"/><itemref idref=\"q\"/></spine></package>");
      put(z, "p.html", "<html><head><link rel=stylesheet href=s.css></head><body><h1 id=one>One</h1>" + body + "</body></html>");
      put(z, "q.html", "<html><head><link rel=stylesheet href=s.css></head><body><h1 id=two>Two</h1>" + body + "</body></html>");
      put(z, "s.css", ".c1 { font-size: 1em } p { font-size: 12pt }");
      put(z, "toc.ncx", "<?xml version=\"1.0\"?><ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><head><meta name=\"dtb:uid\" content=\"x1\"/></head><docTitle><text>Test</text></docTitle><navMap>"
          + "<navPoint id=\"a\" playOrder=\"1\"><navLabel><text>One</text></navLabel><content src=\"p.html#one\"/></navPoint><navPoint id=\"b\" playOrder=\"2\"><navLabel><text>Two</text></navLabel><content src=\"q.html#two\"/></navPoint></navMap></ncx>");
    }
    EpubOptimizer.Options o = new EpubOptimizer.Options(); o.fileName = "Test.epub";
    EpubOptimizer.Report r = EpubOptimizer.run(in, out, o, null);
    ok(r.changed && r.repaired == 2 && r.attention == null, "a 2.5-optimized book with broken pages is redone and repaired: " + r.lines());
    ok(r.sizes == 1 && r.spans == 120, "sizes and spans: " + r.sizes + " " + r.spans);
    try (EpubPkg p = new EpubPkg(out)) {
      ok(EpubOptimizer.marker(p.opf) == EpubOptimizer.VERSION, "marked with the current version");
      ok(p.spine().size() == 2, "same pages in the same order (places and highlights stay put)");
      ok(words(p.read("p.html")).equals(words("<body>" + "<h1>One</h1>" + body.toString().replace("&", "&amp;") + "</body>")), "same words on the page");
    }
    EpubOptimizer.Report r2 = EpubOptimizer.run(out, again, o, null);
    ok(r2.skipped, "an unforced second run skips it");
    o.force = true;
    EpubOptimizer.Report r3 = EpubOptimizer.run(out, again, o, null);
    ok(!r3.changed, "a forced second run finds nothing more to change: " + r3.lines());

    fastPaths();

    System.out.println(bad == 0 ? "optimizer 2.6 tests: all ok" : bad + " FAILED");
    if (bad > 0) System.exit(1);
  }
  // ---- 2.6.2: the faster ways of reading CSS rules and finding ids must give exactly what the patterns gave
  static String rulesByPattern(String c) {
    StringBuilder sb = new StringBuilder();
    java.util.regex.Matcher m = EpubTune.RULE.matcher(c);
    while (m.find()) sb.append(m.group(1)).append('\u0001').append(m.group(2)).append('\u0002');
    return sb.toString();
  }
  static String rulesByWalk(String c) {
    StringBuilder sb = new StringBuilder();
    for (String[] r : EpubTune.rules(c)) sb.append(r[0]).append('\u0001').append(r[1]).append('\u0002');
    return sb.toString();
  }
  static boolean hasIdByPattern(String html, String id) {
    return java.util.regex.Pattern.compile("[\\s\"'](?:id|name|xml:id)\\s*=\\s*[\"']" + java.util.regex.Pattern.quote(id) + "[\"']").matcher(html).find();
  }
  /** Empty when both fast paths agree with their patterns on this text, else which one doesn't. */
  static String differs(String t, String[] ids) {
    if (!rulesByPattern(t).equals(rulesByWalk(t))) return "css rules";
    for (String id : ids) if (hasIdByPattern(t, id) != Xh.hasId(t, id)) return "id \"" + id + "\"";
    return "";
  }
  static void fastPaths() {
    String[] ids = {"a", "ch1", "id", "x.y", "", "n\u00e9", "="};
    String[] fixed = {
      "", "a", "{", "}", "a{", "a}b{}", "a{b}c{d}", "{a}b{c}d", "a{b{c}d}e", "}}a{{b}}c{", "@media x { a{b:c} d{e:f} } g{}", "p { margin: 0 }\n.x, span.y { font-size: 1em }\n",
      "<p id=\"a\"/> <a name='ch1'> <q xml:id = \"x.y\"> \"id='id' id=\"\" data-id=\"a\" xid=\"a\" id=\"aa\" id=a id=\"n\u00e9\"", "id=\u00a0\"a\"", "ID=\"a\" Name=\"ch1\"", "\tid\n=\n'x.y'",
      "id=\"a\"", " id=\"a", "'id='a'", "<a id =\u000b\"a\">", "<a\u00a0id=\"a\">", "<a\u2003name\u2003=\u2003'ch1'>", " id=\"=\"", " xml:id=\"ch1\"", "axml:id=\"ch1\"", " id=\"a\"\"a\"", " id = = \"a\""
    };
    String first = "";
    for (String t : fixed) { String d = differs(t, ids); if (first.isEmpty() && !d.isEmpty()) first = d + " in: " + t; }
    ok(first.isEmpty(), "CSS rules and id lookups match the patterns on " + fixed.length + " written cases " + first);
    String[] bits = {"id", "name", "xml:id", "xml:", "ID", "=", "=", "\"", "\"", "'", " ", " ", "\n", "\t", "\u000b", "\u00a0", "\u2003", "\u0085", "a", "ch1", "x.y", "n\u00e9", "<", ">", "{", "{", "}", "}", ",", ".", ";", ":", "p", "@media"};
    Random rnd = new Random(261);
    int tried = 0;
    for (; tried < 150000 && first.isEmpty(); tried++) {
      StringBuilder sb = new StringBuilder();
      int n = 1 + rnd.nextInt(16);
      for (int i = 0; i < n; i++) sb.append(bits[rnd.nextInt(bits.length)]);
      String t = sb.toString(), d = differs(t, ids);
      if (!d.isEmpty()) first = d + " in: " + t.replace("\n", "\\n");
    }
    ok(first.isEmpty(), "CSS rules and id lookups match the patterns on " + tried + " made-up texts " + first);
    ok("x".equals(Xh.attr("<a href=\"x\" HREF='y'>", "href")) && "y".equals(Xh.attr("<a b='y'>", "b")) && Xh.attr("<a nhref=\"x\">", "href") == null && "1".equals(Xh.attr("<a a.b=\"1\" axb=\"2\">", "a.b")),
        "attribute values read the same on a repeated ask");
  }

  static void put(ZipOutputStream z, String n, String s) throws IOException { z.putNextEntry(new ZipEntry(n)); z.write(s.getBytes("UTF-8")); z.closeEntry(); }
}
