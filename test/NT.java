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

    for (String s : new String[]{"Chapter 1.\nMr. Sherlock Holmes", "CHAPTER II\nThe Curse\nof the Baskervilles", "I.\nThe Fog", "Letter 4\n\"To Mrs. Saville\""})
      ok(TextHead.titled(s), "number and name: " + s.replace("\n", " / "));
    for (String s : new String[]{"Chapter 1", "I\ndid it.", "I\nDid it.", "Chapter 1\n" + "A very long line that is plainly the start of the story and not the name of a chapter.", "The Fog\nChapter 1"})
      ok(!TextHead.titled(s), "not a number and name: " + s.replace("\n", " / "));
    for (String s : new String[]{"MR. SHERLOCK HOLMES", "THE CURSE OF THE BASKERVILLES", "CHAPTER 1: THE FOG"}) ok(TextHead.capitals(s), "capitals: " + s);
    for (String s : new String[]{"THE END", "WHAT, NOW,", "He said NO", "A. 1", "*****", "NO"}) ok(!TextHead.capitals(s), "not a chapter in capitals: " + s);
    String far = new String(new char[4000]).replace('\0', 'x');
    ok(TextHead.byCapitals("ONE NAME\n" + far + "\nTWO NAMES\n" + far), "chapters named in capitals only");
    ok(!TextHead.byCapitals("ONE NAME\nshort\nTWO NAMES\nshort"), "a sign in capitals is no chapter");
    ok(!TextHead.byCapitals("Chapter 1\nLOUD NAME\n" + far + "\nOTHER NAME\n" + far), "nor where chapters are numbered");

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
    // ---- 3.4.1
    md("`\\d+\\.\\*` and \\*not\\* and \\`no code\\`", "<code>\\d+\\.\\*</code> and *not* and `no code`");
    md("[**Bold** and `code`](a.md) [[Page|an *alias*]]", "<a href=\"a.md\"><strong>Bold</strong> and <code>code</code></a> <span class=\"wikilink\">an <em>alias</em></span>");
    md("![[pic.png|300]] [[Page|300 days]]", "<span class=\"wikilink\">\u21b3 pic.png</span> <span class=\"wikilink\">300 days</span>");
    md("snake__case__name and __bold__", "snake__case__name and <strong>bold</strong>");
    md("***both*** **a** *b*", "<strong><em>both</em></strong> <strong>a</strong> <em>b</em>".replace("<strong><em>both</em></strong>", Md.inline("***both***")));
    ok(Md.inline("***both***").matches("<(strong|em)><(strong|em)>both</\\2></\\1>"), "bold and italic close in the right order: " + Md.inline("***both***"));
    String u = "<a href=\"https://a.org/x?b=1&amp;c=2\">https://a.org/x?b=1&amp;c=2</a>";
    md("<https://a.org/x?b=1&c=2>", u);
    md("(https://a.org/x?b=1&c=2), \"https://a.org/x?b=1&c=2\".", "(" + u + "), &quot;" + u + "&quot;.");
    md("**https://a.org** https://a.org/Mercury_(planet)). https://", "<strong><a href=\"https://a.org\">https://a.org</a></strong> <a href=\"https://a.org/Mercury_(planet)\">https://a.org/Mercury_(planet)</a>). https://");
    java.util.List<String> o = new java.util.ArrayList<>();
    Md m = Md.parse("# C#\n\n## The `snake_case` [guide](https://a.org/x_y) ##\n\nWords first:\n| a | b |\n|---|---|\n| 1 | 2 |\n\na | b\n---\n\nx\n\n| c |\n---\n| 3 |\n", o);
    String doc = o.get(0);
    ok(m.headings.get(0).text.equals("C#") && m.headings.get(0).id.equals("c") && "C#".equals(m.title), "# C# keeps its sign, and its id: " + m.headings.get(0).text);
    ok(m.headings.get(1).text.equals("The snake_case guide") && m.headings.get(1).id.equals("the-snakecase-guide-https-a-org-xy"), "a heading's title in the contents has words only: " + m.headings.get(1).text + " " + m.headings.get(1).id);
    ok(doc.contains("<p>Words first:</p>") && doc.contains("<td>1</td><td>2</td>"), "a table right after a line of text");
    ok(m.headings.size() == 3 && m.headings.get(2).text.equals("a | b") && doc.contains("<th>c</th>"), "a line with a bar over --- is a heading, one column in bars is a table");
    // ---- 3.4.8: how fast a book is read
    Pace p = new Pace("");
    long at = 0;
    p.at(0, 1000, at);
    for (int i = 1; i <= 4; i++) p.at(i * 1000, 1000, at += 60000);
    ok(p.minutes(10000) == -1, "four pages are too few to tell");
    for (int i = 5; i <= 20; i++) p.at(i * 1000, 1000, at += 60000);
    ok(p.minutes(10000) == 10, "a page a minute: ten pages, ten minutes: " + p.minutes(10000));
    p.at(21000, 1000, at += 1000); p.at(22000, 1000, at += 3600000);
    ok(p.minutes(10000) == 10, "a page flicked past and an hour away don't count: " + p.minutes(10000));
    p.at(90000, 1000, at += 60000); p.at(91000, 1000, at += 60000);
    ok(p.minutes(10000) == 10, "a jump isn't reading: " + p.minutes(10000));
    ok(new Pace(p.keep()).minutes(10000) == 10 && new Pace("x").minutes(1) == -1 && new Pace(null).seen == 0, "the pace is kept between openings");
    ok(Pace.say(12).equals("12 min") && Pace.say(43).equals("45 min") && Pace.say(58).equals("1 h") && Pace.say(52).equals("50 min") && Pace.say(60).equals("1 h") && Pace.say(131).equals("2 h 10 min") && Pace.say(1000).equals("17 h"), "times in words: " + Pace.say(58) + ", " + Pace.say(131) + ", " + Pace.say(1000));
    System.out.println(bad == 0 ? "all passed" : bad + " failed");
    if (bad > 0) System.exit(1);
  }
}
