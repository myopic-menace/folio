package com.ev.folio;

import java.util.List;
import java.util.Locale;

/** Fiction vs nonfiction from a book's subject tags (dc:subject, Calibre tags, BISAC). Pure Java for tests. */
final class Genre {
    private Genre() {}

    static final String FICTION = "fiction", NONFICTION = "nonfiction";

    static final String[] FIC = {
        "fantasy", "science fiction", "sci-fi", "scifi", "sf & fantasy", "thriller", "mystery", "mysteries", "romance",
        "horror", "novel", "novels", "novella", "short stories", "short story", "literary", "dystopia", "dystopian",
        "crime fiction", "detective", "adventure", "historical fiction", "graphic novel", "paranormal", "suspense",
        "fairy tale", "fairy tales", "space opera", "cyberpunk", "steampunk", "litrpg", "epic", "urban fantasy",
        "fables", "westerns", "western", "humorous fiction", "magical realism", "speculative", "chick lit", "new adult"
    };
    static final String[] NON = {
        "biography", "biographies", "autobiography", "memoir", "memoirs", "history", "self-help", "self help",
        "business", "economics", "psychology", "philosophy", "science", "religion", "politics", "political science",
        "cooking", "cookbook", "cookbooks", "health", "fitness", "travel", "true crime", "essays", "reference",
        "education", "computers", "programming", "mathematics", "math", "nature", "parenting", "finance",
        "personal finance", "sociology", "social science", "law", "medical", "medicine", "language arts",
        "study aids", "technology", "engineering", "spirituality", "personal growth", "productivity", "leadership",
        "management", "investing", "gardening", "crafts", "hobbies", "sports", "pets", "home", "architecture",
        "design", "photography", "music", "art", "current events", "journalism", "nutrition", "diet", "how-to",
        "textbook", "textbooks", "guide", "guides", "manual", "military history", "world history", "astronomy",
        "physics", "chemistry", "biology", "anthropology", "archaeology", "linguistics", "writing"
    };

    /** "fiction", "nonfiction", or null when the tags don't say. */
    static String classify(List<String> subjects) {
        if (subjects == null || subjects.isEmpty()) return null;
        int f = 0, n = 0;
        for (String raw : subjects) {
            if (raw == null) continue;
            String s = raw.toLowerCase(Locale.ROOT).trim();
            if (s.isEmpty()) continue;
            // explicit labels first ("Nonfiction" also contains "fiction")
            if (s.contains("nonfiction") || s.contains("non-fiction") || s.contains("non fiction")) { n += 4; continue; }
            if (s.contains("fiction")) { f += 4; continue; }   // "Fiction", "FICTION / Fantasy", "Science Fiction", "Juvenile Fiction"
            // BISAC heads that aren't fiction are nonfiction ("HISTORY / Military", "BUSINESS & ECONOMICS / ...")
            boolean bisac = s.contains(" / ");
            String head = bisac ? s.substring(0, s.indexOf(" / ")).trim() : s;
            int hf = score(head, FIC), hn = score(head, NON);
            if (bisac && hf == 0) { n += 3; continue; }
            if (!bisac && hf == 0 && hn == 0) { hf = score(s, FIC); hn = score(s, NON); }
            f += hf; n += hn;
        }
        if (f == 0 && n == 0) return null;
        if (f > n) return FICTION;
        if (n > f) return NONFICTION;
        return null;
    }

    /** 2 for a whole-tag match, 1 for a word inside a longer tag. */
    static int score(String s, String[] words) {
        int best = 0;
        for (String w : words) {
            if (s.equals(w)) return 2;
            if (containsWord(s, w)) best = 1;
        }
        return best;
    }

    static boolean containsWord(String s, String w) {
        int i = s.indexOf(w);
        while (i >= 0) {
            boolean l = i == 0 || !Character.isLetter(s.charAt(i - 1));
            int e = i + w.length();
            boolean r = e >= s.length() || !Character.isLetter(s.charAt(e));
            if (l && r) return true;
            i = s.indexOf(w, i + 1);
        }
        return false;
    }

    static String label(String g) { return FICTION.equals(g) ? "Fiction" : NONFICTION.equals(g) ? "Nonfiction" : null; }
}
