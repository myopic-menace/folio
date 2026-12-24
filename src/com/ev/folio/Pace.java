package com.ev.folio;

/**
 * How fast this book is being read, learned from the pages themselves, and how long the rest will take. The measure is the
 * reader's own (bytes of a chapter file, pages of a PDF): only the pace per book matters. Pure Java (test/NT.java).
 */
final class Pace {
    /** Per minute, and from how many pages it was learned. */
    double rate;
    int seen;
    private double at = Double.NaN;
    private long since;

    /** "rate:seen", as it is kept between openings. */
    Pace(String kept) {
        try { String[] a = kept.split(":"); double r = Double.parseDouble(a[0]); int n = Integer.parseInt(a[1]); if (r > 0 && n > 0) { rate = r; seen = n; } } catch (Exception ignored) {}
    }

    String keep() { return (float) rate + ":" + seen; }

    /** The screen went off, a chapter was jumped to, a sheet covers the page: what follows starts afresh. */
    void stop() { at = Double.NaN; }

    /** The place on the screen now, how much of it one page holds, and the time in milliseconds. True when something was learned. */
    boolean at(double where, double page, long now) {
        if (page <= 0) return false;
        double moved = where - at;
        if (Double.isNaN(at) || moved < 0 || moved > page * 2.5) { at = where; since = now; return false; }
        if (moved < page * 0.7) return false;
        double min = (now - since) / 60000.0;
        at = where; since = now;
        // a page flicked past or left open over coffee says nothing about reading
        double perPage = min / (moved / page);
        if (perPage < 0.05 || perPage > 6) return false;
        double r = moved / min;
        if (seen >= 5) r = Math.max(rate / 3, Math.min(rate * 3, r));
        seen++;
        // time per page is what adds up, so that is what is averaged
        double w = Math.max(1.0 / seen, 0.06), slow = rate > 0 ? 1 / rate : 1 / r;
        rate = 1 / (slow + (1 / r - slow) * w);
        return true;
    }

    /** Minutes for that much, or -1 while too few pages were read to tell. */
    int minutes(double rest) { return seen < 5 || rate <= 0 ? -1 : (int) Math.max(1, Math.round(rest / rate)); }

    /** "12 min", "2 h 10 min"; longer times are rounded, the pace isn't known to the minute. */
    static String say(int min) {
        if (min < 58) return (min < 20 ? min : Math.round(min / 5f) * 5) + " min";
        int r = min < 60 ? 60 : min < 180 ? Math.round(min / 10f) * 10 : Math.round(min / 30f) * 30;
        if (r >= 600) return Math.round(r / 60f) + " h";
        return r / 60 + " h" + (r % 60 == 0 ? "" : " " + r % 60 + " min");
    }
}
