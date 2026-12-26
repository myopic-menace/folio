package com.ev.folio;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
/** Search text, quoted passages and PDF titles (3.0.1). Run: java -cp /tmp/tt com.ev.folio.TT */
public class TT { static int bad = 0;
  static void ok(boolean c, String what) { if (!c) { bad++; System.out.println("FAIL " + what); } else System.out.println("ok   " + what); }
  static void eq(Object want, Object got, String what) { ok(String.valueOf(want).equals(String.valueOf(got)), what + (String.valueOf(want).equals(String.valueOf(got)) ? "" : ": wanted [" + want + "] got [" + got + "]")); }

  static TextIndex.Hit first(String html, String q) {
    String t = TextIndex.ofHtml(html);
    List<TextIndex.Hit> l = TextIndex.find(t, TextIndex.fold(t), q, 0, 10, TextIndex.breaks(html));
    return l.isEmpty() ? null : l.get(0);
  }

  /** A small PDF: objects 1.. as given, then a classic table and trailer. */
  static File pdf(String trailerExtra, byte[]... objs) throws IOException {
    ByteArrayOutputStream o = new ByteArrayOutputStream();
    o.write("%PDF-1.4\n".getBytes(StandardCharsets.ISO_8859_1));
    int[] at = new int[objs.length];
    for (int i = 0; i < objs.length; i++) {
      at[i] = o.size();
      o.write(((i + 1) + " 0 obj\n").getBytes(StandardCharsets.ISO_8859_1));
      o.write(objs[i]);
      o.write("\nendobj\n".getBytes(StandardCharsets.ISO_8859_1));
    }
    int x = o.size();
    StringBuilder s = new StringBuilder("xref\n0 " + (objs.length + 1) + "\n0000000000 65535 f \n");
    for (int a : at) s.append(String.format(Locale.ROOT, "%010d 00000 n \n", a));
    s.append("trailer\n<< /Size ").append(objs.length + 1).append(" /Root 1 0 R ").append(trailerExtra).append(" >>\nstartxref\n").append(x).append("\n%%EOF\n");
    o.write(s.toString().getBytes(StandardCharsets.ISO_8859_1));
    File f = File.createTempFile("folio-tt", ".pdf");
    f.deleteOnExit();
    Files.write(f.toPath(), o.toByteArray());
    return f;
  }
  static byte[] b(String s) { return s.getBytes(StandardCharsets.ISO_8859_1); }
  static byte[] utf16Title(String s) {
    StringBuilder h = new StringBuilder("<< /Title <FEFF");
    for (char c : s.toCharArray()) h.append(String.format(Locale.ROOT, "%04X", (int) c));
    return b(h.append("> >>").toString());
  }

