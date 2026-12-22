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

    // 3.2.2: a restore keeps what was waiting for its files, unless the backup has that book
    List<BookMatch.Cand> had = Arrays.asList(c("a.epub", "epub", 1, 1), c("b.pdf", "pdf", 2, 2));
    ok(BookMatch.unmatched(had, Arrays.asList(c("a.epub", "epub", 1, 0), c("z.pdf", "pdf", 9, 9))).equals(Arrays.asList(1)), "only the waiting book the backup lacks stays");
    ok(BookMatch.unmatched(had, new ArrayList<BookMatch.Cand>()).size() == 2, "an empty backup loses nothing");

    // 3.2.2: a renamed file keeps its place
    BookMatch.Stamp x = new BookMatch.Stamp("F", "pdf", 500, 1000), y = new BookMatch.Stamp("F", "pdf", 501, 1000);
    ok(BookMatch.renamed(Arrays.asList(y, x), Arrays.asList(x))[0] == 1, "a renamed file is found by size and time");
    ok(BookMatch.renamed(Arrays.asList(x, x), Arrays.asList(x))[0] == -1, "two it could have been: no guess");
    r = BookMatch.renamed(Arrays.asList(x), Arrays.asList(x, x));
    ok(r[0] == -1 && r[1] == -1, "two it could be now: no guess");
    ok(BookMatch.renamed(Arrays.asList(x), Arrays.asList(new BookMatch.Stamp("G", "pdf", 500, 1000)))[0] == -1, "another folder: no guess");
    BookMatch.Stamp no = new BookMatch.Stamp("F", "pdf", 500, 0);
    ok(BookMatch.renamed(Arrays.asList(no), Arrays.asList(no))[0] == -1, "no time given: no guess");
    if (bad > 0) { System.out.println(bad + " failed"); System.exit(1); }
    System.out.println("all passed");
  }
}
