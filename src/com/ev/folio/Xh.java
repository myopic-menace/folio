package com.ev.folio;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/** Small XHTML/XML text helpers shared by the EPUB optimizer and editor. Pure Java. */
final class Xh {
    private Xh() {}

    static final int F = Pattern.DOTALL | Pattern.CASE_INSENSITIVE;

    // ---------------- decoding ----------------
    /** {text, charsetName}. Honors a BOM or the XML declaration; defaults to UTF-8. */
    static String[] decode(byte[] b) {
        Charset cs = StandardCharsets.UTF_8;
        int off = 0;
        if (b.length >= 3 && (b[0] & 255) == 0xEF && (b[1] & 255) == 0xBB && (b[2] & 255) == 0xBF) off = 3;
        else if (b.length >= 2 && (b[0] & 255) == 0xFF && (b[1] & 255) == 0xFE) { cs = StandardCharsets.UTF_16LE; off = 2; }
        else if (b.length >= 2 && (b[0] & 255) == 0xFE && (b[1] & 255) == 0xFF) { cs = StandardCharsets.UTF_16BE; off = 2; }
        else {
            String head = new String(b, 0, Math.min(b.length, 200), StandardCharsets.ISO_8859_1);
            Matcher m = Pattern.compile("<\\?xml[^>]*encoding\\s*=\\s*[\"']([\\w.-]+)[\"']", Pattern.CASE_INSENSITIVE).matcher(head);
            if (m.find()) {
                try { cs = Charset.forName(m.group(1)); } catch (Exception ignored) {}
            }
        }
        return new String[]{new String(b, off, b.length - off, cs), cs.name()};
    }

    /** UTF-8 bytes; rewrites a non-UTF-8 encoding declaration so it stays truthful. */
    static byte[] encode(String s) {
        Matcher m = Pattern.compile("^(\\s*<\\?xml[^>]*encoding\\s*=\\s*[\"'])([\\w.-]+)([\"'])", Pattern.CASE_INSENSITIVE).matcher(s);
        if (m.find() && !m.group(2).equalsIgnoreCase("utf-8")) s = m.group(1) + "utf-8" + m.group(3) + s.substring(m.end());
        return s.getBytes(StandardCharsets.UTF_8);
    }