  static List<PdfOutline.Item> read(File f) { try (PdfLinks k = new PdfLinks(f, null)) { return k.outline(); } catch (IOException e) { return new ArrayList<>(); } }
  public static void main(String[] a) throws Exception {
    // the text both sides count in must not change
    String html = "<html><body><h2>Chapter 4</h2><p>One end.</p><p>Second start<br/>after a break</p>\n<p>and <i>it</i>al</p></body></html>";
    String t = TextIndex.ofHtml(html);
    eq("Chapter 4One end.Second startafter a break and ital", t, "text as the page counts it");
    int[] br = TextIndex.breaks(html);
    eq("[9, 17, 29]", Arrays.toString(br), "places where a line starts without a space");
    eq("Chapter 4 One end. Second start after a break and ital", TextIndex.quote(t, 0, t.length(), br), "quoted with spaces");
    eq("end. Second", TextIndex.quote(t, 13, 23, br), "part of it");
    eq("Second start", TextIndex.quote(t, 17, 29, br), "a part that begins and ends at a break");
    // 3.4.5: where the chapters start in a file that holds several
    String several = "<html id='top'><head><title>x</title></head><body>\n<p>Before it &amp; all.</p><!-- <h2 id=\"c1\"> --><h2 class=\"a\" id=\"c1\">One</h2><p>text a > b</p>\n<a name='c2'></a><h2>Two</h2><p>so\u00adft  spaces</p><h2 id=\"c&#51;\">Three</h2></body></html>";
    String mt = TextIndex.ofHtml(several);
    int[] an = TextIndex.anchors(several, Arrays.asList("", "c1", "c2", "c3", "none", "c2", null));
    eq("[0, " + mt.indexOf("One") + ", " + mt.indexOf("Two") + ", " + mt.indexOf("Three") + ", -1, " + mt.indexOf("Two") + ", 0]", Arrays.toString(an), "where contents entries start in the text");
    TextIndex.Hit h = first(html, "second start");
    // 3.2.3: search doesn't mind which quote mark, dash or accent, and the text is read the way the page reads it
    String it = "<p>\u201cI don\u2019t,\u201d said Zo\u00eb \u2014 at the caf&eacute;; na&iuml;ve &Eacute;mile &#146;tis</p>";
    for (String q : new String[]{"don't", "don\u2019t", "\"I don't,\"", "zoe", "Zo\u00cb", "zo\u00eb - at", "cafe;", "naive emile", "'tis"}) {
      TextIndex.Hit x = first(it, q);
      ok(x != null && x.len == q.length(), "finds " + q);
    }
    eq("don\u2019t", first(it, "don't").match, "and quotes the book's own letters");
    ok(first("<p>\u0439 \u0438</p>", "\u0439").start == 0 && first("<p>\u0438 \u0439</p>", "\u0439").start == 2, "letters that only look accented stay apart");
    for (char c = 0; c < 0xFFFF; c++) if (TextIndex.fold("a" + c + "b").length() != 3) { ok(false, "folding keeps every place: " + (int) c); break; }
    eq("a b", TextIndex.ofHtml("<p>a<img alt=\"x > y\" src='1'/> b</p>"), "a > in a picture's description");
    eq("a < b and c", TextIndex.ofHtml("<p>a < b <i title='it\"s'>and</i> c</p>"), "a < that starts no tag");
    eq("xcode", TextIndex.ofHtml("<p>x</p><pre class=\"k\">\ncode</pre>"), "the first line break of a pre isn't text");
    eq("one two", TextIndex.ofHtml("<p>one <script src=\"a.js\"/>two</p><script>no</script>"), "an empty script written short hides nothing");
    eq("[]", Arrays.toString(TextIndex.breaks("<p>a <img alt=\"<p>\"/>b</p>")), "a tag in a description is no new line");
    ok(h != null && h.start == 17 && h.len == 12 && t.substring(h.start, h.start + h.len).equals("Second start"), "a result still points at the same letters");
    eq("Chapter 4 One end. |Second start| after a break and ital", h == null ? null : h.before + "|" + h.match + "|" + h.after, "the snippet reads normally");
    eq("[]", Arrays.toString(TextIndex.breaks("<body><p>a </p><p> b</p> <div>c</div></body>")), "nothing to add where there are spaces");
    eq("[1]", Arrays.toString(TextIndex.breaks("<body><p>a\u00ad</p><p></p><p>b</p></body>")), "soft hyphens and empty paragraphs");
    eq("a\uFFFDb", TextIndex.ofHtml("<p>a&#99999999999;b</p>"), "an absurd character number doesn't stop the search");
    // random pages: breaks never disturb the text
    Random r = new Random(3);
    String[] bits = {"<p>", "</p>", " ", "\n", "word", "a", ".", "<b>", "</b>", "<br>", "&nbsp;", "&#8212;", "\u00ad", "<!-- x -->", "<div class=\"q\">", "</div>"};
    boolean good = true;
    for (int i = 0; i < 4000 && good; i++) {
      StringBuilder s = new StringBuilder("<body>");
      for (int k = r.nextInt(24); k > 0; k--) s.append(bits[r.nextInt(bits.length)]);
      String x = s.toString(), tx = TextIndex.ofHtml(x);
      int[] bx = TextIndex.breaks(x);
      int last = 0;
      for (int k : bx) { good &= k > last && k < tx.length() && tx.charAt(k) != ' ' && tx.charAt(k - 1) != ' '; last = k; }
      good &= TextIndex.quote(tx, 0, tx.length(), bx).length() == tx.length() + bx.length;
      if (!good) System.out.println(x + " -> " + tx + " " + Arrays.toString(bx));
    }
    ok(good, "4000 random pages");

    // PDF titles
    byte[] cat = b("<< /Type /Catalog /Pages 2 0 R >>"), pages = b("<< /Type /Pages /Count 0 /Kids [] >>");
    eq("Plain Title", PdfOutline.title(pdf("/Info 3 0 R", cat, pages, b("<< /Title (Plain Title) /Author (X) >>")), null), "PDF title");
    eq("Näïve “Café” Ωμέγα", PdfOutline.title(pdf("/Info 3 0 R", cat, pages, utf16Title("Näïve “Café” Ωμέγα")), null), "PDF title in other letters");
    eq("Brackets (and) more", PdfOutline.title(pdf("/Info 3 0 R", cat, pages, b("<< /Title (Brackets \\(and\\) more) >>")), null), "PDF title with brackets");
    eq(null, PdfOutline.title(pdf("", cat, pages), null), "no title");
    eq(null, PdfOutline.title(pdf("/Info 3 0 R /Encrypt 4 0 R", cat, pages, b("<< /Title (\u0091\u00e7garbled) >>"), b("<< /Filter /Standard >>")), null), "a locked PDF gives none, not garbled letters");
    // a page or bookmark called something is not the document's title
    eq(null, PdfOutline.title(pdf("", cat, pages, b("<< /Title (Figure 3) /Parent 9 0 R >>")), null), "a bookmark's name isn't taken for the title");
    File junk = File.createTempFile("folio-tt", ".pdf"); junk.deleteOnExit();
    Files.write(junk.toPath(), b("not a pdf at all"));
    eq(null, PdfOutline.title(junk, null), "a file that isn't a PDF");
    // 3.2.3: contents of PDFs whose table is wrong, and of very large ones
    String root = "<< /Type /Catalog /Pages 2 0 R /Outlines 3 0 R >>", outl = "<< /Type /Outlines /First 4 0 R /Last 4 0 R >>";
    int many = 40000;
    StringBuilder kids = new StringBuilder("<< /Type /Pages /Count " + many + " /Kids [");
    for (int i = 0; i < many; i++) kids.append(i == many - 1 ? 5 : 100000 + i).append(" 0 R ");
    byte[][] big = {b(root), b(kids.append("] >>").toString()), b(outl), b("<< /Title (Last page) /Parent 3 0 R /Dest [5 0 R /Fit] >>"), b("<< /Type /Page /Parent 2 0 R >>")};
    List<PdfOutline.Item> items = read(pdf("", big));
    ok(items.size() == 1 && items.get(0).page == 0, "a page list longer than 256 KB is read to its end" + (items.isEmpty() ? "" : ": " + items.get(0).page));
    byte[][] small = {b(root), b("<< /Type /Pages /Count 2 /Kids [6 0 R 5 0 R] >>"), b(outl), b("<< /Title (Second) /Parent 3 0 R /Dest [5 0 R /Fit] >>"), b("<< /Type /Page /Parent 2 0 R >>"), b("<< /Type /Page /Parent 2 0 R >>")};
    byte[] whole = Files.readAllBytes(pdf("", small).toPath());
    for (String front : new String[]{"", "HTTP/1.1 200 OK\r\nContent-Type: application/pdf\r\n\r\n"}) {
      File f = File.createTempFile("folio-tt", ".pdf");
      f.deleteOnExit();
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      o.write(b(front)); o.write(whole);
      Files.write(f.toPath(), o.toByteArray());
      items = read(f);
      ok(items.size() == 1 && items.get(0).page == 1 && items.get(0).title.equals("Second"), "contents " + (front.isEmpty() ? "as they should be" : "with other letters before the PDF starts"));
    }
    // words in PDFs (3.3)
    eq("a whole word", PdfWords.flat("a who-\r\nle word"), "a word cut at the end of a line is whole again");
    eq("Anglo- Saxon", PdfWords.flat("Anglo-\r\nSaxon"), "a name's own hyphen stays");
    eq("one two", PdfWords.flat("one\r\ntwo"), "lines are joined with a space");
    ok(PdfWords.variants("don't").contains("don\u2019t") && PdfWords.variants("don't").get(0).equals("don't"), "a typed quote mark also looks for the printed one");
    ok(PdfWords.variants("\"so\"").contains("\u201cso\u201d"), "double quote marks open and close");
    ok(PdfWords.variants("'tis").contains("\u2019tis"), "a word that opens with the closing mark");
    ok(PdfWords.variants("1914-18").contains("1914\u201318"), "a typed hyphen also looks for a dash");
    ok(PdfWords.variants("  ").isEmpty() && PdfWords.variants("plain").size() == 1, "nothing extra for plain words");
    TextIndex.Hit ph = new TextIndex.Hit();
    PdfWords.quote(ph, "in the ", "caf\u00e9 by the sea", "cafe");
    eq("in the |caf\u00e9| by the sea", ph.before + "|" + ph.match + "|" + ph.after, "a result shows the words as printed");
    eq("held to-", PdfWords.firstPiece(" held to-") , "a short passage is found by all of it");
    eq("held to", PdfWords.firstPiece("held to-\r\ngether"), "a cut word is looked for without its hyphen");
    float[] ev = PdfWords.even(new float[]{0, 10, 50, 20, 0, 34, 50, 40});
    ok(Math.abs((ev[3] - ev[1]) - (ev[7] - ev[5])) < 0.01f, "marks on two lines are equally tall");
    // links in PDFs (3.4)
    String lcat = "<< /Type /Catalog /Pages 2 0 R /Dests << /chap [5 0 R /XYZ 0 80 0] >> >>", lpages = "<< /Type /Pages /Count 2 /MediaBox [0 0 100 200] /Kids [4 0 R 5 0 R] >>";
    String annots = "[ << /Subtype /Link /Rect [10 180 50 190] /Dest [5 0 R /XYZ 0 50 0] >> << /Subtype /Link /Rect [10 150 50 160] /A << /S /GoTo /D /chap >> >>"
      + " << /Subtype /Link /Rect [10 100 90 140] /QuadPoints [50 140 90 140 50 125 90 125 10 115 30 115 10 100 30 100] /A << /S /URI /URI (HTTPS://a.b/c) >> >>"
      + " << /Subtype /Link /Rect [10 60 50 70] /A << /S /Launch /F (x.exe) >> >> << /Subtype /Link /F 2 /Rect [10 40 50 50] /Dest [5 0 R /Fit] >> << /Subtype /Link /Rect [10 20 50 30] /Dest [9 0 R /Fit] >> 7 0 R ]";
    for (String turn : new String[]{"", " /Rotate 90"}) try (PdfLinks pl = new PdfLinks(pdf("", b(lcat), b(lpages), b("null"), b("<< /Type /Page /Parent 2 0 R" + turn + " /Annots " + annots + " >>"), b("<< /Type /Page /Parent 2 0 R >>")), null)) {
      List<PdfLinks.Link> ll = pl.on(0);
      eq(3, ll.size(), "links that lead somewhere" + turn);
      if (ll.size() != 3) continue;
      ok(ll.get(0).page == 1 && Math.abs(ll.get(0).y - 0.75f) < 0.001f, "a link to a place on a page");
      ok(ll.get(1).page == 1 && Math.abs(ll.get(1).y - 0.6f) < 0.001f, "a link by name");
      eq("https://a.b/c", ll.get(2).url, "a web link");
      float[] q = turn.isEmpty() ? new float[]{0.7f, 0.35f} : new float[]{0.65f, 0.7f}, gap = turn.isEmpty() ? new float[]{0.7f, 0.46f} : new float[]{0.54f, 0.7f};
      ok(PdfLinks.at(ll, q[0], q[1], 0, 0) == ll.get(2), "found where it is" + turn);
      ok(PdfLinks.at(ll, gap[0], gap[1], 0, 0) == null, "not in the empty part beside its second line" + turn);
      ok(pl.on(1).isEmpty() && pl.on(7).isEmpty(), "pages without links, and no such page");
    }
    eq(null, PdfLinks.address("javascript:alert(1)"), "a script isn't an address");
    eq(null, PdfLinks.address("file:///sdcard/x"), "nor is a file");
    eq("https://www.a.org/b%20c", PdfLinks.address(" www.a.org/b c"), "an address without https");
    eq("mailto:a@b.c", PdfLinks.address("MAILTO:a@b.c"), "a mail address");
    System.out.println(bad == 0 ? "ALL GOOD" : bad + " FAILED");
    if (bad > 0) System.exit(1);
  }
}
