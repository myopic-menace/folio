package com.ev.folio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** PDFs as text: the words in their order, the way back to the pages, printed page numbers and locked files. Run it with -Dfile.encoding=UTF-8. */
public class FT {
    static int bad, all;
    static void ok(boolean v, String what) { all++; if (!v) { bad++; System.out.println("FAIL " + what); } }
    static void eq(Object a, Object b, String what) { ok(a == null ? b == null : a.equals(b), what + ": wanted «" + a + "», got «" + b + "»"); }

    /** A PDF from its objects, written plainly. */
    static File pdf(String trailer, List<byte[]> objects) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write("%PDF-1.4\n".getBytes("ISO-8859-1"));
        int[] at = new int[objects.size()];
        for (int i = 0; i < at.length; i++) { at[i] = o.size(); o.write(((i + 1) + " 0 obj\n").getBytes("ISO-8859-1")); o.write(objects.get(i)); o.write("\nendobj\n".getBytes("ISO-8859-1")); }
        int x = o.size();
        o.write(("xref\n0 " + (at.length + 1) + "\n0000000000 65535 f \n").getBytes("ISO-8859-1"));
        for (int a : at) o.write(String.format("%010d 00000 n \n", a).getBytes("ISO-8859-1"));
        o.write(("trailer\n<< /Size " + (at.length + 1) + " /Root 1 0 R " + trailer + " >>\nstartxref\n" + x + "\n%%EOF").getBytes("ISO-8859-1"));
        File f = File.createTempFile("folio", ".pdf");
        f.deleteOnExit();
        Files.write(f.toPath(), o.toByteArray());
        return f;
    }
    static byte[] b(String s) { return s.getBytes(StandardCharsets.ISO_8859_1); }
    static String line(float x, float y, float size, String s) { return "BT /F1 " + size + " Tf " + x + " " + y + " Td (" + s.replace("(", "\\(").replace(")", "\\)") + ") Tj ET\n"; }

    /** Pages of 400 by 600 points, each with these drawing orders. */
    static File book(String root, List<String> pages) throws IOException {
        List<byte[]> o = new ArrayList<>();
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pages.size(); i++) kids.append(4 + i * 2).append(" 0 R ");
        o.add(b("<< /Type /Catalog /Pages 2 0 R " + root + " >>"));
        o.add(b("<< /Type /Pages /Count " + pages.size() + " /Kids [" + kids + "] >>"));
        o.add(b("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"));
        for (int i = 0; i < pages.size(); i++) {
            o.add(b("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 600] /Resources << /Font << /F1 3 0 R >> >> /Contents " + (5 + i * 2) + " 0 R >>"));
            o.add(b("<< /Length " + pages.get(i).length() + " >>\nstream\n" + pages.get(i) + "\nendstream"));
        }
        return pdf("", o);
    }

    static final String[] LINES = {"Nobody in the house had expected anything of this day, and so it", "came as a surprise when the letter lay on the mat, damp and extra-", "ordinarily thick, with a stamp that none of them had seen before.",
            "It was the youngest who picked it up. She held it against the light", "of the window, turned it over twice and then put it on the table where", "it stayed until the evening, when everybody had come home at last."};

    /** Two pages without a number, then pages numbered from 1; a header on each; a paragraph that goes on over every page. */
    static List<String> story(int n) {
        List<String> out = new ArrayList<>();
        for (int p = 0; p < n; p++) {
            StringBuilder s = new StringBuilder();
            if (p >= 2) s.append(line(150, 570, 9, "The Letter")).append(line(195, 30, 9, String.valueOf(p - 1)));
            float y = 530;
            if (p % 4 == 2) { s.append(line(40, y, 18, "Chapter " + (p / 4 + 1))); y -= 40; }
            if (p == 0) { s.append(line(54, y, 11, "This is an extraordinarily short word before the story.")); y -= 14; }
            for (int k = 0; k < 5; k++) for (int i = 0; i < 6; i++) { s.append(line(i == 0 || i == 3 ? 54 : 40, y, 11, LINES[i])); y -= 14; }
            for (int i = 0; i < 2; i++) { s.append(line(i == 0 ? 54 : 40, y, 11, LINES[i])); y -= 14; }         // "extra-" is the last word on the page
            out.add(s.toString());
        }
        return out;
    }

    static PdfFlow flow(File f, String password) throws IOException { try (PdfInk k = new PdfInk(f, password)) { return PdfFlow.make(k, null); } }

    public static void main(String[] args) throws Exception {
        // ---- the words, and the way back to the pages ----
        File f = book("", story(12));
        PdfFlow w = flow(f, null);
        StringBuilder text = new StringBuilder();
        for (PdfFlow.Section s : w.sections) { String t = TextIndex.ofHtml(s.html); eq(s.length, t.length(), "letters counted as the page counts them"); text.append(t); }
        String t = text.toString();
        ok(t.contains("damp and extraordinarily thick, with a stamp that none of them"), "a word cut at a line's end is whole again");
        ok(!t.contains("The Letter"), "the header of every page is left out");
        ok(t.contains("the letter lay on the mat"), "but not the same words in a sentence");
        ok(!t.matches("(?s).*home at last\\. ?[0-9].*"), "page numbers are left out");
        ok(w.sections.get(0).html.contains("<h"), "a line in large letters is a heading");
        eq(3, w.toc.size(), "the headings make the contents");
        ok(w.worth(), "worth reading as text");
        int at = 0, tried = 0;
        for (int sec = 0; sec < w.sections.size(); sec++) {
            String x = TextIndex.ofHtml(w.sections.get(sec).html);
            for (at = x.indexOf("picked it up. She held it against the light of the window"); at >= 0; at = x.indexOf("picked it up. She", at + 9)) {
                int end = Math.min(x.length(), at + 57);
                List<PdfFlow.Mark> m = w.marks(sec, at, end, x);
                eq(1, m.size(), "a passage on one page has one mark");
                eq(8, m.get(0).rects.length, "over two lines, two boxes");
                int[] back = w.under(m.get(0).page, m.get(0).rects);
                ok(back != null && back[0] == sec && back[1] == at && back[2] == end, "marked on the page it is the same words in the text: " + Arrays.toString(back) + " for " + at + "-" + end);
                float[] p = w.onPage(sec, at);
                int[] in = w.inText((int) p[0], p[1]);
                ok(in[0] == sec && in[1] <= at && at - in[1] < 80, "the place on the page leads back to its line");
                tried++;
            }
            at = x.indexOf("damp and extraordinarily");
            if (at >= 0) {
                // the last paragraph of a page goes on over it
                int last = x.lastIndexOf("damp and extra", x.length() - 40);
                List<PdfFlow.Mark> m = w.marks(sec, last, Math.min(x.length(), last + 24), x);
                ok(m.size() >= 1, "a passage at the foot of a page is found");
            }
        }
        ok(tried > 50, "places tried: " + tried);
        // every single letter that can be marked has a place on the pages, also what stands on none of them
        int alone = 0;
        for (int sec = 0; sec < w.sections.size(); sec++) {
            String x = TextIndex.ofHtml(w.sections.get(sec).html);
            for (int i = 0; i < x.length(); i++) {
                if (!w.marks(sec, i, i + 1, x).isEmpty()) continue;
                alone++;
                List<PdfFlow.Mark> m = w.beside(sec, i, i + 1, x);
                int[] back = m.isEmpty() ? null : w.under(m.get(0).page, m.get(0).rects);
                if (back == null || back[0] != sec || Math.min(Math.abs(back[1] - i), Math.abs(back[2] - i)) > 3) ok(false, "the word beside letter " + i + ": " + Arrays.toString(back));
            }
        }
        ok(alone > 100, "letters without a place of their own: " + alone);
        ByteArrayOutputStream kept = new ByteArrayOutputStream();
        w.write(new DataOutputStream(kept));
        PdfFlow again = PdfFlow.read(new DataInputStream(new ByteArrayInputStream(kept.toByteArray())));
        eq(w.sections.size(), again.sections.size(), "kept and read again");
        eq(w.sections.get(0).html, again.sections.get(0).html, "the same words");
        eq(Arrays.toString(w.labels), Arrays.toString(again.labels), "the same page numbers");
        eq(Arrays.toString(w.onPage(0, 500)), Arrays.toString(again.onPage(0, 500)), "the same places");

        // ---- what stands at the top and foot of every page: running titles go, words of the book stay ----
        String[] food = {"Porridge", "Apple pie", "Leek soup", "Brown bread", "Roast hen", "Plum jam", "Barley broth"};
        String[][] kinds = {
            // at the top, its size, at the foot, its size, a page number below; and whether the words marked with xx stay
            {"Day #1 xx", "20", "", "9", "", "stay"}, {"Day #1 xx", "11", "", "9", "", "stay"}, {"Day #1 xx", "11", "", "9", "#9", "stay"},
            {"Recipe #1: Pie xx", "17", "", "9", "#1", "stay"}, {"@ xx", "17", "", "9", "#1", "stay"}, {"@ xx", "17", "", "9", "", "stay"},
            {"", "9", "#1. Ibid., p. #4. xx", "8.5", "", "stay"}, {"", "9", "#5 Letter to a friend, p. #30. xx", "8.5", "#1", "stay"}, {"", "9", "* So says the @ man. xx", "8.5", "#1", "stay"},
            {"The Hound xx #7", "9", "", "9", "", "go"}, {"The Hound xx #7", "11", "", "9", "", "go"}, {"#7 THE HOUND XX", "9", "", "9", "", "go"},
            {"The Hound xx", "17", "", "9", "#1", "go"}, {"Chapter 3 xx", "9", "", "9", "#1", "go"}, {"", "9", "Report xx page #1 of 21", "9", "", "go"}, {"", "9", "#1 The Hound xx", "9", "", "go"}};
        for (String[] k : kinds) {
            List<String> pp = new ArrayList<>();
            for (int p = 0; p < 21; p++) {
                String[] say = {k[0], k[2], k[4]};
                for (int i = 0; i < 3; i++) {
                    say[i] = say[i].replace("@", food[p % 7]).replace("#30", "" + (p * 7 + 30)).replace("#1", "" + (p + 1)).replace("#4", "" + (p * 3 + 4)).replace("#5", "" + (p * 2 + 5)).replace("#7", "" + (p + 7)).replace("#9", "" + (p + 9));
                }
                StringBuilder o = new StringBuilder();
                if (!say[0].isEmpty()) o.append(line(40, 560, Float.parseFloat(k[1]), say[0]));
                for (int i = 0; i < 30; i++) o.append(line(i % 6 == 0 || i % 6 == 3 ? 54 : 40, 520 - i * 14, 11, LINES[i % 6]));
                if (!say[1].isEmpty()) o.append(line(40, 70, Float.parseFloat(k[3]), say[1]));
                if (!say[2].isEmpty()) o.append(line(195, 30, 9, say[2]));
                pp.add(o.toString());
            }
            StringBuilder o = new StringBuilder();
            for (PdfFlow.Section x : flow(book("", pp), null).sections) o.append(TextIndex.ofHtml(x.html));
            eq(k[5].equals("stay") ? 21 : 0, o.toString().split("(?i)xx", -1).length - 1, "of 21 pages with \u201c" + (k[0] + k[2]) + "\u201d in size " + (k[0].isEmpty() ? k[3] : k[1]) + ", kept");
        }

        // ---- short paragraphs one after another ----
        List<String> talk = new ArrayList<>();
        String[] said = {">\u0093What do you make of it, now that you have seen it all?\u0094", ">Holmes was sitting with his back to me, and I had given him no", "sign of my occupation at all.", ">\u0093How did you know what I was doing?\u0094", ">\u0093I have a well polished pot in front of me.\u0094",
                ">He laughed, and turned the stick over in his long and thin hands", "before he put it down."};
        for (int p = 0; p < 7; p++) { StringBuilder o = new StringBuilder(); for (int i = 0; i < 30; i++) { String l = said[(p * 30 + i) % 7];       // no two pages begin alike, or that line is a running title
            o.append(line(l.startsWith(">") ? 54 : 40, 540 - i * 14, 11, l.replace(">", "").replace('\u0093', '"').replace('\u0094', '"'))); } talk.add(o.toString()); }
        String spoken = "";
        for (PdfFlow.Section x : flow(book("", talk), null).sections) spoken += x.html.replaceAll("<span id=[^>]*></span>", "");
        for (String one : new String[]{"seen it all?", "no sign of my occupation at all.", "I was doing?", "in front of me.", "hands before he put it down."})
            eq(30, spoken.split(java.util.regex.Pattern.quote(one) + "[^<]{0,7}</p>", -1).length - 1, "paragraphs that end with \u201c" + one + "\u201d");

        // ---- printed page numbers ----
        PdfNumbers n = new PdfNumbers(w.labels, 12);
        eq("Page 1 (3 of 12)", n.place(2), "the number on the page and where it is");
        eq("Page 1 of 12", n.place(0), "a page without one");
        eq("Page 1 of 12", n.name(0), "never mistaken for the page numbered 1");
        eq("Page 10", n.name(11), "in lists");
        eq(9, n.find("8"), "the page that says 8"); eq(2, n.find(" 1 "), "the page that says 1"); eq(-1, n.find("11"), "there is no page 11"); eq(-1, n.find("x"), "nor x"); eq(-1, n.find(""), "nor nothing");
        try (PdfInk k = new PdfInk(book("/PageLabels << /Nums [0 << /S /r >> 4 << /S /D /St 7 >> 8 << /S /D /P (A-) >>] >>", story(12)), null)) { n = PdfNumbers.of(k); }
        eq("Page ii (2 of 12)", n.place(1), "small Roman numbers, as the file says"); eq("Page 7 (5 of 12)", n.place(4), "starting at 7"); eq("Page A-1 (9 of 12)", n.place(8), "with letters in front");
        eq(2, n.find("III"), "found in capitals too"); ok(n.letters(), "a number pad won't do");
        List<String> plain = new ArrayList<>();
        for (int p = 0; p < 12; p++) plain.add(line(40, 500, 11, "It was " + (1900 + p * 7) + " and " + p * 3 + " people came.") + line(195, 30, 9, String.valueOf(p + 1)));
        try (PdfInk k = new PdfInk(book("", plain), null)) { n = PdfNumbers.of(k); }
        eq("Page 5 of 12", n.place(4), "numbers that are the plain count need no brackets"); eq(4, n.find("5"), "and are found");
        List<String> gaps = new ArrayList<>();
        int[] says = new int[60];
        for (int p = 0; p < 60; p++) { says[p] = p + 1 + p / 17 * 2; gaps.add(line(40, 300, 11, "Some words on this page, for the look of it.") + (p == 20 ? "" : line(195, 30, 9, String.valueOf(says[p])))); }
        try (PdfInk k = new PdfInk(book("", gaps), null)) { n = PdfNumbers.of(k); }
        int right = 0;
        for (int p = 0; p < 60; p++) if (n.find(String.valueOf(says[p])) == p) right++;
        eq(60, right, "empty pages that were left out move the numbers on: each page keeps its own");
        eq(17, n.find("18"), "a page that was left out leads to the one after it");

        // ---- locked files: every kind of lock, opened with the reader's password and the owner's ----
        String[] locks = {LOCK2, LOCK3, LOCK4, LOCK6};
        for (int i = 0; i < locks.length; i++) {
            File l = File.createTempFile("folio", ".pdf");
            l.deleteOnExit();
            Files.write(l.toPath(), Base64.getDecoder().decode(locks[i]));
            for (String pass : new String[]{"caf\u00e9", "own"}) {
                PdfFlow x = flow(l, pass);
                eq("The words behind the lock can be read.", x.sections.isEmpty() ? null : TextIndex.ofHtml(x.sections.get(0).html).trim(), "lock " + i + " with " + pass);
                eq("Locked Title", PdfOutline.title(l, pass), "its title");
            }
            try (PdfLinks k = new PdfLinks(l, "wrong")) { ok(k.locked, "lock " + i + " stays shut for a wrong password"); }
            try (PdfLinks k = new PdfLinks(l, null)) { ok(k.locked, "and without one"); }
            eq(null, PdfOutline.title(l, null), "and gives no garbled title");
        }

        // ---- damaged files end ----
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 400; i++) deep.append(i % 2 == 0 ? "5 [ " : "5 5 [ ");
        long began = System.nanoTime();
        flow(book("", Arrays.asList(deep + line(40, 500, 11, "Words"), line(40, 500, 11, "More words"))), null);
        ok(System.nanoTime() - began < 5e9, "lists inside lists inside lists are read once, not twice at every level");
        ok(!flow(book("", Arrays.asList("0 0 200 200 re f")), null).worth(), "a page without words isn't worth it");

        System.out.println(bad == 0 ? "PDF text: all " + all + " checks passed" : bad + " of " + all + " failed");
        if (bad > 0) System.exit(1);
    }

    static final String LOCK2 = "JVBERi0xLjMKJb/3ov4KMSAwIG9iago8PCAvUGFnZXMgMyAwIFIgL1R5cGUgL0NhdGFsb2cgPj4KZW5kb2JqCjIgMCBvYmoKPDwgL1RpdGxlIDw0NmJhZWI0N2QyMWJkYWVmMjRhZGZmNjQ+ID4+CmVuZG9iagozIDAgb2JqCjw8IC9Db3VudCAxIC9LaWRzIFsgNCAwIFIgXSAvVHlwZSAvUGFnZXMgPj4KZW5kb2JqCjQgMCBvYmoKPDwgL0NvbnRlbnRzIDUgMCBSIC9NZWRpYUJveCBbIDAgMCA0MDAgNjAwIF0gL1BhcmVudCAzIDAgUiAvUmVzb3VyY2VzIDw8IC9Gb250IDw8IC9GMSA2IDAgUiA+PiA+PiAvVHlwZSAvUGFnZSA+PgplbmRvYmoKNSAwIG9iago8PCAvTGVuZ3RoIDczIC9GaWx0ZXIgL0ZsYXRlRGVjb2RlID4+CnN0cmVhbQrRYgC1fLl4lBkzpfOjxGI6kIWAare4kRrnrX6Vlow1dwevuam4WHUchXp9XlVcyd5r2sYSA+NuhOJ2wcUWz+SaJuBOuFOz1CxYCmVuZHN0cmVhbQplbmRvYmoKNiAwIG9iago8PCAvQmFzZUZvbnQgL0hlbHZldGljYSAvU3VidHlwZSAvVHlwZTEgL1R5cGUgL0ZvbnQgPj4KZW5kb2JqCjcgMCBvYmoKPDwgL0ZpbHRlciAvU3RhbmRhcmQgL0xlbmd0aCA0MCAvTyA8MTI3MDk0YmM0NDQ3YzZiZWY3NmYzOTZjN2VkMDlkMTc3ZTA4NmU2OWUwYmYxZDdjYjZkYjMyMTBmYzczNDA5ZT4gL1AgLTEyIC9SIDIgL1UgPGVhOWYxYmE2Yjk2YjIxZWY1Njk3NTAxNDA2MzA1ZGI0OWEyZjA4NTRjN2EzNTZlMzllYjIzZmEzN2I0ZGUxZmU+IC9WIDEgPj4KZW5kb2JqCnhyZWYKMCA4CjAwMDAwMDAwMDAgNjU1MzUgZiAKMDAwMDAwMDAxNSAwMDAwMCBuIAowMDAwMDAwMDY0IDAwMDAwIG4gCjAwMDAwMDAxMTkgMDAwMDAgbiAKMDAwMDAwMDE3OCAwMDAwMCBuIAowMDAwMDAwMzA2IDAwMDAwIG4gCjAwMDAwMDA0NTAgMDAwMDAgbiAKMDAwMDAwMDUyMCAwMDAwMCBuIAp0cmFpbGVyIDw8IC9JbmZvIDIgMCBSIC9Sb290IDEgMCBSIC9TaXplIDggL0lEIFs8ZjA0YzIxYTlhNDhkMGQxZTQ1ZmY1NWE0MGVmYjY3OWM+PGYwNGMyMWE5YTQ4ZDBkMWU0NWZmNTVhNDBlZmI2NzljPl0gL0VuY3J5cHQgNyAwIFIgPj4Kc3RhcnR4cmVmCjcyNwolJUVPRgo=";
    static final String LOCK3 = "JVBERi0xLjQKJb/3ov4KMSAwIG9iago8PCAvUGFnZXMgMyAwIFIgL1R5cGUgL0NhdGFsb2cgPj4KZW5kb2JqCjIgMCBvYmoKPDwgL1RpdGxlIDwzMGE1MzI5OTU1Mzk4MmI4MDA0NjcxMjc+ID4+CmVuZG9iagozIDAgb2JqCjw8IC9Db3VudCAxIC9LaWRzIFsgNCAwIFIgXSAvVHlwZSAvUGFnZXMgPj4KZW5kb2JqCjQgMCBvYmoKPDwgL0NvbnRlbnRzIDUgMCBSIC9NZWRpYUJveCBbIDAgMCA0MDAgNjAwIF0gL1BhcmVudCAzIDAgUiAvUmVzb3VyY2VzIDw8IC9Gb250IDw8IC9GMSA2IDAgUiA+PiA+PiAvVHlwZSAvUGFnZSA+PgplbmRvYmoKNSAwIG9iago8PCAvTGVuZ3RoIDczIC9GaWx0ZXIgL0ZsYXRlRGVjb2RlID4+CnN0cmVhbQoz0Jl+jRv5nBTAgD45eCCpcdhB06AOjVnfNoi8N+jQvs8Wu6OB/iIHQncicyLy5uSEEk8gS41CBgcquEbeFJar9CNre9S1+fkGCmVuZHN0cmVhbQplbmRvYmoKNiAwIG9iago8PCAvQmFzZUZvbnQgL0hlbHZldGljYSAvU3VidHlwZSAvVHlwZTEgL1R5cGUgL0ZvbnQgPj4KZW5kb2JqCjcgMCBvYmoKPDwgL0ZpbHRlciAvU3RhbmRhcmQgL0xlbmd0aCAxMjggL08gPDJlMjVjNjAwMDg4YzU1YThmNjNlNmZmMjIyZWI4MWQ5YzhiYjM4NmUzMTljMzEzNjZkNmNhZjRjM2Y0YzY3OTA+IC9QIC0xMDI4IC9SIDMgL1UgPDk0ZDVmNTQ2YmRjMDM5MmQ2YjdmMGZlZjI3MTA0ODMwMDAyMTQ0Njk5MGI5ZTQxMTQwNzFhNGQ5MTA0OTg0YzE+IC9WIDIgPj4KZW5kb2JqCnhyZWYKMCA4CjAwMDAwMDAwMDAgNjU1MzUgZiAKMDAwMDAwMDAxNSAwMDAwMCBuIAowMDAwMDAwMDY0IDAwMDAwIG4gCjAwMDAwMDAxMTkgMDAwMDAgbiAKMDAwMDAwMDE3OCAwMDAwMCBuIAowMDAwMDAwMzA2IDAwMDAwIG4gCjAwMDAwMDA0NTAgMDAwMDAgbiAKMDAwMDAwMDUyMCAwMDAwMCBuIAp0cmFpbGVyIDw8IC9JbmZvIDIgMCBSIC9Sb290IDEgMCBSIC9TaXplIDggL0lEIFs8ZjA0YzIxYTlhNDhkMGQxZTQ1ZmY1NWE0MGVmYjY3OWM+PGYwNGMyMWE5YTQ4ZDBkMWU0NWZmNTVhNDBlZmI2NzljPl0gL0VuY3J5cHQgNyAwIFIgPj4Kc3RhcnR4cmVmCjczMAolJUVPRgo=";
    static final String LOCK4 = "JVBERi0xLjYKJb/3ov4KMSAwIG9iago8PCAvUGFnZXMgMyAwIFIgL1R5cGUgL0NhdGFsb2cgPj4KZW5kb2JqCjIgMCBvYmoKPDwgL1RpdGxlIDw3OWJhNTBkY2U5ZjQ4ZWIwNmU1Y2Q4YTkzYTljNDk3NDg4MTcxYzE4NWFjOTRhZDEyMWRhMDVjZTA5ZWYzNGJiPiA+PgplbmRvYmoKMyAwIG9iago8PCAvQ291bnQgMSAvS2lkcyBbIDQgMCBSIF0gL1R5cGUgL1BhZ2VzID4+CmVuZG9iago0IDAgb2JqCjw8IC9Db250ZW50cyA1IDAgUiAvTWVkaWFCb3ggWyAwIDAgNDAwIDYwMCBdIC9QYXJlbnQgMyAwIFIgL1Jlc291cmNlcyA8PCAvRm9udCA8PCAvRjEgNiAwIFIgPj4gPj4gL1R5cGUgL1BhZ2UgPj4KZW5kb2JqCjUgMCBvYmoKPDwgL0xlbmd0aCA5NiAvRmlsdGVyIC9GbGF0ZURlY29kZSA+PgpzdHJlYW0KIiiWb93eeitRqCETDU1NQiJxa71VPGVixfd9MLZnovfuhx69esAntvyMjcT8sfLlyVlyhZToHdJeXQ/fD2D8y4ejlMFNlO1xlzy8SbKoUbmnI3fBFe7lbtAPTOn500woCmVuZHN0cmVhbQplbmRvYmoKNiAwIG9iago8PCAvQmFzZUZvbnQgL0hlbHZldGljYSAvU3VidHlwZSAvVHlwZTEgL1R5cGUgL0ZvbnQgPj4KZW5kb2JqCjcgMCBvYmoKPDwgL0NGIDw8IC9TdGRDRiA8PCAvQXV0aEV2ZW50IC9Eb2NPcGVuIC9DRk0gL0FFU1YyIC9MZW5ndGggMTYgPj4gPj4gL0ZpbHRlciAvU3RhbmRhcmQgL0xlbmd0aCAxMjggL08gPDJlMjVjNjAwMDg4YzU1YThmNjNlNmZmMjIyZWI4MWQ5YzhiYjM4NmUzMTljMzEzNjZkNmNhZjRjM2Y0YzY3OTA+IC9PRSA8PiAvUCAtMTAyOCAvUiA0IC9TdG1GIC9TdGRDRiAvU3RyRiAvU3RkQ0YgL1UgPDk0ZDVmNTQ2YmRjMDM5MmQ2YjdmMGZlZjI3MTA0ODMwMDAyMTQ0Njk5MGI5ZTQxMTQwNzFhNGQ5MTA0OTg0YzE+IC9VRSA8PiAvViA0ID4+CmVuZG9iagp4cmVmCjAgOAowMDAwMDAwMDAwIDY1NTM1IGYgCjAwMDAwMDAwMTUgMDAwMDAgbiAKMDAwMDAwMDA2NCAwMDAwMCBuIAowMDAwMDAwMTU5IDAwMDAwIG4gCjAwMDAwMDAyMTggMDAwMDAgbiAKMDAwMDAwMDM0NiAwMDAwMCBuIAowMDAwMDAwNTEzIDAwMDAwIG4gCjAwMDAwMDA1ODMgMDAwMDAgbiAKdHJhaWxlciA8PCAvSW5mbyAyIDAgUiAvUm9vdCAxIDAgUiAvU2l6ZSA4IC9JRCBbPGYwNGMyMWE5YTQ4ZDBkMWU0NWZmNTVhNDBlZmI2NzljPjxmMDRjMjFhOWE0OGQwZDFlNDVmZjU1YTQwZWZiNjc5Yz5dIC9FbmNyeXB0IDcgMCBSID4+CnN0YXJ0eHJlZgo4OTkKJSVFT0YK";
    static final String LOCK6 = "JVBERi0xLjcKJb/3ov4KMSAwIG9iago8PCAvRXh0ZW5zaW9ucyA8PCAvQURCRSA8PCAvQmFzZVZlcnNpb24gLzEuNyAvRXh0ZW5zaW9uTGV2ZWwgOCA+PiA+PiAvUGFnZXMgMyAwIFIgL1R5cGUgL0NhdGFsb2cgPj4KZW5kb2JqCjIgMCBvYmoKPDwgL1R5cGUgL09ialN0bSAvTGVuZ3RoIDIwOCAvRmlsdGVyIC9GbGF0ZURlY29kZSAvTiA0IC9GaXJzdCAyMCA+PgpzdHJlYW0K8pXD/zLve8wJC2dK1yr5p3zXt7Gtikh7hnth9EnUVdafgBN2OgfhV6NtcnnmNUoxKoMPBIMW6PqTb0eNQvxjtLZI5aaTKCb6GZerAs1Qullpm0KGgHSkJWoQP0SsKGnT8awFv3zkCCvvqEPUsu/anOVSkNMnCaBYBH/At205A/3IOqj2Q+ityceczC1byj17vqJfu3wXXZmyzpOPkscjC4l8syqHmgvP/yngQwgWI3zrLuSy4xNxloZ4N5k6xml+Np3hf0v91HTPJd16zjOhuAplbmRzdHJlYW0KZW5kb2JqCjcgMCBvYmoKPDwgL0xlbmd0aCA5NiAvRmlsdGVyIC9GbGF0ZURlY29kZSA+PgpzdHJlYW0KffoBSsTN0Hg4LJJ+0YJ3+fbIYxZUotHYZjx7FyFvU1ExHwZiL7Uw8ReSfvDJzJjhjx/bJkHG2euYyKa7/VhRWLr4jKJx3+GHZypqzIh8/XNjRbBK9YKVU/xWeqzuIU1hCmVuZHN0cmVhbQplbmRvYmoKOCAwIG9iago8PCAvQ0YgPDwgL1N0ZENGIDw8IC9BdXRoRXZlbnQgL0RvY09wZW4gL0NGTSAvQUVTVjMgL0xlbmd0aCAzMiA+PiA+PiAvRmlsdGVyIC9TdGFuZGFyZCAvTGVuZ3RoIDI1NiAvTyA8MzhlMjkwNjc5OGI1MTVhYzJkZjVjMmM2NWI3OTMyOWYyMzgzNzhlYzkyYzA1NWY3MTg2ODIzMjA0ZWJjODdkMTQ3OTQ5MTc1YTgxZmVmMmZlYWZmMzFhMjZhYzM4OGEwPiAvT0UgPDlhMGRiODU2ZGMyNGQ4YTc0NmNlMWM5ZWYyYTI0YjgwNTI3NDA4ZDEwZDc1MThjMGZmMDQzZTQ1OTdlZDkwNDE+IC9QIC0xMDI4IC9QZXJtcyA8ZTUxNDdlYmM3YzkzNDk3MmFiNDBlYmMxZjAxMzk5NmM+IC9SIDYgL1N0bUYgL1N0ZENGIC9TdHJGIC9TdGRDRiAvVSA8MTM0YmI1ODA5ZGEwNGNjZGRhNTM3NzkzYzVlYmFjZjFhYTE4ODE1NzNmMTA4YzM0MWQ5NjFjMDlkNmUxZDhhY2E1OTM3ZmUzZDU4ZWU2MDBhYzYyODU2YTkzNzM1OTc5PiAvVUUgPGZhODExNjIyMDg4OGY4MGM5MTllMjQ2ODU2NTdjODExNGZmYjhhZjc5OWUyMzJmZGNkMTkzOWQxZjJjMDA5YWM+IC9WIDUgPj4KZW5kb2JqCjkgMCBvYmoKPDwgL1R5cGUgL1hSZWYgL0xlbmd0aCA0MiAvRmlsdGVyIC9GbGF0ZURlY29kZSAvRGVjb2RlUGFybXMgPDwgL0NvbHVtbnMgNCAvUHJlZGljdG9yIDEyID4+IC9XIFsgMSAyIDEgXSAvSW5mbyA2IDAgUiAvUm9vdCAxIDAgUiAvU2l6ZSAxMCAvSUQgWzxmMDRjMjFhOWE0OGQwZDFlNDVmZjU1YTQwZWZiNjc5Yz48ZjA0YzIxYTlhNDhkMGQxZTQ1ZmY1NWE0MGVmYjY3OWM+XSAvRW5jcnlwdCA4IDAgUiA+PgpzdHJlYW0KeJxjYgACJkYGfgYmBoZiEKsBxGJgRCL+M279y8TAuBwowaTGAABMPwSeCmVuZHN0cmVhbQplbmRvYmoKc3RhcnR4cmVmCjExNTYKJSVFT0YK";
}
