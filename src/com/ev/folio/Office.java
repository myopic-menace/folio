package com.ev.folio;

import java.util.*;
import java.util.zip.ZipFile;

/** Word, Excel and PowerPoint (OOXML) → html sections for the reader. Pure Java so it can be tested off-device. */
final class Office {
    private Office() {}

    static final class Section { String html; String cls; long size; }
    static final class Toc { String title, frag; int depth, sec; }
    static final class Doc {
        final List<Section> sections = new ArrayList<>();
        final List<Toc> toc = new ArrayList<>();
    }

    static boolean is(String fmt) { return "docx".equals(fmt) || "xlsx".equals(fmt) || "pptx".equals(fmt); }

    static String format(String lowerName) {
        String n = lowerName;
        if (n.endsWith(".docx") || n.endsWith(".docm") || n.endsWith(".dotx") || n.endsWith(".dotm")) return "docx";
        if (n.endsWith(".xlsx") || n.endsWith(".xlsm") || n.endsWith(".xltx") || n.endsWith(".xltm")) return "xlsx";
        if (n.endsWith(".pptx") || n.endsWith(".pptm") || n.endsWith(".ppsx") || n.endsWith(".ppsm") || n.endsWith(".potx") || n.endsWith(".potm")) return "pptx";
        return null;
    }

    static String formatOfMime(String mime) {
        if (mime == null) return null;
        String m = mime.toLowerCase(Locale.ROOT);
        if (m.contains("wordprocessingml") || m.contains("ms-word.document.macroenabled") || m.contains("ms-word.template.macroenabled")) return "docx";
        if (m.contains("spreadsheetml") || m.contains("ms-excel.sheet.macroenabled") || m.contains("ms-excel.template.macroenabled")) return "xlsx";
        if (m.contains("presentationml") || m.contains("ms-powerpoint.presentation.macroenabled") || m.contains("ms-powerpoint.slideshow.macroenabled")) return "pptx";
        return null;
    }

    /** Message for the old binary formats, or null. */
    static String legacy(String lowerName) {
        if (lowerName.endsWith(".doc")) return "Folio can't open old .doc files — save it as .docx";
        if (lowerName.endsWith(".xls")) return "Folio can't open old .xls files — save it as .xlsx";
        if (lowerName.endsWith(".ppt") || lowerName.endsWith(".pps")) return "Folio can't open old .ppt files — save it as .pptx";
        return null;
    }

    static Doc convert(ZipFile z, String fmt) throws Exception {
        Doc d;
        switch (fmt) {
            case "docx": d = new Docx(z).convert(); break;
            case "xlsx": d = new Xlsx(z).convert(); break;
            case "pptx": d = new Pptx(z).convert(); break;
            default: throw new IllegalArgumentException(fmt);
        }
        if (d.sections.isEmpty()) {
            Section s = new Section();
            s.html = "<p class=\"empty-doc\">This file is empty.</p>";
            s.cls = "folio-doc folio-office";
            d.sections.add(s);
        }
        for (Section s : d.sections) s.size = Math.max(1, s.html.length());
        return d;
    }

    /** {title, author}; title may be empty. Throws if this isn't a readable package. */
    static String[] meta(ZipFile z, String fmt) throws Exception {
        String main = Ooxml.mainPart(z, fmt.equals("docx") ? "word/document.xml" : fmt.equals("xlsx") ? "xl/workbook.xml" : "ppt/presentation.xml");
        if (z.getEntry(main) == null) throw new java.io.IOException("not an office file");
        String[] c = Ooxml.core(z);
        String t = c[0];
        if (t.toLowerCase(Locale.ROOT).matches("(untitled|presentation|powerpoint presentation|document|book\\d*|sheet\\d*|slide \\d+)")) t = "";
        String a = c[1];
        if (a.toLowerCase(Locale.ROOT).matches("(openpyxl|python-docx|python-pptx|apache poi|.*office user|windows user|user|admin|administrator|author|unknown|libreoffice.*|aspose.*|microsoft.*)")) a = "";
        return new String[]{t, a};
    }

    /** The thumbnail Office saved with the file, if any. */
    static byte[] thumbnail(ZipFile z) {
        Map<String, Ooxml.Rel> r = Ooxml.rels(z, "");
        Ooxml.Rel t = Ooxml.relOfType(r, "/thumbnail");
        String path = t != null ? t.target : "docProps/thumbnail.jpeg";
        try { return Ooxml.bytes(z, path); } catch (Exception e) { return null; }
    }
}
