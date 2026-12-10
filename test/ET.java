package com.ev.folio;
import java.io.*; import java.nio.file.*; import java.util.*;
public class ET { public static void main(String[] a) throws Exception {
  File in = new File(a[0]), out = new File(a[1]);
  EpubWriter.Edit e = new EpubWriter.Edit();
  String opf; try (EpubPkg p = new EpubPkg(in)) { opf = p.opf; }
  OpfMeta old = OpfMeta.read(opf);
  System.out.println("READ title=" + old.title + " | authors=" + old.authorLine() + " / " + old.authorSort() + " | series=" + old.series + " #" + old.seriesIndex + " | year=" + old.year + " | isbn=" + old.isbn + " | pub=" + old.publisher + " | lang=" + old.language + " | subj=" + old.subjects + " | desc=" + (old.description.length() > 60 ? old.description.substring(0, 60) + "…" : old.description));
  if (a[2].equals("meta")) {
    OpfMeta n = old.copy();
    n.title = "A New Title & More"; n.authors.clear(); n.authors.add(new String[]{"Mary Shelley", "Shelley, Mary"}); n.authors.add(new String[]{"Percy B. Shelley", ""});
    n.series = "My Series"; n.seriesIndex = 3; n.year = "1818"; n.isbn = "9780141439471"; n.publisher = "Folio Press"; n.language = "en-GB";
    n.description = "First paragraph <with> symbols.\n\nSecond paragraph."; n.subjects.clear(); n.subjects.add("Fiction"); n.subjects.add("Gothic");
    e.old = old; e.now = n;
  } else { e.cover = Files.readAllBytes(Paths.get(a[3])); }
  EpubWriter.write(in, out, e);
  try (EpubPkg p = new EpubPkg(out)) { OpfMeta m = OpfMeta.read(p.opf);
    System.out.println("BACK title=" + m.title + " | authors=" + m.authorLine() + " / " + m.authorSort() + " | series=" + m.series + " #" + m.seriesIndex + " | year=" + m.year + " | isbn=" + m.isbn + " | pub=" + m.publisher + " | lang=" + m.language + " | subj=" + m.subjects + " | desc=" + m.description.replace("\n", "\\n"));
    EpubPkg.Item c = p.coverItem(); System.out.println("cover item: " + (c == null ? null : c.path + " " + c.type + " [" + c.props + "]") + "  spine0=" + p.item(p.spine().get(0)[0]).path); }
  System.out.println("validate: " + EpubOptimizer.validate(out));
} }
