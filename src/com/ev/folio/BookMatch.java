package com.ev.folio;

import java.util.*;

/**
 * Tells when a file is a book already in the library, and which backup entry belongs to which book.
 * Pure Java (tested on a computer, test/MT.java).
 *
 * A book is known by its original file name and size. Folio's own changes (Optimize, edits, a new
 * cover) change the size of its copy, so the size the file had when it came in is kept as well
 * (srcSize): before 2.5.1 a re-shared original was added a second time, and a backup made after an
 * optimize never found its book again after a reinstall.
 */
public final class BookMatch {
    private BookMatch() {}

    /** One side of a match: a book in the library, or an entry in a backup. */
    public static final class Cand {
        public final String name, fmt;
        public final long size, srcSize;
        public Cand(String name, String fmt, long size, long srcSize) {
            this.name = name == null ? "" : name; this.fmt = fmt == null ? "" : fmt; this.size = size; this.srcSize = srcSize;
        }
        boolean sizeMatches(Cand o) {
            return (size > 0 && (size == o.size || size == o.srcSize)) || (srcSize > 0 && (srcSize == o.size || srcSize == o.srcSize));
        }
    }

    /** Whether a file (name, size) is this book: its current file, or the file it came from. */
    public static boolean sameFile(String name, long size, String srcName, long bookSize, long bookSrcSize) {
        if (name == null || !name.equals(srcName) || size <= 0) return false;
        return size == bookSize || (bookSrcSize > 0 && size == bookSrcSize);
    }

    /**
     * Pairs backup entries with library books. First by name and either size; then, for what is
     * left, by name and format when exactly one entry and exactly one book have that name (sizes
     * changed on both sides, e.g. a backup made after an optimize and an original imported again).
     * @return for each entry the index of its book, or -1 (it waits for its file)
     */
    public static int[] assign(List<Cand> books, List<Cand> entries) {
        int[] out = new int[entries.size()];
        Arrays.fill(out, -1);
        boolean[] taken = new boolean[books.size()];
        for (int e = 0; e < entries.size(); e++) {
            Cand en = entries.get(e);
            for (int b = 0; b < books.size(); b++) {
                Cand bk = books.get(b);
                if (!taken[b] && !en.name.isEmpty() && en.name.equals(bk.name) && en.sizeMatches(bk)) { out[e] = b; taken[b] = true; break; }
            }
        }
        for (int e = 0; e < entries.size(); e++) {
            if (out[e] >= 0) continue;
            Cand en = entries.get(e);
            if (en.name.isEmpty()) continue;
            int others = 0;
            for (int k = 0; k < entries.size(); k++) if (k != e && out[k] < 0 && same(entries.get(k), en)) others++;
            if (others > 0) continue;
            int hit = -1, hits = 0;
            for (int b = 0; b < books.size(); b++) if (same(books.get(b), en)) { hits++; if (!taken[b]) hit = b; }
            if (hits == 1 && hit >= 0) { out[e] = hit; taken[hit] = true; }
        }
        return out;
    }

    private static boolean same(Cand a, Cand b) { return a.name.equals(b.name) && a.fmt.equals(b.fmt); }
}
