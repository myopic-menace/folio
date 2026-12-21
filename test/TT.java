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
    List<TextIndex.Hit> l = TextIndex.find(t, TextIndex.lower(t), q, 0, 10, TextIndex.breaks(html));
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
    TextIndex.Hit h = first(html, "second start");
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
    eq("Plain Title", PdfOutline.title(pdf("/Info 3 0 R", cat, pages, b("<< /Title (Plain Title) /Author (X) >>"))), "PDF title");
    eq("Näïve “Café” Ωμέγα", PdfOutline.title(pdf("/Info 3 0 R", cat, pages, utf16Title("Näïve “Café” Ωμέγα"))), "PDF title in other letters");
    eq("Brackets (and) more", PdfOutline.title(pdf("/Info 3 0 R", cat, pages, b("<< /Title (Brackets \\(and\\) more) >>"))), "PDF title with brackets");
    eq(null, PdfOutline.title(pdf("", cat, pages)), "no title");
    eq(null, PdfOutline.title(pdf("/Info 3 0 R /Encrypt 4 0 R", cat, pages, b("<< /Title (\u0091\u00e7garbled) >>"), b("<< /Filter /Standard >>"))), "a locked PDF gives none, not garbled letters");
    // a page or bookmark called something is not the document's title
    eq(null, PdfOutline.title(pdf("", cat, pages, b("<< /Title (Figure 3) /Parent 9 0 R >>"))), "a bookmark's name isn't taken for the title");
    File junk = File.createTempFile("folio-tt", ".pdf"); junk.deleteOnExit();
    Files.write(junk.toPath(), b("not a pdf at all"));
    eq(null, PdfOutline.title(junk), "a file that isn't a PDF");
    System.out.println(bad == 0 ? "ALL GOOD" : bad + " FAILED");
    if (bad > 0) System.exit(1);
  }
}
