package com.ev.folio;
public class ST { public static void main(String[] a) {
  String head = "<package version=\"3.0\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>T</dc:title>";
  String[] cases = {
    "<meta property=\"belongs-to-collection\" id=\"c1\">Holy Books</meta><meta refines=\"#c1\" property=\"collection-type\">set</meta><meta refines=\"#c1\" property=\"group-position\">3</meta>",
    "<meta property=\"belongs-to-collection\" id=\"c1\">A Set</meta><meta refines=\"#c1\" property=\"collection-type\">set</meta><meta property=\"belongs-to-collection\" id=\"c2\">Real Series</meta><meta refines=\"#c2\" property=\"collection-type\">series</meta><meta refines=\"#c2\" property=\"group-position\">2</meta>",
    "<meta property=\"belongs-to-collection\">No Id</meta>",
    "<meta content=\"Cal\" name=\"calibre:series\"/><meta content=\"4.0\" name=\"calibre:series_index\"/><meta property=\"belongs-to-collection\" id=\"c1\">Other</meta>",
    "" };
  for (String c : cases) { OpfMeta m = OpfMeta.read(head + c + "</metadata></package>"); System.out.println("series=[" + m.series + "] #" + m.seriesIndex); }
  // replacing a series that was read from a "set" collection removes that collection
  String opf = head + cases[0] + "</metadata></package>";
  OpfMeta old = OpfMeta.read(opf), now = old.copy(); now.series = "Sacred"; now.seriesIndex = 1;
  String out = OpfMeta.write(opf, old, now);
  System.out.println(out.contains("Holy Books") ? "FAIL old collection left" : "old collection replaced"); OpfMeta r = OpfMeta.read(out); System.out.println("after: [" + r.series + "] #" + r.seriesIndex);
} }
