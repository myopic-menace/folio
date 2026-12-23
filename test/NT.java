package com.ev.folio;

/** Notes and plain text books (3.2.2): headings in a text file, line breaks and addresses in a note. */
public class NT {
  static int bad = 0;
  static void ok(boolean c, String what) { if (!c) bad++; System.out.println((c ? "ok   " : "FAIL ") + what); }
  static boolean head(String s) { return TextHead.HEAD.matcher(s).matches(); }
  static void md(String in, String want) { String got = Md.inline(in); ok(got.equals(want), in + (got.equals(want) ? "" : " -> " + got)); }

  static void css(String in, String want) { String got = BookCss.css(in); ok(got.equals(want), in + (got.equals(want) ? "" : " -> " + got)); }
  static void html(String in, String want) { String got = BookCss.html(in); ok(got.equals(want), in + (got.equals(want) ? "" : " -> " + got)); }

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
    css("p{color:#000 !important;margin:0 !important}", "p{color:#000 ;margin:0 !important}");
    css(".a{background-color : white!important}.b{border-color:red !important}", ".a{background-color : white}.b{border-color:red !important}");
    css("a{background:url(\"x.png\") no-repeat ! IMPORTANT}", "a{background:url(\"x.png\") no-repeat }");
    css("a{color:red}b{font-weight:bold !important}", "a{color:red}b{font-weight:bold !important}");
    html("<p style=\"color:#000 !important\">color: red !important</p>", "<p style=\"color:#000 \">color: red !important</p>");
    html("<style type='text/css'>\np > a{color:#000 !important}</style><b>x</b>", "<style type='text/css'>\np > a{color:#000 }</style><b>x</b>");

    // a text file whose lines were cut at 72, longer than the 400 lines the old rule looked at
    StringBuilder book = new StringBuilder();
    String words = "It was a truth the whole village had long acknowledged that nobody who came by the late train would stay for supper";
    String[] w = words.split(" ");
    java.util.List<String> paras = new java.util.ArrayList<>();
    for (int p = 0; p < 200; p++) {
      StringBuilder line = new StringBuilder(), para = new StringBuilder();
      for (int i = 0; i < 40 + p % 37; i++) {
        String x = w[(i * 7 + p) % w.length];
        if (line.length() > 0 && line.length() + 1 + x.length() > 72) { para.append(line).append('\n'); line.setLength(0); }
        if (line.length() > 0) line.append(' ');
        line.append(x);
      }
      paras.add(para.append(line).toString());
      book.append(paras.get(p)).append("\n\n");
    }
    int width = TextHead.width(book.toString());
    ok(width >= 68 && width <= 72, "a long book cut at 72: " + width);
    boolean joined = true;
    for (String p : paras) if (TextHead.flow(p, width).indexOf('\n') >= 0) joined = false;
    ok(joined, "every paragraph is whole again");
    String verse = "Tyger Tyger, burning bright,\nIn the forests of the night;\nWhat immortal hand or eye,\nCould frame thy fearful symmetry?";
    ok(TextHead.flow(verse, width).equals(verse), "a poem inside it keeps its lines");
    StringBuilder poems = new StringBuilder();
    for (int i = 0; i < 60; i++) poems.append(verse).append("\n\n");
    ok(TextHead.width(poems.toString()) == 0, "a book of poems has no cut lines");
    StringBuilder own = new StringBuilder();
    for (int i = 0; i < 300; i++) own.append(paras.get(i % 200).replace('\n', ' ')).append('\n');
    ok(TextHead.width(own.toString()) == 0, "one line for each paragraph stays that way");
    ok(TextHead.flow("  " + paras.get(1) + "\n   " + paras.get(2), width).split("\n").length == 2, "a paragraph that only starts further in stays its own");

    long t = System.nanoTime();
    Md.inline("[x](" + new String(new char[20000]).replace("\0", "a") + "(");
    ok(System.nanoTime() - t < 2_000_000_000L, "an address that never ends is no trap");
    System.out.println(bad == 0 ? "all passed" : bad + " failed");
    if (bad > 0) System.exit(1);
  }
}
