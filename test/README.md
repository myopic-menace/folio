# Folio tests (run on a computer, no Android needed)

**`phone/run.sh`** opens Folio's real screens on a pretend phone (Robolectric) and has to pass before every release: `LooksTest` (every screen, sheet and message at normal size, on a small phone, sideways and with the largest text), `NumbersTest` (pages, percentages, chapters and counts agree everywhere), `OutsideTest` (files from other apps, a full phone, damaged or older libraries, being closed by Android), `StuckTest` (Back, scrolling to the end, settings that hold), `EverydayTest`. Name a class, or a class and a test, to run only those. Pictures of every screen land in `~/.cache/folio-phone/shots`. PDF pages themselves need Android's own drawing code, so the robot (`tools/robot`) covers those.

**`page/run.sh`** checks the page a book is read on (`assets/folio.js`, `assets/reader.css`) in a real Chromium, also before every release: badly made books, notes, page counts, chapter names, places. `page/books.js` compares whole books between two versions.

The EPUB optimizer and editor are pure Java, so they run on the JVM against real files.

    S=../src/com/ev/folio; mkdir -p /tmp/ft && javac -nowarn -encoding UTF-8 -d /tmp/ft $S/Xh.java $S/OpfMeta.java $S/EpubPkg.java $S/ZipIo.java $S/Png.java $S/Svg.java $S/EpubWriter.java $S/ImageInfo.java $S/Genre.java $S/XhtmlRepair.java $S/EpubTune.java $S/EpubOptimizer.java OT.java ET.java UT.java XT.java ZT.java
    java -cp /tmp/ft com.ev.folio.UT                                   # unit tests (labels, names, titles, paths)
    java -cp /tmp/ft com.ev.folio.XT                                   # Optimize 2.6: repair, sizes, spans, line art, JPEG data, version marker, and the 2.6.2 fast paths against the patterns they replace (the release build runs it)
    java -cp /tmp/ft com.ev.folio.ZT                                   # Optimize 2.9: encodings, JPEG quality, lossless PNG packing, drawing tidy, safe steps for books 2.8 refused, package repairs, Kobo, progress and Stop, spilling to disk (the release build runs it)
    java -cp /tmp/ft com.ev.folio.OT in.epub out.epub "File name.epub" # optimize one book, print the report (4th arg "force" ignores the marker)
    java -cp /tmp/ft com.ev.folio.ET in.epub out.epub meta             # edit every detail field and read it back
    java -cp /tmp/ft com.ev.folio.ET in.epub out.epub cover new.jpg    # cover swap

- `MT.java` checks how a file is matched to a book already in the library and to a backup entry (`BookMatch`): `javac -d /tmp/mt ../src/com/ev/folio/BookMatch.java MT.java && java -cp /tmp/mt com.ev.folio.MT`. The release build runs it.
- `TT.java` checks search in a book (page text, where blocks meet, snippets and quotes) the words of PDFs (`PdfWords`) and the titles, contents and links read from PDFs: `S=../src/com/ev/folio; javac -encoding UTF-8 -d /tmp/tt $S/TextIndex.java $S/PdfWords.java $S/PdfOutline.java $S/PdfLinks.java TT.java && java -cp /tmp/tt com.ev.folio.TT`. The release build runs it.
- `NT.java` checks headings and joined lines in plain text books, line breaks and links in notes, and the colours taken off a book's styles: `S=../src/com/ev/folio; javac -encoding UTF-8 -d /tmp/nt $S/Md.java $S/TextHead.java $S/BookCss.java $S/Pace.java NT.java && java -cp /tmp/nt com.ev.folio.NT`. The release build runs it.
- `RT.java` opens a book with the reader's own `Epub` class (needs `tools/setup-toolchain.sh` for kxml2; compile with `-cp /home/claude/tc/jvmxml` plus `stub/Store.java`).
- `make_samples.py` builds the store-style junk EPUB, the broken-contents EPUB and six "needs attention" files from Standard Ebooks text (paths inside point at `/home/claude/samples`).
- `report.py` produces the before/after data (`pip install epubcheck`). Real samples: build Standard Ebooks repos from GitHub with `pip install standardebooks; se build`, and the IDPF `epub3-samples` release files.
- Checks used for 1.8: EPUBCheck errors never go up, a second optimize pass changes nothing, every result opens with `RT`.
- 2.6 test set: `python3 make_testset.py /tmp/books` fetches real books (Standard Ebooks sources from raw.githubusercontent.com, IDPF epub3-samples) and builds three store-style ones from real text and paintings (Calibre-style store novel, illustrated book with mixed pictures, Word "Save as HTML" conversion). `python3 measure.py /tmp/books /tmp/out /tmp/ft` prints size, pictures, fonts, element count, invalid pages, EPUBCheck errors and whether a second pass changes anything.
- 2.9 tricky set: `python3 make_tricky.py /tmp/books /tmp/tricky [names…]` builds 24 books from the 2.6 set that each break one rule real books break (Windows zip names, wrong capitals, missing container, old encodings, damaged pages, fixed layout, one long page, no contents, Kobo, Calibre jacket, bloated drawings, scanned pages, DRM…). Run each through `OT`, then check every result with `RT` and a forced second pass.
