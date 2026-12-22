package com.ev.folio;

/** Notes and plain text books (3.2.2): headings in a text file, line breaks and addresses in a note. */
public class NT {
  static int bad = 0;
  static void ok(boolean c, String what) { if (!c) bad++; System.out.println((c ? "ok   " : "FAIL ") + what); }
  static boolean head(String s) { return TextHead.HEAD.matcher(s).matches(); }
  static void md(String in, String want) { String got = Md.inline(in); ok(got.equals(want), in + (got.equals(want) ? "" : " -> " + got)); }

  public static void main(String[] a) {
    for (String s : new String[]{"Chapter 1", "CHAPTER XIV.", "Chapter Seven", "chapter twenty-one", "Chapter Twenty One: The Fog", "Part Two", "Part the First", "PART I", "Book IV. Of Law",
        "Section A", "Letter 4", "Letter 1. To Mrs. Saville", "I", "XII.", "xc", "Prologue", "Epilogue", "Chapter 3 \u2014 Home", "Part B: After", "Chapter One Hundred"}) {
      ok(head(s), "heading: " + s);
      ok(TextHead.CUT.matcher(s).matches(), "  and was one before");
    }
    for (String s : new String[]{"Part of me wanted to leave.", "Did", "Mild", "Mix", "Civil", "Part civil, part not.", "Letter writing was dead.", "Book me a room.", "Section leaders stood up.", "Part a little, then stop.", "Chapter and verse.", ""})
      ok(!head(s), "a sentence: " + s);

    md("one<br>two<BR/>three<br />", "one<br>two<br>three<br>");
    md("`<br>` stays", "<code>&lt;br&gt;</code> stays");
    md("a \\<br> b", "a \\&lt;br&gt; b");
    md("[Mercury](https://en.wikipedia.org/wiki/Mercury_(planet)) is hot", "<a href=\"https://en.wikipedia.org/wiki/Mercury_(planet)\">Mercury</a> is hot");
    md("([x](http://a.b/c))", "(<a href=\"http://a.b/c\">x</a>)");
    md("[x](http://a.b/c) and [y](http://d.e/f_(g)_h \"title\")", "<a href=\"http://a.b/c\">x</a> and <a href=\"http://d.e/f_(g)_h\">y</a>");
    md("![pic](a_(1).png)", "<img src=\"a_(1).png\" alt=\"pic\">");
    md("[x](http://a.b/(c)", "<a href=\"http://a.b/(c\">x</a>");
    long t = System.nanoTime();
    Md.inline("[x](" + new String(new char[20000]).replace("\0", "a") + "(");
    ok(System.nanoTime() - t < 2_000_000_000L, "an address that never ends is no trap");
    System.out.println(bad == 0 ? "all passed" : bad + " failed");
    if (bad > 0) System.exit(1);
  }
}
