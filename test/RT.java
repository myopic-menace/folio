package com.ev.folio;
import java.io.*;
public class RT { public static void main(String[] a) throws Exception {
  for (String f : a) { try (Epub e = new Epub(new File(f))) {
    System.out.println(new File(f).getName() + ": title=" + e.title + " | author=" + e.author + " | series=" + e.series + " #" + e.seriesIndex + " | pages=" + e.spine.size() + " | first=" + e.spine.get(0).path + " | contents=" + e.toc.size() + " | cover=" + e.coverPath);
    int bad = 0; for (Epub.Toc t : e.toc) if (t.spine < 0) bad++; if (bad > 0) System.out.println("   !! " + bad + " contents entries don't resolve");
  } catch (Throwable t) { System.out.println(new File(f).getName() + ": FAILED " + t); } }
} }
