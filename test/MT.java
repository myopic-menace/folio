package com.ev.folio;
import java.util.*;
/** Book matching: duplicates and backup restore (2.5.1). Run: java -cp /tmp/ft com.ev.folio.MT */
public class MT { static int bad = 0;
  static void ok(boolean c, String what) { if (!c) { bad++; System.out.println("FAIL " + what); } else System.out.println("ok   " + what); }
  static BookMatch.Cand c(String n, String f, long s, long s0) { return new BookMatch.Cand(n, f, s, s0); }
  /** 2.5's backup key: original file name and the current size. */
  static String oldKey(String n, long s) { return n + "|" + s; }
  public static void main(String[] a) {
    long orig = 812_345, optimized = 640_221;
    // An imported EPUB is optimized (size changes); the same original is shared to Folio again.
    ok(!oldKey("Dune.epub", orig).equals(oldKey("Dune.epub", optimized)), "2.5 bug shown: original no longer matches its optimized copy");
    ok(BookMatch.sameFile("Dune.epub", orig, "Dune.epub", optimized, orig), "re-shared original is the same book");
    ok(BookMatch.sameFile("Dune.epub", optimized, "Dune.epub", optimized, orig), "the optimized file is the same book");
    ok(!BookMatch.sameFile("Dune.epub", 5, "Dune.epub", optimized, orig), "a different file with the same name is not");
    ok(!BookMatch.sameFile("Emma.epub", orig, "Dune.epub", optimized, orig), "a different name is not");

    // Backup made on 2.5 after the optimize (entry has only the optimized size); reinstall; original imported again.
    List<BookMatch.Cand> books = Arrays.asList(c("Dune.epub", "epub", orig, orig));
    List<BookMatch.Cand> entries = Arrays.asList(c("Dune.epub", "epub", optimized, 0));
    ok(BookMatch.assign(books, entries)[0] == 0, "2.5 backup finds the re-imported original");
    // Backup made on 2.5.1 (entry knows both sizes)
    entries = Arrays.asList(c("Dune.epub", "epub", optimized, orig));
    ok(BookMatch.assign(books, entries)[0] == 0, "2.5.1 backup finds it by the original size");
    // Linked folder holds the optimized file: matches by current size
    books = Arrays.asList(c("Dune.epub", "epub", optimized, optimized));
    ok(BookMatch.assign(books, entries)[0] == 0, "linked optimized file matches");

    // Guards: never guess when it is ambiguous
    books = Arrays.asList(c("book.epub", "epub", 100, 100), c("book.epub", "epub", 200, 200));
    entries = Arrays.asList(c("book.epub", "epub", 300, 0));
    ok(BookMatch.assign(books, entries)[0] == -1, "two books with one name: no guess");
    books = Arrays.asList(c("book.epub", "epub", 100, 100));
    entries = Arrays.asList(c("book.epub", "epub", 300, 0), c("book.epub", "epub", 400, 0));
    int[] r = BookMatch.assign(books, entries);
    ok(r[0] == -1 && r[1] == -1, "two entries with one name: no guess");
    books = Arrays.asList(c("Notes", "pdf", 100, 100));
    entries = Arrays.asList(c("Notes", "epub", 300, 0));
    ok(BookMatch.assign(books, entries)[0] == -1, "different format: no guess");
    // exact matches win and each book is used once
    books = Arrays.asList(c("a.epub", "epub", 1, 1), c("b.epub", "epub", 2, 2));
    entries = Arrays.asList(c("b.epub", "epub", 2, 0), c("a.epub", "epub", 1, 0));
    r = BookMatch.assign(books, entries);
    ok(r[0] == 1 && r[1] == 0, "exact matches pair up");
    if (bad > 0) { System.out.println(bad + " failed"); System.exit(1); }
    System.out.println("all passed");
  }
}