    // ---------------- well-formedness ----------------
    /** null when the XML parses, otherwise a short reason. Never touches the network. */
    static String wellFormed(String xml) {
        try {
            SAXParserFactory f = SAXParserFactory.newInstance();
            f.setNamespaceAware(false);
            f.setValidating(false);
            try { f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false); } catch (Throwable ignored) {}
            try { f.setFeature("http://xml.org/sax/features/external-general-entities", false); } catch (Throwable ignored) {}
            try { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false); } catch (Throwable ignored) {}
            SAXParser p = f.newSAXParser();
            p.parse(new InputSource(new StringReader(stripBom(xml))), new DefaultHandler() {
                @Override public InputSource resolveEntity(String pub, String sys) { return new InputSource(new ByteArrayInputStream(new byte[0])); }
            });
            return null;
        } catch (Throwable t) {
            String m = t.getMessage();
            if (m == null) m = t.getClass().getSimpleName();
            m = m.replaceAll("\\s+", " ").trim();
            return m.length() > 120 ? m.substring(0, 120) + "…" : m;
        }
    }

    static String stripBom(String s) { return s.length() > 0 && s.charAt(0) == '\uFEFF' ? s.substring(1) : s; }

    // ---------------- entities ----------------
    static final Map<String, Integer> ENT = new HashMap<>();
    static {
        String[] e = {
            "AElig", "198", "Aacute", "193", "Acirc", "194", "Agrave", "192", "Alpha", "913", "Aring", "197", "Atilde", "195", "Auml", "196",
            "Beta", "914", "Ccedil", "199", "Chi", "935", "Dagger", "8225", "Delta", "916", "ETH", "208", "Eacute", "201", "Ecirc", "202",
            "Egrave", "200", "Epsilon", "917", "Eta", "919", "Euml", "203", "Gamma", "915", "Iacute", "205", "Icirc", "206", "Igrave", "204",
            "Iota", "921", "Iuml", "207", "Kappa", "922", "Lambda", "923", "Mu", "924", "Ntilde", "209", "Nu", "925", "OElig", "338", "Oacute", "211",
            "Ocirc", "212", "Ograve", "210", "Omega", "937", "Omicron", "927", "Oslash", "216", "Otilde", "213", "Ouml", "214", "Phi", "934",
            "Pi", "928", "Prime", "8243", "Psi", "936", "Rho", "929", "Scaron", "352", "Sigma", "931", "THORN", "222", "Tau", "932", "Theta", "920",
            "Uacute", "218", "Ucirc", "219", "Ugrave", "217", "Upsilon", "933", "Uuml", "220", "Xi", "926", "Yacute", "221", "Yuml", "376",
            "Zeta", "918", "aacute", "225", "acirc", "226", "acute", "180", "aelig", "230", "agrave", "224", "alefsym", "8501", "alpha", "945",
            "and", "8743", "ang", "8736", "aring", "229", "asymp", "8776", "atilde", "227", "auml", "228", "bdquo", "8222", "beta", "946",
            "brvbar", "166", "bull", "8226", "cap", "8745", "ccedil", "231", "cedil", "184", "cent", "162", "chi", "967", "circ", "710",
            "clubs", "9827", "cong", "8773", "copy", "169", "crarr", "8629", "cup", "8746", "curren", "164", "dArr", "8659", "dagger", "8224",
            "darr", "8595", "deg", "176", "delta", "948", "diams", "9830", "divide", "247", "eacute", "233", "ecirc", "234", "egrave", "232",
            "empty", "8709", "emsp", "8195", "ensp", "8194", "epsilon", "949", "equiv", "8801", "eta", "951", "eth", "240", "euml", "235",
            "euro", "8364", "exist", "8707", "fnof", "402", "forall", "8704", "frac12", "189", "frac14", "188", "frac34", "190", "frasl", "8260",
            "gamma", "947", "ge", "8805", "hArr", "8660", "harr", "8596", "hearts", "9829", "hellip", "8230", "iacute", "237", "icirc", "238",
            "iexcl", "161", "igrave", "236", "image", "8465", "infin", "8734", "int", "8747", "iota", "953", "iquest", "191", "isin", "8712",
            "iuml", "239", "kappa", "954", "lArr", "8656", "lambda", "955", "lang", "9001", "laquo", "171", "larr", "8592", "lceil", "8968",
            "ldquo", "8220", "le", "8804", "lfloor", "8970", "lowast", "8727", "loz", "9674", "lrm", "8206", "lsaquo", "8249", "lsquo", "8216",
            "macr", "175", "mdash", "8212", "micro", "181", "middot", "183", "minus", "8722", "mu", "956", "nabla", "8711", "nbsp", "160",
            "ndash", "8211", "ne", "8800", "ni", "8715", "not", "172", "notin", "8713", "nsub", "8836", "ntilde", "241", "nu", "957", "oacute", "243",
            "ocirc", "244", "oelig", "339", "ograve", "242", "oline", "8254", "omega", "969", "omicron", "959", "oplus", "8853", "or", "8744",
            "ordf", "170", "ordm", "186", "oslash", "248", "otilde", "245", "otimes", "8855", "ouml", "246", "para", "182", "part", "8706",
            "permil", "8240", "perp", "8869", "phi", "966", "pi", "960", "piv", "982", "plusmn", "177", "pound", "163", "prime", "8242",
            "prod", "8719", "prop", "8733", "psi", "968", "rArr", "8658", "radic", "8730", "rang", "9002", "raquo", "187", "rarr", "8594",
            "rceil", "8969", "rdquo", "8221", "real", "8476", "reg", "174", "rfloor", "8971", "rho", "961", "rlm", "8207", "rsaquo", "8250",
            "rsquo", "8217", "sbquo", "8218", "scaron", "353", "sdot", "8901", "sect", "167", "shy", "173", "sigma", "963", "sigmaf", "962",
            "sim", "8764", "spades", "9824", "sub", "8834", "sube", "8838", "sum", "8721", "sup", "8835", "sup1", "185", "sup2", "178", "sup3", "179",
            "supe", "8839", "szlig", "223", "tau", "964", "there4", "8756", "theta", "952", "thetasym", "977", "thinsp", "8201", "thorn", "254",
            "tilde", "732", "times", "215", "trade", "8482", "uArr", "8657", "uacute", "250", "uarr", "8593", "ucirc", "251", "ugrave", "249",
            "uml", "168", "upsih", "978", "upsilon", "965", "uuml", "252", "weierp", "8472", "xi", "958", "yacute", "253", "yen", "165", "yuml", "255",
            "zeta", "950", "zwj", "8205", "zwnj", "8204"
        };
        for (int i = 0; i < e.length; i += 2) ENT.put(e[i], Integer.parseInt(e[i + 1]));
    }

    /** Turns HTML-only named entities (&nbsp; &mdash; …) into numeric ones, which every XML parser accepts. */
    static String fixEntities(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = Pattern.compile("&([A-Za-z][A-Za-z0-9]{1,8});").matcher(s);
        StringBuffer sb = null;
        while (m.find()) {
            Integer cp = ENT.get(m.group(1));
            if (cp == null) continue;
            if (sb == null) sb = new StringBuffer();
            m.appendReplacement(sb, "&#" + cp + ";");
        }
        if (sb == null) return s;
        m.appendTail(sb);
        return sb.toString();
    }

    static String unescape(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|[A-Za-z][A-Za-z0-9]{1,8});").matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String e = m.group(1), r = null;
            try {
                if (e.startsWith("#x") || e.startsWith("#X")) r = new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
                else if (e.startsWith("#")) r = new String(Character.toChars(Integer.parseInt(e.substring(1))));
                else if (e.equals("amp")) r = "&";
                else if (e.equals("lt")) r = "<";
                else if (e.equals("gt")) r = ">";
                else if (e.equals("quot")) r = "\"";
                else if (e.equals("apos")) r = "'";
                else if (ENT.containsKey(e)) r = new String(Character.toChars(ENT.get(e)));
            } catch (Exception ignored) {}
            m.appendReplacement(sb, Matcher.quoteReplacement(r == null ? m.group() : r));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }
    static String escA(String s) { return esc(s).replace("\"", "&quot;"); }

    // ---------------- text ----------------
    /** Visible text of an XHTML page (body only), whitespace collapsed. */
    static String text(String html) {
        String b = html;
        Matcher m = Pattern.compile("<body\\b[^>]*>(.*)</body\\s*>", F).matcher(html);
        if (m.find()) b = m.group(1);
        b = b.replaceAll("(?is)<(script|style|head)\\b.*?</\\1\\s*>", " ");
        b = b.replaceAll("(?s)<!--.*?-->", " ");
        b = b.replaceAll("(?is)</?(p|div|br|h[1-6]|li|tr|td|section|blockquote|hr)\\b[^>]*>", "\n");
        b = b.replaceAll("(?s)<[^>]+>", "");
        b = unescape(b).replace('\u00A0', ' ');
        return b.replaceAll("[ \\t\\x0B\\f\\r]+", " ").replaceAll(" ?\\n[ \\n]*", "\n").trim();
    }

    static String strip(String htmlFragment) {
        return unescape(htmlFragment.replaceAll("(?s)<[^>]+>", " ")).replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
    }

    static int words(String text) {
        int n = 0;
        boolean in = false;
        for (int i = 0; i < text.length(); i++) {
            boolean w = Character.isLetterOrDigit(text.charAt(i));
            if (w && !in) n++;
            in = w;
        }
        return n;
    }

    private static final Map<String, Pattern> ATTR = new java.util.concurrent.ConcurrentHashMap<>();

    /** Attribute value from one tag's text, or null. */
    static String attr(String tag, String name) {
        Pattern p = ATTR.get(name);
        if (p == null) {
            p = Pattern.compile("[\\s<\"']" + Pattern.quote(name) + "\\s*=\\s*(\"([^\"]*)\"|'([^']*)')", Pattern.CASE_INSENSITIVE);
            if (ATTR.size() < 200) ATTR.put(name, p);      // a handful of names, asked for thousands of times a book
        }
        Matcher m = p.matcher(tag);
        if (!m.find()) return null;
        return unescape(m.group(2) != null ? m.group(2) : m.group(3));
    }

    /** epub:type tokens on <body> and on the first sectioning element. */
    static Set<String> types(String html) {
        Set<String> out = new HashSet<>();
        Matcher m = Pattern.compile("<(body|section|article|div|nav)\\b[^>]*>", F).matcher(html);
        int seen = 0;
        while (m.find() && seen < 3) {
            String tag = m.group();
            String t = attr(tag, "epub:type");
            if (t != null) for (String s : t.trim().toLowerCase(Locale.ROOT).split("\\s+")) if (!s.isEmpty()) out.add(s);
            if (!m.group(1).equalsIgnoreCase("body")) seen++;
            if (seen >= 1 && !m.group(1).equalsIgnoreCase("body")) break;
        }
        return out;
    }

    /** The id of the first sectioning element, lowercased, or "". */
    static String firstSectionId(String html) {
        Matcher m = Pattern.compile("<(section|article|div)\\b[^>]*>", F).matcher(html);
        if (m.find()) { String id = attr(m.group(), "id"); if (id != null) return id.toLowerCase(Locale.ROOT); }
        return "";
    }

    /** Text of the first h1–h3, or null. */
    static String firstHeading(String html) {
        Matcher m = Pattern.compile("<(h[1-3])\\b[^>]*>(.*?)</\\1\\s*>", F).matcher(html);
        while (m.find()) {
            String t = strip(m.group(2).replaceAll("(?is)<br\\s*/?>", " "));
            if (!t.isEmpty()) return t;
        }
        return null;
    }

    private static final Pattern ID_OPEN = Pattern.compile("[\\s\"'](?:id|name|xml:id)\\s*=\\s*[\"']\\z");

    /**
     * True when the page has id="…", name="…" or xml:id="…" with this value: the same answer as searching the
     * page for [\s"'](?:id|name|xml:id)\s*=\s*["']ID["']. It looks for the value itself first and then checks
     * the few characters in front of it, because a page is asked about every contents entry and link that
     * points into it, and building and running a pattern over the whole page each time was slow.
     */
    static boolean hasId(String html, String id) {
        int n = html.length(), len = id.length();
        if (len == 0) return Pattern.compile("[\\s\"'](?:id|name|xml:id)\\s*=\\s*[\"'][\"']").matcher(html).find();
        for (int i = html.indexOf(id); i >= 0; i = html.indexOf(id, i + 1)) {
            if (i == 0 || i + len >= n || !quote(html.charAt(i - 1)) || !quote(html.charAt(i + len))) continue;
            int e = i - 1;                                     // the opening quote
            while (e > 0 && maybeSpace(html.charAt(e - 1))) e--;
            if (e == 0 || html.charAt(e - 1) != '=') continue;
            e--;
            while (e > 0 && maybeSpace(html.charAt(e - 1))) e--;
            // e is where the attribute name ends; the longest opening is one character and then "xml:id"
            if (ID_OPEN.matcher(html.substring(Math.max(0, e - 7), i)).find()) return true;
        }
        return false;
    }

    private static boolean quote(char c) { return c == '"' || c == '\''; }

    /** Anything a pattern's \s could take, on the JVM or on Android (where \s also takes Unicode spaces). */
    private static boolean maybeSpace(char c) {
        return c == ' ' || (c >= 9 && c <= 13) || (c >= 0x80 && (c == 0x85 || Character.isSpaceChar(c) || Character.isWhitespace(c)));
    }

    // ---------------- paths / references ----------------
    static String dirOf(String p) { int i = p.lastIndexOf('/'); return i < 0 ? "" : p.substring(0, i + 1); }
    static String baseName(String p) { int i = p.lastIndexOf('/'); return i < 0 ? p : p.substring(i + 1); }
    static String stem(String p) { String b = baseName(p); int i = b.lastIndexOf('.'); return i <= 0 ? b : b.substring(0, i); }

    static boolean external(String ref) {
        String r = ref.trim().toLowerCase(Locale.ROOT);
        return r.isEmpty() || r.startsWith("#") || r.startsWith("data:") || r.startsWith("mailto:") || r.startsWith("tel:")
                || r.startsWith("javascript:") || r.startsWith("kindle:") || r.matches("^[a-z][a-z0-9+.-]*://.*") || r.startsWith("//");
    }

    /** Zip path a reference points to (no fragment/query), or null for external links. */
    static String target(String baseDir, String ref) {
        if (external(ref)) return null;
        String r = ref.trim();
        int h = r.indexOf('#');
        if (h >= 0) r = r.substring(0, h);
        int q = r.indexOf('?');
        if (q >= 0) r = r.substring(0, q);
        if (r.isEmpty()) return null;
        return EpubWriter.resolve(baseDir, r);
    }

    static String fragment(String ref) { int h = ref.indexOf('#'); return h < 0 ? null : EpubWriter.decode(ref.substring(h + 1)); }

    /** Relative URL from a directory to a zip path, percent-encoding what must be. */
    static String relative(String fromDir, String toPath) {
        String[] a = fromDir.isEmpty() ? new String[0] : fromDir.split("/");
        String[] b = toPath.split("/");
        int i = 0;
        while (i < a.length && i < b.length - 1 && a[i].equals(b[i])) i++;
        StringBuilder sb = new StringBuilder();
        for (int k = i; k < a.length; k++) sb.append("../");
        for (int k = i; k < b.length; k++) { if (k > i) sb.append('/'); sb.append(urlEncode(b[k])); }
        return sb.toString();
    }

    static String urlEncode(String seg) {
        StringBuilder sb = new StringBuilder();
        for (byte x : seg.getBytes(StandardCharsets.UTF_8)) {
            int c = x & 255;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || "-._~!$'()*+,;=@".indexOf(c) >= 0) sb.append((char) c);
            else sb.append('%').append(String.format("%02X", c));
        }
        return sb.toString();
    }

    interface Remap { /** New zip path for an old one, or null to leave the reference alone. */ String map(String path); }

    static final Pattern REF = Pattern.compile("(\\b(?:href|src|xlink:href|poster|data)\\s*=\\s*)(\"([^\"]*)\"|'([^']*)')", Pattern.CASE_INSENSITIVE);
    static final Pattern CSSURL = Pattern.compile("(url\\(\\s*)(\"([^\"]*)\"|'([^']*)'|([^)\"'\\s]+))(\\s*\\))", Pattern.CASE_INSENSITIVE);

    static final Pattern IMPORT = Pattern.compile("@import\\s+[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    /** Every local file a page or stylesheet refers to. */
    static Set<String> refs(String text, String baseDir) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = REF.matcher(text);
        while (m.find()) { String t = target(baseDir, unescape(m.group(3) != null ? m.group(3) : m.group(4))); if (t != null) out.add(t); }
        m = CSSURL.matcher(text);
        while (m.find()) {
            String v = m.group(3) != null ? m.group(3) : m.group(4) != null ? m.group(4) : m.group(5);
            String t = target(baseDir, v);
            if (t != null) out.add(t);
        }
        m = IMPORT.matcher(text);
        while (m.find()) { String t = target(baseDir, m.group(1)); if (t != null) out.add(t); }
        return out;
    }

    /** Rewrites references whose target the remap moves; everything else is left byte-for-byte. */
    static String remap(String text, String baseDir, Remap r) {
        StringBuffer sb = new StringBuffer();
        Matcher m = REF.matcher(text);
        boolean any = false;
        while (m.find()) {
            String raw = m.group(3) != null ? m.group(3) : m.group(4);
            String val = unescape(raw);
            String t = target(baseDir, val);
            String n = t == null ? null : r.map(t);
            if (n == null) { m.appendReplacement(sb, Matcher.quoteReplacement(m.group())); continue; }
            int h = val.indexOf('#');
            String nv = relative(baseDir, n) + (h >= 0 ? val.substring(h) : "");
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + "\"" + escA(nv) + "\""));
            any = true;
        }
        m.appendTail(sb);
        String s = sb.toString();
        sb = new StringBuffer();
        m = CSSURL.matcher(s);
        while (m.find()) {
            String v = m.group(3) != null ? m.group(3) : m.group(4) != null ? m.group(4) : m.group(5);
            String t = target(baseDir, v);
            String n = t == null ? null : r.map(t);
            if (n == null) { m.appendReplacement(sb, Matcher.quoteReplacement(m.group())); continue; }
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + "\"" + relative(baseDir, n) + "\"" + m.group(6)));
            any = true;
        }
        m.appendTail(sb);
        return any ? sb.toString() : text;
    }

    // ---------------- labels ----------------
    static final Pattern ROMAN = Pattern.compile("^(?=[IVXLC])(C{0,2})(XC|XL|L?X{0,3})(IX|IV|V?I{0,3})$");
    static final Set<String> SMALL = new HashSet<>(Arrays.asList("a", "an", "the", "of", "in", "and", "to", "for", "on", "at", "by", "or", "but", "nor", "with", "from", "as", "vs"));

    static boolean isRoman(String s) { return ROMAN.matcher(s).matches(); }

    static boolean allCaps(String s) {
        int letters = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) { letters++; if (Character.isLowerCase(c)) return false; }
        }
        return letters >= 2;
    }

    /** "THE LONG NIGHT" → "The Long Night"; Roman numerals stay upper-case. */
    static String titleCase(String s) {
        String[] w = s.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        boolean seenWord = false;
        for (int i = 0; i < w.length; i++) {
            if (i > 0) sb.append(' ');
            String x = w[i];
            String core = x.replaceAll("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$", "");
            if (core.isEmpty()) { sb.append(x); continue; }
            String lower = core.toLowerCase(Locale.ROOT);
            String out;
            if (isRoman(core)) out = core;
            else if (seenWord && i < w.length - 1 && SMALL.contains(lower) && !w[i - 1].matches(".*[:.!?\u2014\u2013]$")) out = lower;
            else out = capWord(lower);
            if (Character.isLetter(core.charAt(0))) seenWord = true;
            int at = x.indexOf(core);
            sb.append(x, 0, at).append(out).append(x.substring(at + core.length()));
        }
        return sb.toString();
    }

    static String capWord(String lower) {
        StringBuilder sb = new StringBuilder();
        boolean up = true;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (up && Character.isLetter(c)) { sb.append(Character.toUpperCase(c)); up = false; }
            else sb.append(c);
            if (c == '-' || c == '\u2014' || c == '\u2013' || c == '/') up = true;
        }
        return sb.toString();
    }
}
