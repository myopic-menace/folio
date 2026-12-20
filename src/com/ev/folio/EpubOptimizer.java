package com.ev.folio;

import java.io.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Cleans up an EPUB: junk pages, cover page first, contents list, oversized images, metadata, unused files.
 * Conservative by design: anything it isn't sure about is left alone, badly built books are only flagged,
 * and the result must pass {@link #validate} or the original is kept. Pure Java (images go through {@link Images}).
 */
final class EpubOptimizer {
    private EpubOptimizer() {}

    /**
     * 3 (Folio 2.9): books it used to turn away get the steps that are safe for them, broken packages are repaired,
     * pictures and drawings are packed without losing anything. 2 (Folio 2.6): repairs pages that aren't valid XHTML,
     * smarter pictures, unused fonts, fixed sizes, dark-mode line art, idle spans.
     */
    static final int VERSION = 3;
    static final int MAX_W = 1600, MAX_H = 2560, MAX_BYTES = 300 * 1024, JPEG_Q = 85;
    /** A re-encode is kept only when it saves at least this share and this many bytes (unless the picture had to be scaled down). */
    static final double MIN_SAVING = 0.15;
    static final int MIN_SAVING_BYTES = 16 * 1024, TRY_BYTES = 96 * 1024;
    /** A JPEG saved at this quality or lower can't get 15% smaller at quality 85, so it isn't tried. */
    static final int TRY_QUALITY = 90;
    /** Largest picture (in pixels) re-packed losslessly (a page-sized picture; its pixels are held twice while it is checked). */
    static final int MAX_PACK_PIXELS = 4_200_000;
    static final int F = Xh.F;

    /** Platform image work (Android bitmaps on the phone, ImageIO in tests). */
    interface Images {
        /** Re-encodes to fit inside maxW×maxH (never upscales): JPEG at the given quality, or PNG. Null if it can't. */
        byte[] recode(byte[] src, int maxW, int maxH, boolean jpeg, int quality);
        /** True when a PNG really has see-through pixels. */
        boolean usesAlpha(byte[] src);
        /** {@link EpubTune#look} of the decoded picture (sampled down is fine), or null. */
        int[] look(byte[] src);
        /** Every pixel as stored (ARGB, not premultiplied, no colour conversion), size in wh[0]×wh[1]; null if it can't. */
        int[] pixels(byte[] src, int[] wh);
    }

    /** Where a run is, for the progress card, and whether to stop. */
    interface Progress {
        /** what: the step in plain words; done: 0–1 through this book. */
        void at(String what, float done);
        boolean stopped();
    }

    static final class Options {
        String fileName;        // for "Series [N] Title"
        Boolean fiction;        // null = decide from the book's subjects
        boolean force;          // run even if the book carries the "already optimized" marker
        Progress progress;      // may be null
    }

    /** Thrown inside a run when the progress says stop: nothing is written. */
    static final class Stopped extends RuntimeException { Stopped() { super("stopped"); } }

    static final class Report {
        boolean changed, skipped, stopped;
        String attention, failure;
        final List<String> pages = new ArrayList<>();
        int watermarks, tocFixed, images, dropped, entities, links;
        int repaired, fonts, sizes, spans, ink, stripped;
        // 2.9
        int names, caseFixed, missing, pictPages, encodings, types, svgs, packed, kobo;
        boolean container;
        boolean tocRebuilt;
        long imageSaved, before, after, fontSaved, stripSaved, svgSaved, packSaved, ms;
        String cover;
        final List<String> meta = new ArrayList<>();
        /** What was left as it was in a book that is fixed-layout, one long page, without contents, or partly broken. */
        final List<String> left = new ArrayList<>();

        /** Short human summary, one line per kind of change. */
        List<String> lines() {
            List<String> l = new ArrayList<>();
            if (attention != null) { l.add("Needs attention: " + attention); return l; }
            if (failure != null) { l.add("Kept the original: " + failure); return l; }
            if (stopped) { l.add("Stopped before it finished: the book wasn't changed"); return l; }
            if (skipped) { l.add("Already optimized"); return l; }
            // repairs first: they are what makes a badly built book open properly
            if (container) l.add("Added the missing file that tells reading apps where the book starts");
            if (names > 0) l.add("Fixed " + n(names, "file name") + " written with Windows backslashes");
            if (caseFixed > 0) l.add("Fixed " + n(caseFixed, "link") + " to files whose names had the wrong capitals");
            if (missing > 0) l.add("Removed " + n(missing, "missing page") + " from the reading order");
            if (pictPages > 0) l.add("Put " + n(pictPages, "picture") + " from the reading order on " + (pictPages == 1 ? "a page of its own" : "pages of their own"));
            if (encodings > 0) l.add("Fixed the text encoding of " + n(encodings, "file") + " (accents and quotes show properly)");
            if (types > 0) l.add("Corrected the file type of " + n(types, "file"));
            if (!pages.isEmpty()) l.add("Removed " + pages.size() + (pages.size() == 1 ? " page: " : " pages: ") + join(pages));
            if (watermarks > 0) l.add("Removed " + watermarks + " site watermark" + (watermarks == 1 ? "" : "s"));
            if (cover != null) l.add(cover);
            if (tocRebuilt) l.add("Contents list rebuilt from the chapter headings");
            else if (tocFixed > 0) l.add("Contents list: " + tocFixed + (tocFixed == 1 ? " entry fixed" : " entries fixed"));
            if (repaired > 0) l.add("Repaired " + repaired + (repaired == 1 ? " page that wasn't" : " pages that weren't") + " valid XHTML");
            if (images > 0) l.add(images + (images == 1 ? " image" : " images") + " shrunk" + (imageSaved > 0 ? " (saved " + size(imageSaved) + ")" : ""));
            if (packed > 0) l.add("Packed " + n(packed, "picture") + " tighter without changing a pixel (saved " + size(packSaved) + ")");
            // no "(saved …)": drawings are text that the book's zip squeezes anyway, so the raw saving overstates it
            if (svgs > 0) l.add("Tidied " + n(svgs, "drawing") + " without changing how " + (svgs == 1 ? "it looks" : "they look"));
            if (stripped > 0) l.add("Removed camera and editing data from " + stripped + (stripped == 1 ? " picture" : " pictures") + " (saved " + size(stripSaved) + ")");
            if (fonts > 0) l.add("Removed " + fonts + " unused font" + (fonts == 1 ? "" : "s") + " (saved " + size(fontSaved) + ")");
            if (ink > 0) l.add(ink + (ink == 1 ? " line drawing" : " line drawings") + " made readable in dark themes");
            if (sizes > 0) l.add(sizes + " fixed text size" + (sizes == 1 ? "" : "s") + " now follow" + (sizes == 1 ? "s" : "") + " your text size setting");
            if (spans > 0) l.add("Removed " + spans + " empty formatting wrapper" + (spans == 1 ? "" : "s") + " (lighter pages)");
            if (kobo > 0) l.add("Removed Kobo's " + kobo + " sentence marker" + (kobo == 1 ? "" : "s") + " (lighter pages)");
            for (String m : meta) l.add(m);
            if (dropped > 0) l.add("Dropped " + dropped + " unused file" + (dropped == 1 ? "" : "s"));
            if (links > 0) l.add("Unlinked " + links + " dead link" + (links == 1 ? "" : "s") + " in the text");
            if (entities > 0) l.add("Fixed invalid characters in " + entities + " page" + (entities == 1 ? "" : "s"));
            boolean any = !l.isEmpty();
            if (!any) l.add("Already clean — nothing to change");
            for (String s : left) l.add("Left as is: " + s);
            if (any && after > 0 && before > 0 && after != before) l.add("Size: " + size(before) + " → " + size(after));
            return l;
        }

        static String n(int k, String what) { return k + " " + what + (k == 1 ? "" : "s"); }

        static String join(List<String> a) {
            Map<String, Integer> n = new LinkedHashMap<>();
            for (String s : a) n.put(s, n.containsKey(s) ? n.get(s) + 1 : 1);
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, Integer> e : n.entrySet()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(e.getKey().toLowerCase(Locale.ROOT));
                if (e.getValue() > 1) sb.append(" ×").append(e.getValue());
            }
            return sb.toString();
        }

        static String size(long b) {
            if (b >= 1024 * 1024) return String.format(Locale.US, "%.1f MB", b / 1048576.0);
            return Math.max(1, b / 1024) + " KB";
        }
    }

    /** One page of the reading order. */
    static final class Doc {
        String id, path, html, text, lower, stem, secId;
        int words;
        boolean linear;
        /** Too damaged to repair: left exactly as it was (only links to renamed pictures are updated). */
        boolean frozen;
        Set<String> types;
        Set<String> imgs = new LinkedHashSet<>();
    }

    static final class Entry {
        String label = "", path, frag;
        final List<Entry> kids = new ArrayList<>();
    }

    /**
     * What a run leaves alone in this book. Books that 2.8 turned away ("Can't optimize") now get every step
     * that is safe for them instead.
     */
    static final class Limits {
        /** Pages are laid out at fixed sizes (fixed-layout, or text placed like a PDF): sizes, picture dimensions and the pages themselves stay. */
        boolean fixedLayout;
        /** The whole book is one long page: no junk pages to find, nothing to rebuild a contents list from. */
        boolean onePage;
        /** No contents list at all (Ev's rule from 1.8: flag it, don't make one up). */
        boolean noToc;
    }

    // =====================================================================================
    static Report run(File in, File out, Options o, Images img) {
        long t0 = System.currentTimeMillis();
        Report r = new Report();
        r.before = in.length();
        EpubPkg p;
        try { p = new EpubPkg(in); } catch (Throwable t) { r.failure = "this isn't a readable EPUB"; return r; }
        try {
            if (!o.force && marker(p.opf) >= VERSION) { r.skipped = true; return r; }
            String drm = drm(p);
            if (drm != null) { r.attention = drm; return r; }
            at(o, "Reading the book", 0.02f);
            r.names = p.fixedNames;
            r.container = p.containerFixed;
            fixMediaTypes(p, r);
            fixPathCase(p, r);
            dropMissingPages(p, r);
            wrapSpinePictures(p, r);
            List<Doc> docs = new ArrayList<>();
            String bad = loadSpine(p, docs, r, p.frozen);
            if (bad != null) { r.attention = bad; return r; }
            at(o, "Repairing pages", 0.08f);
            // pages outside the reading order (contents page…) get the same character fix and repair
            Set<String> inSpine = new HashSet<>();
            for (Doc d : docs) inSpine.add(d.path);
            for (EpubPkg.Item it : p.items()) {
                if (!it.xhtml() || !p.exists(it.path) || inSpine.contains(it.path)) continue;
                String s = p.read(it.path);
                if (s != null && Xh.UNKNOWN.equals(p.charset(it.path))) { p.frozen.add(it.path); continue; }
                if (s == null || Xh.wellFormed(s) == null) continue;
                String fx = Xh.fixEntities(s);
                if (Xh.wellFormed(fx) == null) { p.put(it.path, fx); r.entities++; continue; }
                String rx = XhtmlRepair.repair(s);
                if (rx != null && XhtmlRepair.words(rx).equals(XhtmlRepair.words(s))) { p.put(it.path, rx); r.repaired++; }
                else p.frozen.add(it.path);
            }
            fixEncodings(p, r);
            Entry navTree = null, ncxTree = null;
            EpubPkg.Item nav = p.navItem(), ncx = p.ncxItem();
            if (nav != null && p.read(nav.path) != null && !p.frozen.contains(nav.path)) navTree = parseNav(Xh.fixEntities(p.read(nav.path)), Xh.dirOf(nav.path));
            if (ncx != null && p.read(ncx.path) != null) ncxTree = parseNcx(Xh.fixEntities(p.read(ncx.path)), Xh.dirOf(ncx.path));
            Limits lim = limits(p, docs, navTree, ncxTree, r);
            check(o);

            OpfMeta meta = OpfMeta.read(p.opf);
            boolean fiction = o.fiction != null ? o.fiction : Genre.FICTION.equals(Genre.classify(meta.subjects));

            // junk pages are matched against the tidied title and author names
            at(o, "Looking for junk pages", 0.12f);
            OpfMeta tidy = meta.copy();
            tidy.title = cleanTitle(meta.title, meta.authors);
            tidy.authors.clear();
            for (String[] au : meta.authors) for (String nm : splitAuthors(au[0])) tidy.authors.add(new String[]{cleanName(nm), ""});
            if (!lim.fixedLayout && !lim.onePage) removeJunk(p, docs, tidy, r);
            long[] fz = EpubTune.unusedFonts(p);
            r.fonts = (int) fz[0]; r.fontSaved = fz[1];
            deadLinks(p, docs, r);
            if (!lim.fixedLayout) stripWatermarks(p, docs, r);
            check(o);
            at(o, "Cover and contents", 0.16f);
            ensureCoverPage(p, docs, r, lim.fixedLayout);
            rebuildToc(p, docs, navTree, ncxTree, meta, fiction, r);
            dropUnused(p, r);
            check(o);
            if (img != null) shrinkImages(p, r, img, lim, o);
            at(o, "Text and formatting", 0.86f);
            if (!lim.fixedLayout) {
                r.sizes = EpubTune.fixedSizes(p);
                int[] ks = EpubTune.idleSpans(p);
                r.spans = ks[0]; r.kobo = ks[1];
            }
            EpubTune.koboScripts(p);
            tidyMetadata(p, meta, o, r);
            dropUnused(p, r);
            check(o);

            if (!p.changed()) return r;
            if (!p.opf.contains("folio:optimized")) p.opf = EpubWriter.insertMeta(p.opf, "<meta name=\"folio:optimized\" content=\"" + VERSION + "\"/>");
            else if (marker(p.opf) < VERSION) p.opf = MARKER.matcher(p.opf).replaceFirst("$1" + VERSION + "$3");
            at(o, "Saving", 0.9f);
            p.save(out);
            check(o);
            at(o, "Checking the result", 0.96f);
            List<String> problems = validate(out, p.frozen, !lim.noToc);
            if (!problems.isEmpty()) {
                out.delete();
                r.failure = "the cleaned-up book failed its check (" + problems.get(0) + ")";
                return r;
            }
            r.changed = true;
            r.after = out.length();
            return r;
        } catch (Stopped s) {
            out.delete();
            r.stopped = true;
            return r;
        } catch (Throwable t) {
            out.delete();
            if (System.getProperty("folio.debug") != null) t.printStackTrace();
            r.failure = "something unexpected in this book (" + t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage()) + ")";
            return r;
        } finally {
            p.close();
            r.ms = System.currentTimeMillis() - t0;
        }
    }

    static void at(Options o, String what, float done) { if (o.progress != null) { o.progress.at(what, done); check(o); } }
    static void check(Options o) { if (o.progress != null && o.progress.stopped()) throw new Stopped(); }

    static final Pattern MARKER = Pattern.compile("(<meta\\b[^>]*name\\s*=\\s*[\"']folio:optimized[\"'][^>]*content\\s*=\\s*[\"'])(\\d*)([\"'])", F);

    /** Optimizer version recorded in the book (0 = never optimized, 1 for a marker without a number). */
    static int marker(String opf) {
        if (opf == null || !opf.contains("folio:optimized")) return 0;
        Matcher m = MARKER.matcher(opf);
        if (!m.find()) return 1;
        try { return Math.max(1, Integer.parseInt(m.group(2))); } catch (NumberFormatException e) { return 1; }
    }

    // ---------------- needs attention ----------------
    static String drm(EpubPkg p) {
        if (p.exists("META-INF/rights.xml") || p.exists("META-INF/sinf.xml")) return "it is DRM-protected";
        if (p.exists("META-INF/encryption.xml")) {
            String e = p.read("META-INF/encryption.xml");
            if (e != null) {
                Matcher m = Pattern.compile("Algorithm\\s*=\\s*[\"']([^\"']+)[\"']", F).matcher(e);
                while (m.find()) {
                    String a = m.group(1);
                    if (!a.contains("idpf.org/2008/embedding") && !a.contains("ns.adobe.com/pdf/enc#RC")) return "it is DRM-protected";
                }
            }
        }
        return null;
    }

    /** Loads the reading order; returns a reason when the book is too broken to touch. */
    static String loadSpine(EpubPkg p, List<Doc> docs, Report r) { return loadSpine(p, docs, r, null); }

    /**
     * Loads the reading order. With frozen (Optimize), a page that can't be repaired is kept as it is and named
     * in frozen; without it (cover swap), such a page stops the work. Returns a reason when there is nothing to work on.
     */
    static String loadSpine(EpubPkg p, List<Doc> docs, Report r, Set<String> frozen) {
        List<String[]> spine = p.spine();
        if (spine.isEmpty()) return "it has no reading order";
        for (String[] s : spine) {
            EpubPkg.Item it = p.item(s[0]);
            if (it == null) continue;                    // dangling itemref: dropped later
            if (!it.xhtml()) continue;
            String html = p.read(it.path);
            if (html == null) {
                if (frozen == null) return "a page is missing from the file (" + Xh.baseName(it.path) + ")";
                continue;
            }
            if (frozen != null && Xh.UNKNOWN.equals(p.charset(it.path))) {
                // text in an encoding that can't be told: any change would garble it for good
                frozen.add(it.path);
                Doc d = new Doc();
                d.id = it.id; d.path = it.path; d.linear = !"no".equalsIgnoreCase(s[1]); d.frozen = true;
                d.html = html;
                analyse(d);
                docs.add(d);
                continue;
            }
            String fixed = Xh.fixEntities(html);
            if (!fixed.equals(html)) {
                // only keep the fix if the page was actually broken by those entities
                if (Xh.wellFormed(html) != null && Xh.wellFormed(fixed) == null) { p.put(it.path, fixed); html = fixed; r.entities++; }
            }
            Doc d = new Doc();
            d.id = it.id; d.path = it.path; d.linear = !"no".equalsIgnoreCase(s[1]);
            String wf = Xh.wellFormed(html);
            if (wf != null) {
                // read it the way a browser would and write it back as proper XHTML (the words stay exactly the same)
                String rx = XhtmlRepair.repair(html);
                if (rx == null || !XhtmlRepair.words(rx).equals(XhtmlRepair.words(html))) {
                    if (frozen == null) return "a page isn't valid XHTML and couldn't be repaired (" + Xh.baseName(it.path) + ")";
                    frozen.add(it.path);
                    d.frozen = true;
                } else {
                    p.put(it.path, rx);
                    html = rx;
                    r.repaired++;
                }
            }
            d.html = html;
            analyse(d);
            docs.add(d);
        }
        if (docs.isEmpty()) return "it has no readable pages";
        return null;
    }

    static final Pattern IMG_TAG = Pattern.compile("<(?:img|image)\\b[^>]*>", F);

    static void analyse(Doc d) {
        d.text = Xh.text(d.html);
        d.words = Xh.words(d.text);
        // only short pages are ever read for junk; a long page keeps just its word count (memory on huge books)
        if (d.words > 700) d.text = "";
        d.lower = d.text.toLowerCase(Locale.ROOT);
        d.types = Xh.types(d.html);
        d.secId = norm(Xh.firstSectionId(d.html));
        d.stem = norm(Xh.stem(d.path));
        d.imgs.clear();
        String dir = Xh.dirOf(d.path);
        Matcher m = IMG_TAG.matcher(d.html);
        while (m.find()) {
            String src = Xh.attr(m.group(), "src");
            if (src == null) src = Xh.attr(m.group(), "xlink:href");
            if (src == null) src = Xh.attr(m.group(), "href");
            String t = src == null ? null : Xh.target(dir, src);
            if (t != null) d.imgs.add(t);
        }
    }

    static String norm(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", ""); }

    static final Pattern FIXED_LAYOUT = Pattern.compile("rendition:layout[\"']?\\s*>\\s*pre-paginated", F);
    static final Pattern ABSOLUTE = Pattern.compile("position\\s*:\\s*absolute", F);

    /** What must be left alone in this book, with a line for the report for each. */
    static Limits limits(EpubPkg p, List<Doc> docs, Entry navTree, Entry ncxTree, Report r) {
        Limits lim = new Limits();
        String disp = p.read("META-INF/com.apple.ibooks.display-options.xml");
        if (FIXED_LAYOUT.matcher(p.opf).find() || (disp != null && Pattern.compile("name\\s*=\\s*[\"']fixed-layout[\"']\\s*>\\s*true", F).matcher(disp).find())) {
            lim.fixedLayout = true;
            r.left.add("this is a fixed-layout book, so its pages, picture sizes and layout stay as they are");
        }
        int abs = 0, big = 0, biggest = 0, total = 0;
        for (Doc d : docs) {
            Matcher m = ABSOLUTE.matcher(d.html);
            while (m.find()) abs++;
            if (d.words > 200) big++;
            biggest = Math.max(biggest, d.html.length());
            total += d.words;
        }
        for (EpubPkg.Item it : p.items()) {
            if (!it.type.equals("text/css")) continue;
            String css = p.read(it.path);
            if (css == null) continue;
            Matcher m = ABSOLUTE.matcher(css);
            while (m.find()) abs++;
        }
        if (!lim.fixedLayout && abs > 40 && abs > docs.size() * 2) {
            lim.fixedLayout = true;
            r.left.add("its text is placed at fixed spots, like a PDF, so its layout and picture sizes stay as they are");
        }
        int entries = Math.max(count(navTree), count(ncxTree));
        if (big <= 1 && biggest > 300 * 1024 && total > 5000) {
            lim.onePage = true;
            r.left.add("the whole book is one long page; Folio leaves it in one piece, so it may open slowly");
        }
        if (entries == 0) {
            lim.noToc = true;
            r.left.add("it has no contents list; Folio's contents shows its sections instead");
        }
        List<String> odd = new ArrayList<>(), broken = new ArrayList<>();
        for (String f : p.frozen) (Xh.UNKNOWN.equals(p.charset(f)) ? odd : broken).add(f);
        if (!broken.isEmpty()) {
            boolean one = broken.size() == 1;
            r.left.add(Report.n(broken.size(), "page") + " too damaged to repair safely, so " + (one ? "it stays" : "they stay") + " as " + (one ? "it was" : "they were") + " (" + names(broken) + ")");
        }
        if (!odd.isEmpty()) {
            boolean one = odd.size() == 1;
            r.left.add(Report.n(odd.size(), "page") + " in a text encoding Folio can't recognise, so " + (one ? "it stays" : "they stay") + " as " + (one ? "it was" : "they were") + " (" + names(odd) + ")");
        }
        return lim;
    }

    /** Up to three file names, then "…". */
    static String names(List<String> paths) {
        StringBuilder sb = new StringBuilder();
        int k = 0;
        for (String f : paths) {
            if (k++ == 3) { sb.append(", …"); break; }
            if (sb.length() > 0) sb.append(", ");
            sb.append(Xh.baseName(f));
        }
        return sb.toString();
    }

    static int count(Entry t) {
        if (t == null) return 0;
        int n = 0;
        for (Entry k : t.kids) n += 1 + count(k);
        return n;
    }

    // ---------------- package repairs (2.9) ----------------
    /** media-type a file should have, from its name (null: leave it to the bytes or as it is). */
    static String typeByName(String path) {
        String x = path.toLowerCase(Locale.ROOT);
        if (x.matches(".*\\.x?html?$")) return "application/xhtml+xml";
        if (x.endsWith(".css")) return "text/css";
        if (x.endsWith(".ncx")) return "application/x-dtbncx+xml";
        if (x.endsWith(".svg")) return "image/svg+xml";
        return null;
    }

    /** The picture type a file name says (null for anything else). */
    static String typeByExtension(String path) {
        String x = path.toLowerCase(Locale.ROOT);
        if (x.endsWith(".jpg") || x.endsWith(".jpeg") || x.endsWith(".jpe")) return "image/jpeg";
        if (x.endsWith(".png")) return "image/png";
        if (x.endsWith(".gif")) return "image/gif";
        if (x.endsWith(".webp")) return "image/webp";
        return null;
    }

    /**
     * Pages listed as text/html, stylesheets as text/plain, pictures as image/jpg or application/octet-stream:
     * other apps skip or refuse such files, and Optimize couldn't see them as pictures. Each gets the type its
     * name or (for pictures) its bytes say.
     */
    static void fixMediaTypes(EpubPkg p, Report r) {
        for (EpubPkg.Item it : p.items()) {
            String real = p.exists(it.path) ? it.path : p.findCase(it.path);     // its name may have the wrong capitals (fixed next)
            if (real == null || it.has("nav") && it.type.equals("application/xhtml+xml")) continue;
            String t = it.type, want = null;
            boolean vague = t.isEmpty() || t.contains("octet-stream") || t.equals("text/plain") || t.equals("text/xml") || t.equals("application/xml") || t.equals("text/html");
            String byName = typeByName(it.path);
            if (byName != null) {
                if (!t.equals(byName) && (vague || (byName.equals("text/css") && t.startsWith("text/")))) want = byName;
            } else if (vague || t.equals("image/jpg") || t.equals("image/pjpeg") || t.equals("image/x-png") || t.startsWith("image/") && !t.contains("svg") && !t.equals(typeByExtension(it.path))) {
                // only pictures whose listed type is vague or disagrees with their name are read to see what they are
                String sniffed = null;
                try {
                    ImageInfo info = ImageInfo.of(p.bytes(real));
                    if (info.type != null) sniffed = "image/" + info.type;
                } catch (IOException ignored) {}
                if (sniffed != null && !sniffed.equals(t)) want = sniffed;
            }
            if (want == null) continue;
            String tag = it.tag.replaceAll("(?i)(\\bmedia-type\\s*=\\s*)(\"[^\"]*\"|'[^']*')", "$1\"" + want + "\"");
            if (tag.equals(it.tag)) tag = it.tag.replaceFirst("\\s*/?>$", " media-type=\"" + want + "\"" + (it.tag.trim().endsWith("/>") ? "/>" : ">"));
            p.opf = p.opf.replace(it.tag, tag);
            r.types++;
        }
    }

    /**
     * Links whose file name differs from the real one only in capitals ("Text/Chapter1.xhtml" for text/chapter1.xhtml),
     * which happen when a book is made on a computer that ignores case. The package list and every link are set
     * to the real name.
     */
    static void fixPathCase(final EpubPkg p, Report r) {
        final Set<String> fixed = new HashSet<>();
        for (EpubPkg.Item it : p.items()) {
            if (p.exists(it.path)) continue;
            String real = p.findCase(it.path);
            if (real == null) continue;
            String tag = it.tag.replaceAll("(?i)(\\bhref\\s*=\\s*)(\"[^\"]*\"|'[^']*')", "$1\"" + Matcher.quoteReplacement(Xh.escA(Xh.relative(p.opfDir, real))) + "\"");
            p.opf = p.opf.replace(it.tag, tag);
            fixed.add(it.path);
        }
        Xh.Remap map = new Xh.Remap() { public String map(String path) {
            if (p.exists(path)) return null;
            String real = p.findCase(path);
            if (real != null) fixed.add(path);
            return real;
        } };
        p.opf = Xh.remap(p.opf, p.opfDir, map);
        // only files that have such a link are rewritten (reading every link of a book of big drawings takes long)
        for (EpubPkg.Item it : p.items()) {
            if (!(it.xhtml() || it.type.equals("text/css") || it.type.equals("application/x-dtbncx+xml") || it.type.equals("image/svg+xml"))) continue;
            boolean needs = false;
            for (String t : p.refs(it.path)) if (!p.exists(t) && p.findCase(t) != null) { needs = true; break; }
            if (!needs) continue;
            String s = p.read(it.path);
            String n = Xh.remap(s, Xh.dirOf(it.path), map);
            if (!n.equals(s)) p.put(it.path, n);
        }
        r.caseFixed = fixed.size();
    }

    /** A page listed in the reading order whose file isn't in the book: dropped from the list (the reader would show an error page). */
    static void dropMissingPages(EpubPkg p, Report r) {
        for (String[] s : p.spine()) {
            EpubPkg.Item it = p.item(s[0]);
            if (it == null || p.exists(it.path)) continue;
            p.removeItem(it.id);
            r.missing++;
        }
    }

    /** A picture listed straight in the reading order (no page around it) gets a page, as with the cover. */
    static void wrapSpinePictures(final EpubPkg p, Report r) throws IOException {
        final Map<String, String> pageOf = new HashMap<>();
        for (String[] s : p.spine()) {
            EpubPkg.Item it = p.item(s[0]);
            if (it == null || !it.image() || it.type.contains("svg") || !p.exists(it.path) || pageOf.containsKey(it.path)) continue;
            ImageInfo info = ImageInfo.of(p.bytes(it.path));
            String path = p.uniquePath(p.opfDir + "folio-" + Xh.stem(it.path).replaceAll("[^\\w.-]+", "-") + ".xhtml");
            String id = p.uniqueId("folio-page-" + it.id);
            p.put(path, coverPageHtml(p.v3, Xh.relative(Xh.dirOf(path), it.path), info.w, info.h, false));
            p.addItem(id, path, "application/xhtml+xml", p.v3 && info.w > 0 && info.h > 0 ? "svg" : null);
            p.opf = Pattern.compile("(<(?:[\\w-]+:)?itemref\\b[^>]*\\bidref\\s*=\\s*[\"'])" + Pattern.quote(it.id) + "([\"'])", F).matcher(p.opf).replaceAll("$1" + Matcher.quoteReplacement(id) + "$2");
            pageOf.put(it.path, path);
            r.pictPages++;
        }
        if (pageOf.isEmpty()) return;
        // contents entries that opened the picture now open its page
        Xh.Remap map = new Xh.Remap() { public String map(String x) { return pageOf.get(x); } };
        for (EpubPkg.Item it : new EpubPkg.Item[]{p.navItem(), p.ncxItem()}) {
            if (it == null) continue;
            String s = p.read(it.path);
            if (s != null) { String n = Xh.remap(s, Xh.dirOf(it.path), map); if (!n.equals(s)) p.put(it.path, n); }
        }
    }

    /**
     * Pages and stylesheets written in an old encoding (Windows-1252, Latin-1, UTF-16) are written again as UTF-8:
     * many apps, Folio's reader among them, read every page as UTF-8, so their accents and quotes came out as "�".
     */
    static void fixEncodings(EpubPkg p, Report r) {
        for (EpubPkg.Item it : p.items()) {
            boolean textual = it.xhtml() || it.type.equals("text/css") || it.type.contains("ncx") || it.type.contains("svg");
            if (!textual || !p.exists(it.path) || p.frozen.contains(it.path)) continue;
            String cs = p.charset(it.path);
            if (cs == null || cs.equals("UTF-8") || cs.equals("US-ASCII")) continue;
            p.rewrite(it.path);
            r.encodings++;
        }
    }

    // ---------------- junk pages ----------------
    static final Pattern WATERMARK = Pattern.compile(
            "oceanofpdf|ocean\\s*of\\s*pdf|z-?library|z-?lib\\.|zlibrary|1lib\\.|b-ok\\.|libgen|library\\s+genesis|pdfdrive|annas-archive|anna.s\\s+archive|bookzz|bookfi\\.|ebook3000|epub\\.pub|freebookspot|ebookbike|booksvooks",
            Pattern.CASE_INSENSITIVE);

    static void removeJunk(EpubPkg p, List<Doc> docs, OpfMeta meta, Report r) {
        EpubPkg.Item cover = p.coverItem();
        String coverPath = cover == null ? null : cover.path;
        EpubPkg.Item nav = p.navItem();
        List<Doc> junk = new ArrayList<>();
        List<String> kinds = new ArrayList<>();
        List<Boolean> explicit = new ArrayList<>();
        int total = 0;
        for (Doc d : docs) total += d.words;
        for (Doc d : docs) {
            if (nav != null && d.path.equals(nav.path)) continue;
            if (isCoverPage(p, d, coverPath)) continue;
            boolean[] ex = new boolean[1];
            String k = junkKind(d, meta, coverPath, ex);
            if (k != null) { junk.add(d); kinds.add(k); explicit.add(ex[0]); }
        }
        // sanity: guesses must stay a small share of the book
        int guessed = 0;
        for (int i = 0; i < junk.size(); i++) if (!explicit.get(i)) guessed += junk.get(i).words;
        if (total > 0 && guessed > total * 0.2) {
            for (int i = junk.size() - 1; i >= 0; i--) if (!explicit.get(i)) { junk.remove(i); kinds.remove(i); explicit.remove(i); }
        }
        if (junk.size() >= docs.size()) return;
        if (junk.isEmpty()) return;
        Set<String> gone = new HashSet<>();
        for (int i = 0; i < junk.size(); i++) {
            Doc d = junk.get(i);
            gone.add(d.path);
            p.removeItem(d.id);
            p.remove(d.path);
            docs.remove(d);
            r.pages.add(kinds.get(i));
        }
        // guide entries and in-text links that pointed at them
        Matcher g = Pattern.compile("[ \\t]*<(?:[\\w-]+:)?reference\\b[^>]*?/?>(?:\\s*</(?:[\\w-]+:)?reference\\s*>)?[ \\t]*\\r?\\n?", F).matcher(p.opf);
        StringBuffer sb = new StringBuffer();
        while (g.find()) {
            String href = Xh.attr(g.group(), "href");
            String t = href == null ? null : Xh.target(p.opfDir, href);
            g.appendReplacement(sb, Matcher.quoteReplacement(t != null && gone.contains(t) ? "" : g.group()));
        }
        g.appendTail(sb);
        p.opf = sb.toString().replaceAll("(?is)[ \\t]*<(?:[\\w-]+:)?guide\\b[^>]*>\\s*</(?:[\\w-]+:)?guide\\s*>[ \\t]*\\r?\\n?", "");
        for (Doc d : docs) {
            if (d.frozen) continue;
            String h = unlink(d.html, Xh.dirOf(d.path), gone);
            if (!h.equals(d.html)) { d.html = h; p.put(d.path, h); }
        }
    }

    /** Links in the text that point at pages which aren't in the book lose their link (the words stay). */
    static void deadLinks(EpubPkg p, List<Doc> docs, Report r) {
        for (Doc d : docs) {
            if (d.frozen) continue;
            String dir = Xh.dirOf(d.path);
            Set<String> dead = new HashSet<>();
            Matcher m = Pattern.compile("<a\\b[^>]*>", F).matcher(d.html);
            while (m.find()) {
                String href = Xh.attr(m.group(), "href");
                String t = href == null ? null : Xh.target(dir, href);
                if (t != null && !p.exists(t)) dead.add(t);
            }
            if (dead.isEmpty()) continue;
            String h = unlink(d.html, dir, dead);
            if (h.equals(d.html) || Xh.wellFormed(h) != null) continue;
            d.html = h;
            p.put(d.path, h);
            r.links += dead.size();
        }
    }

        /** Anchors to removed pages lose their link (a list item or paragraph holding only that link goes entirely). */
    static String unlink(String html, String dir, Set<String> gone) {
        Matcher m = Pattern.compile("<a\\b([^>]*)>(.*?)</a\\s*>", F).matcher(html);
        StringBuffer sb = new StringBuffer();
        boolean any = false;
        while (m.find()) {
            String href = Xh.attr("<a" + m.group(1) + ">", "href");
            String t = href == null ? null : Xh.target(dir, href);
            if (t == null || !gone.contains(t)) { m.appendReplacement(sb, Matcher.quoteReplacement(m.group())); continue; }
            m.appendReplacement(sb, Matcher.quoteReplacement("<span data-folio-gone=\"1\">" + m.group(2) + "</span>"));
            any = true;
        }
        if (!any) return html;
        m.appendTail(sb);
        String s = sb.toString();
        s = s.replaceAll("(?is)[ \\t]*<(li|p)\\b[^>]*>\\s*<span data-folio-gone=\"1\">[^<]{0,300}</span>\\s*</\\1\\s*>[ \\t]*\\r?\\n?", "");
        return s.replace(" data-folio-gone=\"1\"", "");
    }

    static boolean isCoverPage(EpubPkg p, Doc d, String coverPath) {
        if (d.words > 12) return false;
        if (coverPath != null && d.imgs.contains(coverPath)) return true;
        if (d.imgs.isEmpty()) return false;
        if (d.types.contains("cover")) return true;
        if (d.stem.equals("cover") || d.stem.equals("coverpage") || d.stem.equals("cov") || d.stem.equals("cvi")) return true;
        Matcher g = Pattern.compile("<(?:[\\w-]+:)?reference\\b[^>]*>", F).matcher(p.opf);
        while (g.find()) {
            if (!"cover".equalsIgnoreCase(Xh.attr(g.group(), "type"))) continue;
            String href = Xh.attr(g.group(), "href");
            if (href != null && d.path.equals(Xh.target(p.opfDir, href))) return true;
        }
        return false;
    }

    static boolean nameIs(Doc d, String re) { return d.stem.matches(re) || d.secId.matches(re); }

    /** What kind of junk a page is, or null to keep it. explicit[0] is set when the book itself tags it. */
    static String junkKind(Doc d, OpfMeta meta, String coverPath, boolean[] explicit) {
        Set<String> t = d.types;
        explicit[0] = true;
        if (t.contains("titlepage")) return "Title page";
        if (t.contains("halftitlepage") || t.contains("halftitle")) return "Half-title";
        if (t.contains("imprint")) return "Imprint";
        if (t.contains("colophon")) return "Colophon";
        if (t.contains("copyright-page")) return d.stem.contains("uncopyright") ? "Uncopyright" : "Copyright page";
        if (t.contains("dedication")) return "Dedication";
        // the details page Calibre adds when converting (title, author, tags, blurb): Folio's book sheet shows all of it
        if (d.words <= 2000 && (d.stem.equals("jacket") || d.html.contains("calibre_jacket") || d.html.contains("cbj_banner"))) return "Calibre jacket";
        explicit[0] = false;
        int w = d.words;
        String tl = d.lower;
        // never guess on a page with real reading in it
        if (w > 700) return null;
        if (w <= 60 && WATERMARK.matcher(tl).find()) return "Site watermark";
        // by file name or section id
        if (w <= 80 && nameIs(d, "(title|titlepage|titlepg|tp|ttl|maintitle|booktitle|fulltitle|titlepagee?)")) {
            if (d.imgs.isEmpty() || w <= 80) return "Title page";
        }
        if (w <= 40 && nameIs(d, "(halftitle|halftitlepage|ht|htp|halftitlepg|half)")) return "Half-title";
        if (nameIs(d, "(imprint)") && w <= 700) return "Imprint";
        if (nameIs(d, "(colophon)") && w <= 700) return "Colophon";
        if (nameIs(d, "(uncopyright)") && w <= 700) return "Uncopyright";
        if (nameIs(d, "(copyright|copyrightpage|copyrightpg|cop|cpy|crt|legal|rights|insertedcopyright|copyrightnotice)") && w <= 700) return "Copyright page";
        if (nameIs(d, "(dedication|ded|dedi|dedicate|dedicationpage)") && w <= 150) return "Dedication";
        if (nameIs(d, "(alsoby|alsobyauthor|alsobytheauthor|otherbooks|othertitles|booksby|bytheauthor|bythesameauthor|backlist|adcard|cardpage|ad|ads|advert|advertisement|advertisements|promo|backad|frontad|bmad|fmad)") && w <= 600) {
            return d.stem.startsWith("also") || d.stem.contains("by") || d.stem.contains("other") ? "Also by" : "Advertisement";
        }
        if (nameIs(d, "(newsletter|signup|subscribe|mailinglist|joinus|newslettersignup)") && w <= 300) return "Newsletter sign-up";
        // by content
        int c = 0;
        if (tl.contains("all rights reserved")) c += 2;
        if (Pattern.compile("copyright\\s*(©|\\(c\\)|\\d{4})|©\\s*\\d{4}|©\\s*copyright").matcher(tl).find()) c += 2;
        if (tl.contains("isbn")) c++;
        if (tl.contains("library of congress")) c++;
        if (Pattern.compile("first published|first edition|published by|printed in|published in (the )?(united|great)").matcher(tl).find()) c++;
        if (Pattern.compile("no part of this (book|publication|work)").matcher(tl).find()) c += 2;
        if (tl.contains("this is a work of fiction") || tl.contains("this book is a work of fiction")) c++;
        if (Pattern.compile("cover (design|art|illustration|photograph)|jacket (design|art)").matcher(tl).find()) c++;
        if (c >= 3 && w <= 700) return "Copyright page";
        if (c >= 2 && w <= 250) return "Copyright page";
        String head = d.text.length() > 160 ? d.text.substring(0, 160).toLowerCase(Locale.ROOT) : tl;
        if (w <= 600 && Pattern.compile("^\\W*(also by|other (books|titles|novels|works) by|books by|novels by|titles by|by the same author|also available|more (books |novels )?(from|by)|also from)\\b").matcher(head).find()) return "Also by";
        if (w <= 250 && Pattern.compile("newsletter|sign up|signup|subscribe|mailing list").matcher(tl).find()
                && Pattern.compile("https?:|www\\.|\\.com|click|join|visit|receive|exclusive").matcher(tl).find()) return "Newsletter sign-up";
        if (w <= 200 && Pattern.compile("discover (more|your next)|visit us (at|online)|follow us on|find us on|like us on facebook|thank you for (buying|downloading|purchasing) this|we hope you enjoyed (reading )?this (book|ebook)|want more\\?").matcher(tl).find()) return "Publisher ad";
        String h = Xh.firstHeading(d.html);
        if (h != null && w <= 150 && h.trim().equalsIgnoreCase("dedication")) return "Dedication";
        // title / half-title pages recognised by what they say
        String title = normText(meta.title);
        if (!title.isEmpty() && w <= 40) {
            String body = normText(d.text);
            if (body.equals(title)) return "Half-title";
            if (body.contains(title)) {
                String rest = body.replace(title, " ");
                boolean author = false;
                for (String[] a : meta.authors) {
                    String an = normText(a[0]);
                    if (!an.isEmpty() && rest.contains(an)) { author = true; rest = rest.replace(an, " "); }
                }
                String pub = normText(meta.publisher);
                if (!pub.isEmpty()) rest = rest.replace(pub, " ");
                if (author && Xh.words(rest) <= 10) return "Title page";
            }
        }
        return null;
    }

    static String normText(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim(); }

    /** Removes short paragraphs that are only a download site's stamp. */
    static void stripWatermarks(EpubPkg p, List<Doc> docs, Report r) {
        Pattern open = Pattern.compile("<(p|div|h[1-6]|li|span)\\b[^>]*>", F);
        Pattern anyBlock = Pattern.compile("<(?:p|div|h[1-6]|li|section|table|ul|ol|body)\\b", F);
        for (Doc d : docs) {
            if (d.frozen) continue;
            String h = d.html;
            Matcher w = WATERMARK.matcher(h);
            int n = 0, from = 0;
            while (w.find(from)) {
                from = w.end();
                // the innermost block that holds this stamp: nearest opening tag before it…
                int os = -1, oe = -1;
                String tag = null;
                Matcher o = open.matcher(h);
                o.region(Math.max(0, w.start() - 1500), w.start());
                while (o.find()) { os = o.start(); oe = o.end(); tag = o.group(1); }
                if (tag == null) continue;
                // …and its closing tag after it, with no other block starting in between
                Matcher c = Pattern.compile("</" + tag + "\\s*>", Pattern.CASE_INSENSITIVE).matcher(h);
                if (!c.find(w.end()) || c.start() - oe > 1500) continue;
                String inner = h.substring(oe, c.start());
                if (anyBlock.matcher(inner).find()) continue;
                if (h.substring(os, oe).contains("/>")) continue;
                if (Xh.words(Xh.strip(inner)) > 25) continue;
                int end = c.end();
                // take the line break that followed it too
                while (end < h.length() && (h.charAt(end) == ' ' || h.charAt(end) == '\t')) end++;
                if (end < h.length() && h.charAt(end) == '\r') end++;
                if (end < h.length() && h.charAt(end) == '\n') end++;
                String cut = h.substring(0, os) + h.substring(end);
                if (Xh.wellFormed(cut) != null) continue;      // leave it rather than break the page
                h = cut;
                from = os;
                w = WATERMARK.matcher(h);
                n++;
            }
            if (n == 0) continue;
            d.html = h;
            p.put(d.path, h);
            analyse(d);
            r.watermarks += n;
        }
    }

    // ---------------- cover page ----------------
    static void ensureCoverPage(EpubPkg p, List<Doc> docs, Report r) throws IOException { ensureCoverPage(p, docs, r, false); }

    /** pagesFixed (a fixed-layout book): only label the cover picture, never add or move a page. */
    static void ensureCoverPage(EpubPkg p, List<Doc> docs, Report r, boolean pagesFixed) throws IOException {
        EpubPkg.Item cover = p.coverItem();
        if (cover == null || !p.exists(cover.path)) {
            // a first page that is just one picture: that picture is the cover, it only lacks the label
            if (!docs.isEmpty()) {
                Doc d = docs.get(0);
                if (d.words <= 12 && d.imgs.size() == 1) {
                    EpubPkg.Item it = p.itemAt(d.imgs.iterator().next());
                    if (it != null && it.image() && !it.type.contains("svg")) { markCover(p, it); r.cover = "Marked the cover image so apps can find it"; }
                }
            }
            return;
        }
        // make sure it is labelled both ways (EPUB 2 meta and EPUB 3 property)
        boolean hasMeta = Pattern.compile("<(?:[\\w-]+:)?meta\\b[^>]*\\bname\\s*=\\s*[\"']cover[\"']", F).matcher(p.opf).find();
        if (!hasMeta || (p.v3 && !cover.has("cover-image"))) markCover(p, cover);
        if (pagesFixed) return;
        Doc page = null;
        for (Doc d : docs) if (isCoverPage(p, d, cover.path)) { page = d; break; }
        if (page != null) {
            if (docs.get(0) == page) return;
            p.moveSpineFirst(page.id);
            docs.remove(page);
            docs.add(0, page);
            r.cover = "Moved the cover page to the front";
            return;
        }
        ImageInfo info = ImageInfo.of(p.bytes(cover.path));
        String path = p.uniquePath(p.opfDir + "folio-cover.xhtml");
        String id = p.uniqueId("folio-cover-page");
        String html = coverPageHtml(p.v3, Xh.relative(Xh.dirOf(path), cover.path), info.w, info.h, true);
        p.put(path, html);
        boolean svg = info.w > 0 && info.h > 0;
        p.addItem(id, path, "application/xhtml+xml", p.v3 && svg ? "svg" : null);
        p.addSpineFirst(id);
        // EPUB 2 guide: point "cover" here
        if (!p.v3) {
            Matcher g = Pattern.compile("<(?:[\\w-]+:)?reference\\b[^>]*\\btype\\s*=\\s*[\"']cover[\"'][^>]*>", F).matcher(p.opf);
            if (!g.find()) {
                Matcher gg = Pattern.compile("([ \\t]*)</(?:[\\w-]+:)?guide\\s*>", F).matcher(p.opf);
                if (gg.find()) p.opf = p.opf.substring(0, gg.start()) + p.indent() + "<reference type=\"cover\" title=\"Cover\" href=\"" + Xh.escA(Xh.relative(p.opfDir, path)) + "\"/>\n" + p.opf.substring(gg.start());
            }
        }
        Doc d = new Doc();
        d.id = id; d.path = path; d.html = html; d.linear = true;
        analyse(d);
        docs.add(0, d);
        r.cover = "Added a cover page at the front";
    }

    static void markCover(EpubPkg p, EpubPkg.Item cover) {
        Matcher cm = Pattern.compile("<(?:[\\w-]+:)?meta\\b[^>]*\\bname\\s*=\\s*[\"']cover[\"'][^>]*>", F).matcher(p.opf);
        if (cm.find()) {
            String t = cm.group().replaceAll("(?i)\\bcontent\\s*=\\s*(\"[^\"]*\"|'[^']*')", "content=\"" + Matcher.quoteReplacement(cover.id) + "\"");
            p.opf = p.opf.substring(0, cm.start()) + t + p.opf.substring(cm.end());
        } else p.opf = EpubWriter.insertMeta(p.opf, "<meta name=\"cover\" content=\"" + Xh.escA(cover.id) + "\"/>");
        if (p.v3 && !cover.has("cover-image")) {
            // only one item may carry cover-image
            for (EpubPkg.Item it : p.items()) {
                if (!it.has("cover-image")) continue;
                String np = (" " + it.props + " ").replace(" cover-image ", " ").trim();
                String tag = it.tag.replaceAll("(?i)\\s+properties\\s*=\\s*(\"[^\"]*\"|'[^']*')", np.isEmpty() ? "" : " properties=\"" + np + "\"");
                p.opf = p.opf.replace(it.tag, tag);
            }
            EpubPkg.Item cur = p.item(cover.id);
            String tag;
            if (Pattern.compile("\\bproperties\\s*=", F).matcher(cur.tag).find()) {
                tag = cur.tag.replaceAll("(?i)(\\bproperties\\s*=\\s*[\"'])", "$1cover-image ");
            } else {
                tag = cur.tag.replaceAll("\\s*/?>$", "") + " properties=\"cover-image\"" + (cur.tag.trim().endsWith("/>") ? "/>" : ">");
            }
            p.opf = p.opf.replace(cur.tag, tag);
        }
    }

    static String coverPageHtml(boolean v3, String src, int w, int h) { return coverPageHtml(v3, src, w, h, true); }

    /** A page that shows one picture as large as the screen allows (the cover, or a picture from the reading order). */
    static String coverPageHtml(boolean v3, String src, int w, int h, boolean cover) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        if (!v3) sb.append("<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.1//EN\" \"http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd\">\n");
        sb.append("<html xmlns=\"http://www.w3.org/1999/xhtml\"").append(v3 ? " xmlns:epub=\"http://www.idpf.org/2007/ops\"" : "").append(">\n<head>\n<title>").append(cover ? "Cover" : "Picture").append("</title>\n");
        sb.append("<style type=\"text/css\">\nhtml, body { margin: 0; padding: 0; height: 100%; }\ndiv.cover { text-align: center; height: 100%; margin: 0; padding: 0; }\ndiv.cover img { max-width: 100%; max-height: 100%; }\n</style>\n</head>\n");
        sb.append("<body").append(v3 && cover ? " epub:type=\"cover\"" : "").append(">\n<div class=\"cover\">\n");
        if (w > 0 && h > 0) {
            sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" version=\"1.1\" width=\"100%\" height=\"100%\" viewBox=\"0 0 ")
              .append(w).append(' ').append(h).append("\" preserveAspectRatio=\"xMidYMid meet\">\n<image width=\"").append(w).append("\" height=\"").append(h)
              .append("\" xlink:href=\"").append(Xh.escA(src)).append("\"/>\n</svg>\n");
        } else {
            sb.append("<img src=\"").append(Xh.escA(src)).append("\" alt=\"").append(cover ? "Cover" : "").append("\"/>\n");
        }
        sb.append("</div>\n</body>\n</html>\n");
        return sb.toString();
    }

    // ---------------- images ----------------
    static boolean isSvg(EpubPkg.Item it) { return it.type.equals("image/svg+xml") || it.path.toLowerCase(Locale.ROOT).endsWith(".svg"); }

    static void shrinkImages(EpubPkg p, Report r, Images img) throws IOException { shrinkImages(p, r, img, new Limits(), new Options()); }

    /**
     * Pictures: camera and editing data is dropped from every JPEG and PNG (the picture itself is untouched); a picture
     * larger than {@link #MAX_W}×{@link #MAX_H} is scaled to fit; a heavy JPEG saved at a high quality, or a photo saved
     * as PNG, is re-encoded as JPEG (quality 85) when that saves at least {@link #MIN_SAVING}. PNG artwork, diagrams
     * and text stay PNG (JPEG would blur them) and are packed as tightly as PNG allows without changing a pixel;
     * see-through PNGs stay see-through, and dark line drawings on a see-through background are marked so the reader
     * can show them in dark themes. Vector drawings are written more compactly, drawing exactly the same.
     * A JPEG turned by EXIF is left alone (re-encoding would lose the turn). In a fixed-layout book pictures keep
     * their pixel size and nothing is marked.
     */
    static void shrinkImages(EpubPkg p, Report r, Images img, Limits lim, Options o) throws IOException {
        final Map<String, String> renamed = new HashMap<>();
        List<Object[]> resized = new ArrayList<>();     // {path, oldW, oldH, newW, newH}
        Set<String> ink = new HashSet<>();
        List<EpubPkg.Item> pics = new ArrayList<>();
        for (EpubPkg.Item it : p.items()) if (p.exists(it.path) && (it.image() || isSvg(it))) pics.add(it);
        for (int k = 0; k < pics.size(); k++) {
            EpubPkg.Item it = pics.get(k);
            at(o, pics.size() == 1 ? "Pictures" : "Pictures, " + (k + 1) + " of " + pics.size(), 0.18f + 0.66f * k / pics.size());
            if (isSvg(it)) {
                String svg = p.read(it.path);
                if (svg == null) continue;
                if (!lim.fixedLayout && EpubTune.svgInk(Svg.light(svg))) ink.add(it.path);     // the same answer without the path data
                String tidy = Svg.tidy(svg);
                if (tidy != null) {
                    long saved = Xh.encode(svg).length - Xh.encode(tidy).length;
                    if (saved >= 1024) { p.put(it.path, tidy); r.svgs++; r.svgSaved += saved; }
                }
                continue;
            }
            long len = p.size(it.path);
            if (len <= 0) continue;
            byte[] data = p.bytes(it.path);
            ImageInfo info = ImageInfo.of(data);
            if (info.type == null || !(info.type.equals("jpeg") || info.type.equals("png")) || info.w <= 0) continue;
            boolean jpegIn = info.type.equals("jpeg");
            if (jpegIn) {
                if (EpubTune.orientation(data) != 1) continue;
                byte[] st = EpubTune.stripJpeg(data);
                if (st != null && st.length < data.length) {
                    p.putBytes(it.path, st);
                    r.stripped++;
                    r.stripSaved += data.length - st.length;
                    data = st;
                }
            } else {
                if (Png.animated(data)) continue;               // an animated PNG: frames would be lost
                byte[] st = Png.strip(data);
                if (st != null && st.length < data.length) {
                    p.putBytes(it.path, st);
                    r.stripped++;
                    r.stripSaved += data.length - st.length;
                    data = st;
                }
            }
            int maxW = lim.fixedLayout ? info.w : MAX_W, maxH = lim.fixedLayout ? info.h : MAX_H;
            boolean over = info.w > maxW || info.h > maxH;
            int[] look = null;
            if (!jpegIn) {
                look = img.look(data);
                if (!lim.fixedLayout && look != null && EpubTune.inkLook(look)) ink.add(it.path);
            }
            boolean seeThrough = !jpegIn && info.alphaChannel && (look != null ? look[0] == 1 : img.usesAlpha(data));
            // what to try
            boolean toJpeg;
            if (jpegIn) toJpeg = true;
            else if (seeThrough) toJpeg = false;                      // keep see-through PNGs see-through
            else toJpeg = look == null ? data.length > MAX_BYTES : EpubTune.photoLook(look);   // only photos become JPEG
            // a JPEG already saved at quality 85 or so can't get 15% smaller at 85: don't spend a decode on it
            boolean worth = over || (data.length > TRY_BYTES && toJpeg && (!jpegIn || EpubTune.jpegQuality(data) >= TRY_QUALITY));
            byte[] out = null;
            if (worth) {
                out = img.recode(data, maxW, maxH, toJpeg, JPEG_Q);
                if (out != null && over && toJpeg && !jpegIn && out.length >= data.length) {
                    // a PNG that scales down smaller as PNG
                    byte[] png = img.recode(data, maxW, maxH, false, JPEG_Q);
                    if (png != null && png.length < out.length) { out = png; toJpeg = false; }
                }
                if (out != null) {
                    long saved = data.length - out.length;
                    if (!over && (saved < data.length * MIN_SAVING || saved < MIN_SAVING_BYTES)) out = null;     // not worth another round of compression
                    else if (over && out.length >= data.length && !jpegIn && toJpeg) out = null;
                }
            }
            // a picture that is (or stays) PNG: packed as tightly as PNG allows, every pixel the same
            if (out == null ? !jpegIn : !toJpeg) {
                byte[] base = out == null ? data : out;
                byte[] packed = Png.pack(base, img);
                if (packed != null) {
                    if (out == null) {
                        p.putBytes(it.path, packed);
                        r.packed++;
                        r.packSaved += data.length - packed.length;
                        continue;
                    }
                    out = packed;
                }
            }
            if (out == null) continue;
            long saved = data.length - out.length;
            ImageInfo ni = ImageInfo.of(out);
            String path = it.path;
            if (toJpeg && !jpegIn) {
                String np = p.uniquePath(path.replaceAll("(?i)\\.[a-z0-9]+$", "") + ".jpg");
                p.putBytes(np, out);
                p.remove(path);
                String tag = it.tag.replaceAll("(?i)(\\bhref\\s*=\\s*)(\"[^\"]*\"|'[^']*')", "$1\"" + Matcher.quoteReplacement(Xh.escA(Xh.relative(p.opfDir, np))) + "\"")
                        .replaceAll("(?i)(\\bmedia-type\\s*=\\s*)(\"[^\"]*\"|'[^']*')", "$1\"image/jpeg\"");
                p.opf = p.opf.replace(it.tag, tag);
                renamed.put(path, np);
                ink.remove(path);
                path = np;
            } else {
                p.putBytes(path, out);
            }
            if (ni.w > 0 && (ni.w != info.w || ni.h != info.h)) resized.add(new Object[]{path, info.w, info.h, ni.w, ni.h});
            r.images++;
            r.imageSaved += saved;
        }
        if (!renamed.isEmpty()) remapAll(p, new Xh.Remap() { public String map(String path) { return renamed.get(path); } });
        for (Object[] z : resized) fixDims(p, (String) z[0], (Integer) z[1], (Integer) z[2], (Integer) z[3], (Integer) z[4], false);
        r.ink = EpubTune.markInk(p, ink);
    }

    /** Rewrites references in every page, stylesheet and contents file. */
    static void remapAll(EpubPkg p, Xh.Remap map) {
        for (EpubPkg.Item it : p.items()) {
            if (!(it.xhtml() || it.type.equals("text/css") || it.type.equals("application/x-dtbncx+xml") || it.type.equals("image/svg+xml"))) continue;
            String s = p.read(it.path);
            if (s == null) continue;
            String n = Xh.remap(s, Xh.dirOf(it.path), map);
            if (!n.equals(s)) p.put(it.path, n);
        }
    }

    /**
     * Keeps the numbers around an image truthful after it changed size: SVG viewBox and <image>/<img> width and height.
     * With force, they are set no matter what was there (cover swap); otherwise only where they matched the old size.
     */
    static void fixDims(EpubPkg p, String imgPath, int ow, int oh, int nw, int nh, boolean force) {
        for (EpubPkg.Item it : p.items()) {
            if (!it.xhtml()) continue;
            String s = p.read(it.path);
            if (s == null || !s.contains(Xh.baseName(imgPath).replace(" ", "%20")) && !s.contains(Xh.baseName(imgPath))) continue;
            String dir = Xh.dirOf(it.path);
            StringBuilder sb = new StringBuilder(s);
            boolean any = false;
            Matcher m = Pattern.compile("<(image|img)\\b[^>]*>", F).matcher(s);
            List<int[]> spans = new ArrayList<>();
            List<String> reps = new ArrayList<>();
            while (m.find()) {
                String tag = m.group();
                String src = Xh.attr(tag, "src");
                if (src == null) src = Xh.attr(tag, "xlink:href");
                if (src == null) src = Xh.attr(tag, "href");
                if (src == null || !imgPath.equals(Xh.target(dir, src))) continue;
                String w = Xh.attr(tag, "width"), h = Xh.attr(tag, "height");
                boolean numeric = w != null && h != null && w.matches("\\d+(px)?") && h.matches("\\d+(px)?");
                boolean matches = numeric && Integer.parseInt(w.replace("px", "")) == ow && Integer.parseInt(h.replace("px", "")) == oh;
                String nt = tag;
                if (numeric && (force || matches)) {
                    nt = nt.replaceAll("(?i)(\\swidth\\s*=\\s*)(\"[^\"]*\"|'[^']*')", "$1\"" + nw + "\"").replaceAll("(?i)(\\sheight\\s*=\\s*)(\"[^\"]*\"|'[^']*')", "$1\"" + nh + "\"");
                }
                if (m.group(1).equalsIgnoreCase("image")) {
                    // the enclosing <svg>'s viewBox
                    int sv = s.lastIndexOf("<svg", m.start());
                    if (sv >= 0) {
                        int end = s.indexOf('>', sv);
                        String st = s.substring(sv, end + 1);
                        String vb = Xh.attr(st, "viewBox");
                        boolean vbMatch = vb != null && vb.trim().matches("0[ ,]+0[ ,]+" + ow + "[ ,]+" + oh);
                        if (vb != null && (force || vbMatch)) {
                            String nst = st.replaceAll("(?i)(\\sviewBox\\s*=\\s*)(\"[^\"]*\"|'[^']*')", "$1\"0 0 " + nw + " " + nh + "\"");
                            if (!nst.equals(st)) { spans.add(new int[]{sv, end + 1}); reps.add(nst); }
                        }
                    }
                }
                if (!nt.equals(tag)) { spans.add(new int[]{m.start(), m.end()}); reps.add(nt); }
            }
            // apply back to front so offsets stay valid
            Integer[] order = new Integer[spans.size()];
            for (int i = 0; i < order.length; i++) order[i] = i;
            final List<int[]> sp = spans;
            Arrays.sort(order, new Comparator<Integer>() { public int compare(Integer a, Integer b) { return sp.get(b)[0] - sp.get(a)[0]; } });
            int lastStart = Integer.MAX_VALUE;
            for (Integer i : order) {
                int[] x = spans.get(i);
                if (x[1] > lastStart) continue;
                sb.replace(x[0], x[1], reps.get(i));
                lastStart = x[0];
                any = true;
            }
            if (any) p.put(it.path, sb.toString());
        }
    }

    // ---------------- contents list ----------------
    static Entry parseNav(String xml, final String dir) {
        final Entry root = new Entry();
        try {
            SAXParser sp = parser();
            sp.parse(new InputSource(new StringReader(Xh.stripBom(xml))), new DefaultHandler() {
                int navDepth = -1, depth = 0, labelDepth = -1;
                boolean done;
                final Deque<Entry> lists = new ArrayDeque<>();
                Entry cur;
                final StringBuilder label = new StringBuilder();
                @Override public InputSource resolveEntity(String a, String b) { return new InputSource(new ByteArrayInputStream(new byte[0])); }
                @Override public void startElement(String u, String l, String q, Attributes at) {
                    depth++;
                    String n = local(q);
                    if (navDepth < 0) {
                        if (!done && n.equals("nav")) {
                            for (int i = 0; i < at.getLength(); i++) {
                                if (local(at.getQName(i)).equals("type") && (" " + at.getValue(i) + " ").contains(" toc ")) { navDepth = depth; lists.push(root); }
                            }
                        }
                        return;
                    }
                    if (n.equals("ol") || n.equals("ul")) {
                        if (cur != null) lists.push(cur);
                        cur = null;
                    } else if (n.equals("li")) {
                        cur = new Entry();
                        lists.peek().kids.add(cur);
                    } else if ((n.equals("a") || n.equals("span")) && cur != null && labelDepth < 0 && cur.label.isEmpty()) {
                        labelDepth = depth;
                        label.setLength(0);
                        String href = at.getValue("href");
                        if (href != null) { cur.path = Xh.target(dir, href); cur.frag = Xh.fragment(href); }
                    }
                }
                @Override public void characters(char[] c, int s, int n) { if (labelDepth >= 0) label.append(c, s, n); }
                @Override public void endElement(String u, String l, String q) {
                    String n = local(q);
                    if (navDepth >= 0) {
                        if (labelDepth == depth) { cur.label = label.toString().replace('\u00A0', ' ').replaceAll("\\s+", " ").trim(); labelDepth = -1; }
                        else if (n.equals("ol") || n.equals("ul")) { if (lists.size() > 1) cur = lists.pop(); else cur = null; }
                        else if (n.equals("li")) {
                            // back to the list that holds this item
                            cur = null;
                        }
                        if (depth == navDepth) { navDepth = -1; done = true; }
                    }
                    depth--;
                }
            });
        } catch (Throwable t) { return null; }
        return root;
    }

    static Entry parseNcx(String xml, final String dir) {
        final Entry root = new Entry();
        try {
            SAXParser sp = parser();
            sp.parse(new InputSource(new StringReader(Xh.stripBom(xml))), new DefaultHandler() {
                final Deque<Entry> stack = new ArrayDeque<>();
                boolean inMap, inText;
                final StringBuilder label = new StringBuilder();
                @Override public InputSource resolveEntity(String a, String b) { return new InputSource(new ByteArrayInputStream(new byte[0])); }
                @Override public void startElement(String u, String l, String q, Attributes at) {
                    String n = local(q);
                    if (n.equals("navMap")) { inMap = true; stack.push(root); return; }
                    if (!inMap) return;
                    if (n.equals("navPoint")) { Entry e = new Entry(); stack.peek().kids.add(e); stack.push(e); }
                    else if (n.equals("text") && stack.size() > 1 && stack.peek().label.isEmpty()) { inText = true; label.setLength(0); }
                    else if (n.equals("content") && stack.size() > 1) {
                        String src = at.getValue("src");
                        if (src != null && stack.peek().path == null) { stack.peek().path = Xh.target(dir, src); stack.peek().frag = Xh.fragment(src); }
                    }
                }
                @Override public void characters(char[] c, int s, int n) { if (inText) label.append(c, s, n); }
                @Override public void endElement(String u, String l, String q) {
                    String n = local(q);
                    if (n.equals("navMap")) inMap = false;
                    else if (inMap && n.equals("text") && inText) { stack.peek().label = label.toString().replace('\u00A0', ' ').replaceAll("\\s+", " ").trim(); inText = false; }
                    else if (inMap && n.equals("navPoint") && stack.size() > 1) stack.pop();
                }
            });
        } catch (Throwable t) { return null; }
        return root;
    }

    static SAXParser parser() throws Exception {
        SAXParserFactory f = SAXParserFactory.newInstance();
        f.setNamespaceAware(false);
        f.setValidating(false);
        try { f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false); } catch (Throwable ignored) {}
        return f.newSAXParser();
    }

    static String local(String q) { int i = q.indexOf(':'); return i < 0 ? q : q.substring(i + 1); }

    static String sig(Entry e) {
        StringBuilder sb = new StringBuilder();
        for (Entry k : e.kids) sb.append('[').append(k.label).append('|').append(k.path).append('#').append(k.frag == null ? "" : k.frag).append(sig(k)).append(']');
        return sb.toString();
    }

    static Entry copy(Entry e) {
        Entry c = new Entry();
        c.label = e.label; c.path = e.path; c.frag = e.frag;
        for (Entry k : e.kids) c.kids.add(copy(k));
        return c;
    }

    static void rebuildToc(EpubPkg p, List<Doc> docs, Entry navTree, Entry ncxTree, OpfMeta meta, boolean fiction, Report r) {
        EpubPkg.Item nav = p.navItem(), ncx = p.ncxItem();
        Entry src = count(navTree) > 0 ? navTree : count(ncxTree) > 0 ? ncxTree : null;
        if (src == null) return;
        Entry toc = copy(src);
        int[] fixes = new int[1];
        clean(p, toc, fiction, fixes, true);
        // a contents list that collapsed to almost nothing: read the chapter headings instead
        if (count(toc) < 2) {
            Entry h = fromHeadings(p, docs, meta);
            if (count(h) >= 3) { toc = h; r.tocRebuilt = true; }
        }
        if (count(toc) == 0) return;
        if (nav != null) {
            String navSig = navTree == null ? null : sig(navTree);
            String s = p.read(nav.path);
            String out = s;
            if (s != null && !sig(toc).equals(navSig)) out = writeNavToc(Xh.fixEntities(s), toc, Xh.dirOf(nav.path));
            out = pruneNavLists(out, p, Xh.dirOf(nav.path));
            if (out != null && !out.equals(s) && Xh.wellFormed(out) == null) p.put(nav.path, out);
        }
        if (ncx != null) {
            String ncxSig = ncxTree == null ? null : sig(ncxTree);
            if (!sig(flatTargets(toc)).equals(ncxSig)) {
                String s = p.read(ncx.path);
                String out = s == null ? null : writeNcx(Xh.fixEntities(s), flatTargets(toc), Xh.dirOf(ncx.path));
                if (out != null && Xh.wellFormed(out) == null) { p.put(ncx.path, out); if (fixes[0] == 0 && !r.tocRebuilt) fixes[0]++; }
            }
        }
        r.tocFixed += fixes[0];
    }

    /** NCX needs a target on every entry; nothing else differs from the nav tree. */
    static Entry flatTargets(Entry t) { return t; }

    static void clean(EpubPkg p, Entry parent, boolean fiction, int[] fixes, boolean top) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : parent.kids) {
            clean(p, e, fiction, fixes, false);
            boolean targetOk = e.path != null && p.exists(e.path);
            if (targetOk && e.frag != null && !e.frag.isEmpty()) {
                String t = p.read(e.path);
                if (t != null && !Xh.hasId(t, e.frag)) { e.frag = null; fixes[0]++; }     // dead anchor: point at the page instead
            }
            if (e.path != null && !targetOk) {
                // points at a page that is gone or never existed
                fixes[0]++;
                if (e.kids.isEmpty()) continue;
                e.path = null; e.frag = null;
                if (e.label.isEmpty()) { out.addAll(e.kids); continue; }
            }
            if (e.label.isEmpty()) {
                // an empty wrapper: its children move up a level
                if (!e.kids.isEmpty()) { out.addAll(e.kids); fixes[0]++; continue; }
                if (e.path == null) { fixes[0]++; continue; }
                e.label = Xh.stem(e.path);
                fixes[0]++;
            }
            if (e.path == null) {
                // a heading-only wrapper ("Part One"): link it to its first chapter so it can be tapped
                Entry f = firstTarget(e);
                if (f == null) { fixes[0]++; continue; }
                e.path = f.path; e.frag = f.frag;
            }
            String label = fixLabel(e.label, fiction, !e.kids.isEmpty());
            if (!label.equals(e.label)) { e.label = label; fixes[0]++; }
            // drop exact repeats
            if (!out.isEmpty()) {
                Entry prev = out.get(out.size() - 1);
                if (prev.label.equals(e.label) && eq(prev.path, e.path) && eq(prev.frag, e.frag) && e.kids.isEmpty() && prev.kids.isEmpty()) { fixes[0]++; continue; }
            }
            out.add(e);
        }
        parent.kids.clear();
        parent.kids.addAll(out);
    }

    static Entry firstTarget(Entry e) {
        for (Entry k : e.kids) {
            if (k.path != null) return k;
            Entry f = firstTarget(k);
            if (f != null) return f;
        }
        return null;
    }

    static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    static String fixLabel(String label, boolean fiction, boolean hasKids) {
        String l = label.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
        String bare = l.replaceAll("[.:]$", "");
        boolean number = bare.matches("\\d{1,3}"), roman = Xh.isRoman(bare);
        if (fiction && (number || roman)) return (hasKids ? "Part " : "Chapter ") + bare;
        if (Xh.allCaps(l) && !roman) return Xh.titleCase(l);
        return l;
    }

    static Entry fromHeadings(EpubPkg p, List<Doc> docs, OpfMeta meta) {
        Entry root = new Entry();
        EpubPkg.Item cover = p.coverItem();
        for (Doc d : docs) {
            if (!d.linear || !p.exists(d.path)) continue;
            if (isCoverPage(p, d, cover == null ? null : cover.path)) continue;
            String h = Xh.firstHeading(d.html);
            if (h == null || h.length() > 120) continue;
            Entry e = new Entry();
            e.label = Xh.allCaps(h) ? Xh.titleCase(h) : h;
            e.path = d.path;
            root.kids.add(e);
        }
        return root;
    }

    static void olHtml(StringBuilder sb, Entry t, String dir, String ind) {
        sb.append(ind).append("<ol>\n");
        for (Entry e : t.kids) {
            sb.append(ind).append("\t<li>\n").append(ind).append("\t\t<a href=\"").append(Xh.escA(href(dir, e))).append("\">").append(Xh.esc(e.label)).append("</a>\n");
            if (!e.kids.isEmpty()) olHtml(sb, e, dir, ind + "\t\t");
            sb.append(ind).append("\t</li>\n");
        }
        sb.append(ind).append("</ol>\n");
    }

    static String href(String dir, Entry e) { return Xh.relative(dir, e.path) + (e.frag == null || e.frag.isEmpty() ? "" : "#" + Xh.urlEncode(e.frag)); }

    /** Replaces the list inside <nav epub:type="toc">; the rest of the file stays as it was. */
    static String writeNavToc(String nav, Entry toc, String dir) {
        Matcher m = Pattern.compile("(<nav\\b[^>]*\\bepub:type\\s*=\\s*[\"'][^\"']*\\btoc\\b[^\"']*[\"'][^>]*>)(.*?)(</nav\\s*>)", F).matcher(nav);
        StringBuilder ol = new StringBuilder();
        if (m.find()) {
            String inner = m.group(2);
            Matcher h = Pattern.compile("^\\s*<(h[1-6])\\b.*?</\\1\\s*>", F).matcher(inner);
            String head = h.find() ? h.group().trim() : "<h2>Contents</h2>";
            olHtml(ol, toc, dir, "\t\t\t");
            return nav.substring(0, m.start()) + m.group(1) + "\n\t\t\t" + head + "\n" + ol + "\t\t" + m.group(3) + nav.substring(m.end());
        }
        olHtml(ol, toc, dir, "\t\t\t");
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">\n\t<head>\n\t\t<title>Contents</title>\n\t</head>\n\t<body>\n\t\t<nav epub:type=\"toc\" id=\"toc\">\n\t\t\t<h2>Contents</h2>\n"
                + ol + "\t\t</nav>\n\t</body>\n</html>\n";
    }

    /** In the other nav lists (landmarks, page list), drops entries whose page is gone. */
    static String pruneNavLists(String nav, EpubPkg p, String dir) {
        if (nav == null) return null;
        Matcher m = Pattern.compile("[ \\t]*<li\\b[^>]*>\\s*<a\\b([^>]*)>[^<]{0,300}</a\\s*>\\s*</li\\s*>[ \\t]*\\r?\\n?", F).matcher(nav);
        StringBuffer sb = new StringBuffer();
        boolean any = false;
        while (m.find()) {
            String href = Xh.attr("<a" + m.group(1) + ">", "href");
            String t = href == null ? null : Xh.target(dir, href);
            boolean dead = t != null && !p.exists(t);
            m.appendReplacement(sb, Matcher.quoteReplacement(dead ? "" : m.group()));
            any |= dead;
        }
        if (!any) return nav;
        m.appendTail(sb);
        String s = sb.toString();
        // a nav whose list ended up empty isn't allowed: remove that nav
        Matcher nv = Pattern.compile("[ \\t]*<nav\\b[^>]*>(.*?)</nav\\s*>[ \\t]*\\r?\\n?", F).matcher(s);
        StringBuffer out = new StringBuffer();
        while (nv.find()) {
            boolean empty = nv.group(1).length() < 400 && nv.group(1).matches("(?is)\\s*(?:<h[1-6]\\b[^>]*>[^<]*</h[1-6]\\s*>)?\\s*<ol\\b[^>]*>\\s*</ol\\s*>\\s*");
            nv.appendReplacement(out, Matcher.quoteReplacement(empty ? "" : nv.group()));
        }
        nv.appendTail(out);
        return out.toString();
    }

    static void navPoints(StringBuilder sb, Entry t, String dir, String ind, int[] n, Map<String, Integer> order) {
        for (Entry e : t.kids) {
            n[0]++;
            // entries that open the same spot must share a playOrder
            String key = href(dir, e);
            Integer po = order.get(key);
            if (po == null) { po = order.size() + 1; order.put(key, po); }
            sb.append(ind).append("<navPoint id=\"navpoint-").append(n[0]).append("\" playOrder=\"").append(po).append("\">\n")
              .append(ind).append("\t<navLabel>\n").append(ind).append("\t\t<text>").append(Xh.esc(e.label)).append("</text>\n").append(ind).append("\t</navLabel>\n")
              .append(ind).append("\t<content src=\"").append(Xh.escA(href(dir, e))).append("\"/>\n");
            navPoints(sb, e, dir, ind + "\t", n, order);
            sb.append(ind).append("</navPoint>\n");
        }
    }

    static int depth(Entry t) { int d = 0; for (Entry k : t.kids) d = Math.max(d, 1 + depth(k)); return d; }

    static String writeNcx(String ncx, Entry toc, String dir) {
        StringBuilder sb = new StringBuilder();
        navPoints(sb, toc, dir, "\t\t", new int[1], new HashMap<String, Integer>());
        Matcher m = Pattern.compile("(<(?:[\\w-]+:)?navMap\\b[^>]*>)(.*?)([ \\t]*</(?:[\\w-]+:)?navMap\\s*>)", F).matcher(ncx);
        if (!m.find()) return null;
        String out = ncx.substring(0, m.start()) + m.group(1) + "\n" + sb + "\t</navMap>" + ncx.substring(m.end());
        // keep the declared depth honest
        Matcher d = Pattern.compile("(<(?:[\\w-]+:)?meta\\b[^>]*\\bname\\s*=\\s*[\"']dtb:depth[\"'][^>]*>)", F).matcher(out);
        if (d.find()) {
            String tag = d.group(1).replaceAll("(?i)\\bcontent\\s*=\\s*(\"[^\"]*\"|'[^']*')", "content=\"" + Math.max(1, depth(toc)) + "\"");
            out = out.substring(0, d.start()) + tag + out.substring(d.end());
        }
        return out;
    }

    // ---------------- metadata ----------------
    static final Pattern FILE_SERIES = Pattern.compile("^(.+?)\\s*\\[\\s*(\\d+(?:\\.\\d+)?)\\s*\\]\\s*(.+?)$");
    static final String SITE = "z-?lib(?:rary)?(?:\\.org)?|oceanofpdf(?:\\.com)?|libgen(?:\\.\\w+)?|pdfdrive(?:\\.com)?|anna'?s archive|1lib(?:\\.\\w+)?|b-ok(?:\\.\\w+)?|bookzz|epub\\.pub";

    static void tidyMetadata(EpubPkg p, OpfMeta old, Options o, Report r) {
        OpfMeta now = old.copy();
        String stem = o.fileName == null ? null : o.fileName.replaceAll("(?i)\\.epub$", "").trim();
        Matcher fs = stem == null ? null : FILE_SERIES.matcher(stem);
        boolean named = fs != null && fs.matches();
        // title
        String t = cleanTitle(old.title, old.authors);
        if (t.isEmpty() && stem != null) t = cleanTitle(named ? fs.group(3) : stem, old.authors);
        if (!t.isEmpty() && !t.equals(old.title)) { now.title = t; r.meta.add("Title: “" + old.title + "” → “" + t + "”"); }
        // authors
        now.authors.clear();
        boolean authorChange = false, sortAdded = false;
        for (String[] a : old.authors) {
            for (String name : splitAuthors(a[0])) {
                String n = cleanName(name);
                if (n.isEmpty()) continue;
                boolean same = n.equals(a[0]);
                String sort = same && a[1] != null && !a[1].isEmpty() ? a[1] : OpfMeta.sortName(n);
                if (!same) authorChange = true;
                else if (a[1] == null || a[1].isEmpty()) sortAdded = true;
                now.authors.add(new String[]{n, sort});
            }
        }
        if (authorChange) r.meta.add("Author: “" + old.authorLine() + "” → “" + now.authorLine() + "”");
        else if (sortAdded) r.meta.add("Author sort name set: " + now.authorSort());
        // series from "Series [N] Title"
        boolean forceSeries = false;
        if (named) {
            String s = fs.group(1).trim();
            float idx = OpfMeta.num(fs.group(2));
            if (!s.equals(old.series) || idx != old.seriesIndex) {
                now.series = s; now.seriesIndex = idx;
                r.meta.add("Series: " + s + " #" + EpubWriter.fmtIndex(idx) + " (from the file name)");
            }
        }
        if (!now.series.isEmpty() && now.series.equals(old.series) && now.seriesIndex == old.seriesIndex) {
            // already has a series: make sure it is written both ways
            boolean cal = OpfMeta.meta(p.opf, "name", "calibre:series").find();
            boolean col = false;
            Matcher b = OpfMeta.meta(p.opf, "property", "belongs-to-collection");
            while (b.find()) {
                String id = Xh.attr(OpfMeta.openTag(b.group()), "id");
                String cid = Xh.attr(OpfMeta.openTag(b.group()), "id");
                String type = cid == null ? null : OpfMeta.refine(p.opf, cid, "collection-type");
                if ((type == null || type.equalsIgnoreCase("series")) && OpfMeta.clean(OpfMeta.inner(b.group())).equalsIgnoreCase(now.series)) col = true;
            }
            // only a real series gets the second form; a book that is merely in a "set" (a reading list) is left as it is
            if ((cal || col) && (!cal || (p.v3 && !col))) { forceSeries = true; r.meta.add("Series written in both Calibre and EPUB 3 form"); }
        }
        String opf = OpfMeta.write(p.opf, old, now);
        if (forceSeries) opf = OpfMeta.setSeries(opf, p.v3, now.series, now.seriesIndex);
        p.opf = opf;
    }

    static String cleanTitle(String title, List<String[]> authors) {
        String t = title == null ? "" : title.trim();
        if (t.isEmpty()) return t;
        if (!t.contains(" ") && t.contains("_")) t = t.replace('_', ' ');
        String junk = "(?:" + SITE + "|epub|mobi|azw3?|kindle(?: edition)?|retail|ebook|e-book|pdf|ocr|scan(?:ned)?|v\\d(?:\\.\\d)?|www\\.[^)\\]}]*|[\\w-]+\\.(?:com|org|net|io))";
        String prev;
        do {
            prev = t;
            t = t.replaceAll("(?i)\\s*[\\(\\[\\{]\\s*[^)\\]}]*\\b" + junk + "\\b[^)\\]}]*[\\)\\]\\}]", "");
            t = t.replaceAll("(?i)\\s*[-–—|:]\\s*(?:kindle edition|" + SITE + ")\\s*$", "");
            t = t.replaceAll("(?i)^\\s*(?:" + SITE + ")\\s*[-–—|:]\\s*", "");
            t = t.replaceAll("(?i)\\s*[-–—|]\\s*(?:www\\.)?[\\w-]+\\.(?:com|org|net)\\s*$", "");
            t = t.replaceAll("(?i)^\\s*(?:www\\.)?[\\w-]+\\.(?:com|org|net)\\s*[-–—|:]\\s*", "");
            for (String[] a : authors) {
                String n = a[0].trim();
                if (n.length() > 3) t = t.replaceAll("(?i)\\s*\\(\\s*" + Pattern.quote(n) + "\\s*\\)\\s*$", "");
            }
            t = t.replaceAll("\\s+", " ").replaceAll("^[\\s\\-_|:]+|[\\s\\-_|:]+$", "");
        } while (!t.equals(prev));
        if (Xh.allCaps(t) && t.length() > 3 && !Xh.isRoman(t)) t = Xh.titleCase(t);
        return t;
    }

    static List<String> splitAuthors(String s) {
        List<String> out = new ArrayList<>();
        String[] parts = s.split("\\s*;\\s*");
        for (String part : parts) {
            String[] amp = part.split("\\s+(?:&|and)\\s+");
            boolean ok = amp.length > 1;
            for (String a : amp) if (a.trim().split("\\s+").length < 2) ok = false;
            if (ok) out.addAll(Arrays.asList(amp)); else out.add(part);
        }
        return out;
    }

    static String cleanName(String name) {
        String n = name.trim();
        if (!n.contains(" ") && n.contains("_")) n = n.replace('_', ' ');
        n = n.replaceAll("(?i)\\s*[\\(\\[]\\s*(?:" + SITE + ")[^)\\]]*[\\)\\]]", "").replaceAll("\\s+", " ").trim();
        n = OpfMeta.displayName(n);
        if (Xh.allCaps(n) && n.length() > 3) n = Xh.titleCase(n);
        return n;
    }

    // ---------------- unused files ----------------
    static final Pattern JUNK_FILE = Pattern.compile("(?i)(^|/)(itunesmetadata\\.plist|itunesartwork|\\.ds_store|thumbs\\.db|calibre_bookmarks\\.txt)$|^__macosx/");

    static void dropUnused(EpubPkg p, Report r) {
        List<EpubPkg.Item> items = p.items();
        Set<String> spineIds = new HashSet<>();
        for (String[] s : p.spine()) spineIds.add(s[0]);
        // dangling manifest entries and spine references
        for (EpubPkg.Item it : items) {
            if (!p.exists(it.path)) { p.removeItem(it.id); r.dropped++; }
        }
        for (String id : spineIds) {
            if (p.item(id) == null)
                p.opf = Pattern.compile("[ \\t]*<(?:[\\w-]+:)?itemref\\b(?=[^>]*\\bidref\\s*=\\s*[\"']" + Pattern.quote(id) + "[\"'])[^>]*?(?:/>|>\\s*</(?:[\\w-]+:)?itemref\\s*>)[ \\t]*\\r?\\n?", F).matcher(p.opf).replaceAll("");
        }
        items = p.items();
        Set<String> reach = new LinkedHashSet<>();
        Deque<String> q = new ArrayDeque<>();
        Map<String, EpubPkg.Item> byPath = new HashMap<>();
        for (EpubPkg.Item it : items) byPath.put(it.path, it);
        for (EpubPkg.Item it : items) {
            boolean root = spineIds.contains(it.id) || it.has("nav") || it.has("cover-image") || it.type.equals("application/x-dtbncx+xml");
            if (root) q.add(it.path);
            String fb = Xh.attr(it.tag, "fallback"), mo = Xh.attr(it.tag, "media-overlay");
            for (EpubPkg.Item o : items) if (o.id.equals(fb) || o.id.equals(mo)) q.add(o.path);
        }
        EpubPkg.Item cover = p.coverItem();
        if (cover != null) q.add(cover.path);
        q.addAll(Xh.refs(p.opf.replaceAll("(?is)<(?:[\\w-]+:)?manifest\\b.*?</(?:[\\w-]+:)?manifest\\s*>", ""), p.opfDir));   // guide, <link>
        while (!q.isEmpty()) {
            String path = q.poll();
            if (!reach.add(path)) continue;
            EpubPkg.Item it = byPath.get(path);
            if (it == null) continue;
            if (it.xhtml() || it.type.equals("text/css") || it.type.equals("image/svg+xml") || it.type.equals("application/x-dtbncx+xml") || it.type.contains("smil")) {
                String s = p.read(path);
                if (s != null) q.addAll(p.refs(path));
            }
        }
        boolean encrypted = p.exists("META-INF/encryption.xml");
        for (EpubPkg.Item it : items) {
            if (reach.contains(it.path)) continue;
            boolean font = it.type.contains("font") || it.path.toLowerCase(Locale.ROOT).matches(".*\\.(ttf|otf|woff2?)$");
            boolean script = it.type.contains("javascript") || it.type.contains("ecmascript") || it.path.toLowerCase(Locale.ROOT).endsWith(".js");
            boolean droppable = it.xhtml() || it.image() || it.type.equals("text/css") || script || (font && !encrypted);
            if (!droppable) continue;
            p.removeItem(it.id);
            p.remove(it.path);
            r.dropped++;
        }
        for (String n : p.entryNames()) if (JUNK_FILE.matcher(n).find()) { p.remove(n); r.dropped++; }
    }

    // =====================================================================================
    /** Structural check of a finished EPUB. Empty list = good. */
    static List<String> validate(File f) { return validate(f, Collections.<String>emptySet(), true); }

    /**
     * Structural check of a finished EPUB. Empty list = good. Pages in leftAlone were damaged in the original
     * and kept as they were, so they aren't held to being valid XHTML; needToc is false for a book that came
     * without a contents list.
     */
    static List<String> validate(File f, Set<String> leftAlone, boolean needToc) {
        List<String> bad = new ArrayList<>();
        try (ZipFile z = new ZipFile(f)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            if (!en.hasMoreElements()) { bad.add("the file is empty"); return bad; }
            ZipEntry first = en.nextElement();
            if (!first.getName().equals("mimetype") || first.getMethod() != ZipEntry.STORED) bad.add("mimetype isn't stored first");
        } catch (Exception e) { bad.add("the file isn't a valid zip"); return bad; }
        try (EpubPkg p = new EpubPkg(f)) {
            if (p.containerFixed || p.fixedNames > 0) bad.add("the package pointer or file names weren't written properly");
            if (Xh.wellFormed(p.opf) != null) { bad.add("the package file isn't valid XML"); return bad; }
            List<EpubPkg.Item> items = p.items();
            Set<String> ids = new HashSet<>();
            for (EpubPkg.Item it : items) {
                ids.add(it.id);
                if (!p.exists(it.path)) bad.add("a listed file is missing (" + Xh.baseName(it.path) + ")");
            }
            List<String[]> spine = p.spine();
            if (spine.isEmpty()) bad.add("the reading order is empty");
            for (String[] s : spine) if (!ids.contains(s[0])) bad.add("the reading order points at a missing page (" + s[0] + ")");
            for (EpubPkg.Item it : items) {
                if (!it.xhtml() || !p.exists(it.path) || leftAlone.contains(it.path)) continue;
                String wf = Xh.wellFormed(p.read(it.path));
                if (wf != null) bad.add(Xh.baseName(it.path) + " isn't valid XHTML");
            }
            EpubPkg.Item nav = p.navItem(), ncx = p.ncxItem();
            if (nav != null && p.exists(nav.path) && !leftAlone.contains(nav.path)) {
                Entry t = parseNav(p.read(nav.path), Xh.dirOf(nav.path));
                if (t == null) bad.add("the contents page can't be read"); else checkLinks(p, t, bad);
            }
            if (ncx != null && p.exists(ncx.path)) {
                Entry t = parseNcx(p.read(ncx.path), Xh.dirOf(ncx.path));
                if (t == null) bad.add("the contents file (NCX) can't be read"); else checkLinks(p, t, bad);
            }
            if (nav == null && ncx == null && needToc) bad.add("there is no contents list");
        } catch (Exception e) {
            bad.add("the package can't be read");
        }
        return bad;
    }

    static void checkLinks(EpubPkg p, Entry t, List<String> bad) {
        for (Entry e : t.kids) {
            if (e.path == null) { if (e.kids.isEmpty()) bad.add("a contents entry has no target (" + e.label + ")"); }
            else if (!p.exists(e.path)) bad.add("a contents entry points at a missing page (" + e.label + ")");
            else if (e.frag != null && !e.frag.isEmpty()) {
                String s = p.read(e.path);
                if (s != null && !Xh.hasId(s, e.frag)) bad.add("a contents entry points at a missing spot (" + e.label + ")");
            }
            checkLinks(p, e, bad);
        }
    }
}
