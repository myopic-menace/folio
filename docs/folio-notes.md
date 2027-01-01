# Folio notes

E-reader for Ev's Pixel 10 (GrapheneOS). Package `com.ev.folio`, no internet and nothing to allow (fully offline; since 3.4.4 it has the three silent permissions a service needs). Source: `folio-source`. Key: `folio-signing-key` (certificate SHA-256 starts `D4:5A:D8:5E:9F:05:7E:6B`; every release from 1.4 on uses it). Latest: **1.8.3, versionCode 18**. Read this before working on Folio.

## Release history
- 1.0–1.3: EPUB/PDF/TXT/MD reader, linked folders, resume pill, collections, highlights, search, footnotes, accent themes, Word/Excel/PowerPoint (1.3).
- 1.4: swipe to turn pages. New signing key (the first one was lost in a sandbox reset; 1.4 needed a one-time uninstall).
- 1.4.1: cover fade fix (shared Paint kept a see-through colour).
- 1.5 / 1.5.1: delete a linked book's file from the folder (with confirmation); Hide got its own icon.
- 1.6: series shelves (a sideways row per series), Smart cover fit (stretch up to a limit, else fit + blurred backdrop), Fiction/Nonfiction chips from subject tags.
- 1.7: edits and cover changes are written into the EPUB; changed files are re-read on refresh; "Reload from file", "Re-read all books".
- 1.8 (Ev's spec was written as "1.5" in another chat; the real next number was 1.8): Optimize, full details editor, series author fix. Details below.

- 1.8.1: Ev reported after 1.8 that the series shelves were gone and that one cover was "saved in Folio only" (toast too quick to read). Likely cause of the first: 1.8 read a series only from `calibre:series` or a collection typed `series`, so books whose only series information was another kind of collection (for example `set`) lost it on the re-read. 1.8.1 reads any `belongs-to-collection` again (a `series`-typed one wins), falls back to the reader-side parser's series, and re-reads every EPUB once (`META_VERSION` 5). Not confirmed on his files. Second: failures now open a sheet that stays up, with the reason, a tip, the technical cause (`BookEdit.lastDetail`) and "Copy details"; the last one is kept per book ("Last file problem" in the book menu). Cover swap: sizes/cover-page steps can no longer fail the swap. `removeRefines` now removes chained refines. The optimizer no longer turns a `set` collection into a series.
- 1.8.2 (Ev's phone reports on 1.8.1): (1) "Folio isn't allowed to change files in that folder" on Optimize, and deleting a duplicate never worked. Cause: linked folders were always taken with read permission only (`pickFolder`/`linkFolder`), so no write to a linked folder could ever succeed (delete since 1.5, edits since 1.7, optimize since 1.8); the earlier claim that write access existed was wrong. Now folders are linked read+write; for folders linked earlier, Optimize / delete / edit first show "Allow changes in …", which opens Android's folder picker on that folder (`REQ_FOLDER_WRITE`, grant must be for the same tree) and then carries on; Settings → Linked folders shows "Read only · Allow changes"; auto-optimize skips read-only folders. (2) Search box lost focus after each letter: the header is a ListView row and was recycled on every results change; the box is now pinned with `setHasTransientState` (cleared in `buildHeader`). (3) Crash on "First published" sort: `SORT_SHORT` had 7 entries for 8 sorts. None of the three fixes is confirmed on the phone yet.
- 1.8.3: launch screen. Ev saw the icon flash on a grey screen at start (Android's own splash, from the stock Material theme). New `@style/Folio` theme (`res/values/styles.xml`): window and splash background `#07090E`, splash icon = `icon_fg` without its tile. Android 12+ always shows a splash, so it can be restyled but not removed. Not confirmed on the phone.
- 2.0 / 2.1: Discovery look, then the Frostline look (see `releases/notes-2.0.md`, `notes-2.1.md`).
- 2.4: Aurora look (Ev's approved "Open · Your mix", Essentials variant for Folio): Afterglow backdrop (`Ui.BgDrawable`), Open style (no boxes, big wide titles via bundled Michroma in `assets/fonts`, an exception to "no bundled fonts" that he approved with the design), thick aurora only on progress bars and sliders (`Ui.AuroraBar`, `Ui.styleSlider`, reader `Slider`, cover progress), no wavy lines. Continue reading moved from the floating card into the library header (`fillHero`). See `releases/notes-2.4.md`.
- 2.5: Northlight, the finished Aurora look: blue surfaces (Ui BG/CARD/PANEL, backdrop base #243149/#171F38/#0E1427), sheets as blue glass at 65% (`Ui.GLASS_A`) over a 24dp blur, soft teal accent #8DE3D4 (`Ui.SOFT_TEAL`); the thick aurora keeps #5EE9D4.
- 3.0: Duskfall 1.1 look (details below).
- 3.0.1: audit of the whole app for UX, bugs and spacing (details below).
- 3.1: Duskfall 2.0 look (details below).
- 3.2: Duskfall 2.1 look (details below).
- 3.2.1: cleanup, nothing to see: code nothing used was removed, with the floating "Continue reading" card that the header had replaced (`updatePill` is `updateHero` now) and `Fx`'s empty calls.
- 3.2.2: bug hunt by reading the code (details below).
- 3.2.3: deep audit with page tests, damaged files and LibreOffice comparisons (details below).
- 3.3: search and highlights in PDFs, sharing several files, the screen may sleep (details below).
- 3.4: links in PDFs, Back returns from a link, all highlights shared at once (details below).
- 3.4.1: a page turn saves only the place (`Store.savePlace`, `place.json`), not the whole library; the next full save takes it over.
- 2.2 (sweep): PDFs finish at the end of the last page; library search ignores accents; title sort skips The/A/An and orders numbers naturally (`LibraryActivity.titleCmp`/`fold`); `Store.save()` serializes on the caller and writes on one background thread, keeps `library.json.bak` and sets aside an unreadable index as `library.json.bad-<time>` instead of overwriting it; `BookEdit` allows one file change per book at a time (`BookEdit.BUSY`); Sync never swaps an imported copy that is open in the reader; removing/forgetting a book drops its Undo copies and folds/zoom prefs (`Store.dropExtras`); `Docs.file` temp copies are unique per handle.

## 3.6.0 — quieter screens (Jan 1 2027)
- Everett picked all eleven from a page of before and after pictures. The rule: one line per thing, no small print, what is needed less often folded away, and nothing lost.
- `Sheet.Fold` is a line that opens what belongs to it right under it (`put` rows, `set` its value, `open`). `Sheet.choices` is one with a few short choices, `Sheet.rowTo` a line with a word or a chevron at its end, `Sheet.Chips` buttons that wrap. With very large text the value goes under the name.
- Shelves are dragged by their handle (`LibraryActivity.ShelfDrag`): the neighbour moves, never the row under the finger, or the touch is lost. Screen readers get "Move earlier" and "Move later". It repeats with `postDelayed`, since `postOnAnimation` never ends on the pretend phone.
- In Edit details the sort names are under "More details", in the order of the authors. One that was never typed follows the name.
- New sheets with folds go through `LooksTest.folds`, which looks at them closed and open.

## 3.5.2 — the same screen after switching, bookmarks by screen (Dec 27 2026)
- `PdfView.pageOffset()` may be below 0: "5:-0.4" is the end of page 4, still at the top of the screen. In the text, read places through `FlowBook.down()`, which says it as a page and a height on it. A bookmark made on the pages is for its whole page (`FlowBook.place()`).
- The page tells its first letter and the first one after the screen (`onSeen`); `FlowBook.shows()` says whether a bookmark lies between them.

## 3.5.1 — nothing lost in a PDF read as text (Dec 27 2026)
- `PdfFlow.margins()` takes a line at the top or foot for a running title only when a page nearby says the very same, or when a number in it goes up with the pages (`counts()`). `told()` keeps large letters, numbered parts ("Day 12") and notes at the foot unless they are said again word for word. When in doubt a line stays: a running title too many is seen, a lost heading isn't. `FT` has a list of kinds; add new ones there.
- Raise `PdfFlow.VERSION` whenever the text can come out differently: the kept copies, `flow_at_` and `Bookmark.at` all count letters and go by it.
- `Bookmark.at` is the letter a bookmark in the text was made at. It is used only while it is still about on the bookmark's page; `pos` stays the truth for both ways of reading.
- In a book whose paragraphs step in, two lines in a row at the step are two paragraphs when the next one is back at the edge or a new speaker begins (`begins()`, `goesOn()`).

## 3.5.0 — PDFs as text, printed page numbers, passwords (Dec 26 2026)
- `PdfInk` reads the letters, pictures and lines of a page (fonts in `PdfFont`), `PdfFlow` puts them in reading order and makes sections of html, each with a map of pieces that leads from a letter to its box on the page and back (`onPage`, `inText`, `marks`, `under`). All pure Java; nothing of Android's is used, so `test/FT.java` runs it on a computer.
- A section's `length` must equal `TextIndex.ofHtml(html).length()`, which must equal `index()` in folio.js. Highlights are places in that text.
- The result is kept in the cache folder (`flow/<id>-<size>-<time>-v<VERSION>`). Raise `PdfFlow.VERSION` whenever its output changes, or old text stays with new places.
- `FlowBook` is a stand-in book (`shown`, id `<id>_t`, never in the library) for the real PDF entry. `Store.before` runs on every save and carries highlights, notes, bookmarks and the place over. A highlight across two pages is one in the text and two on the pages.
- The place: `flow_at_<id>` keeps the exact first letter. `asked`/`came`: the first screen after going to a page counts as that page, although it may begin a few lines earlier. Without this the place slipped back at each switch. Going back must clear `asked`.
- `flow_on_<id>`: opens as text next time. `flow_` settings stay out of backups and go with the book.
- Titles at the top of pages are taken out when the same words stand in the same spot on other pages near. Large letters whose number changes ("Chapter 2") only count with a page or two between. Test PDFs need lines that differ, or they are taken for such titles.
- `PdfNumbers`: the file's own `/PageLabels`, or 26 pages are read and a steady run of numbers is looked for. No steady run, no printed numbers. Say pages with `place`, `name`, `brief` or `GoPage.name`, never `page + 1`.
- `PdfLock` makes the keys (RC4 and AES, R2 to R6) for the words, links and contents; the pages are drawn by Android, which takes a password from version 15 on (`PdfPass.canAsk`). Passwords are files in `getNoBackupFilesDir()`, never settings: Android backs those up (`allowBackup`). The class with `LoadParams` is apart, so older phones never load it.
- Damaged files: `PdfOutline.Lex.next` must not read a list twice; nested ones took for ever.
- A footer of a `ListView` needs `AbsListView.LayoutParams` before it is added. Without them Folio closed when the list was longer than the screen.

## 3.4.9 — Back after a jump (Dec 26 2026)
- While `JumpBar` is up, Back and the top arrow do what its button does. Following a link takes the bar away, so Back returns from the link first.
- `pagesLeft` measures the files not yet read by those that were (`Section.pages`); a changed count of the current file drops them all.
- `astray`: words may hang into the right margin, but not within 8 px of the screen's edge.

## 3.4.8 — finding your place again (Dec 24 2026)
- Call `jumped()` before every jump inside a book or PDF that isn't a link (links use `WayBack`). `JumpBar` keeps the first place of several jumps.
- `Pace` learns bytes (books) or pages (PDFs) per minute, pref `pace_<id>`; `pview_<id>` is a PDF's zoom and sideways place. Both stay out of backups and go with the book (`Store.dropExtras`).
- `PdfView.changed`: the current page is the one 30% down the screen, unless half of the page at the top still shows (slides).
- Scrolling: `atEnd`/`atTop` in folio.js; a pull of `PULL` px that started at the end opens the next chapter. A fling that arrives there doesn't.
- `PdfView` shows the page at the saved place before it knows all page sizes: `realW`/`realH` belong to the worker, `pw`/`ph` to the screen, and `useSizes` hands them over when they differ. They are kept in the cache folder (`pdfsizes/<id>`) while the file stays the same.
- `near()` in folio.js: from 30 pages up, blocks more than ten pages away get `folio-far` (visibility hidden). Chromium compares every drawn page with every other at each turn, so 300 pages took a second. They keep their boxes and text; anything copied out of the page has to lose the class. `test/page/long.js`.
- `Ui.wholeWords` shrinks a title until its longest word fits. `Ui.oneLine` clears `singleLine` first, else it never shrinks.
- `LooksTest` "tight" is a 360 by 640 phone with text at 200%.

## 3.4.7 — badly made books (Dec 24 2026)
- `test/page/run.sh` checks the reader page in Chromium before every release (same job as the phone checks): 75 bad layouts in pages and scrolling, with and without a doctype, notes, page counts, chapter names, places. `test/page/books.js <old assets> <epubs>` compares whole books before and after: ordinary ones must not differ at all.
- folio.js `tame()` runs in `measure()`: `astray()` finds words that are off the page, cut off by a box or on top of others, `plainer()` resets only them and what is around them, in up to four passes. It is skipped while the layout is the same as after the last run (`laid()`). Only for books (`html.folio-book`); notes, Office files and text files are Folio's own HTML.
- Count pages with `full()`: without a doctype `body.scrollWidth` shrinks with every page turned. Measure widths with `broad()`: `offsetWidth` counts every page an element runs over.
- `noting()` before a jump to a note: `keepPos` leaves the book's place alone until Back, or until you read on from there.
- `linkNear` gives note numbers 15 px of room and other links 5; the browser's own click after it is swallowed (`ownClick`).
- Text files: `TextHead.titled` and `capitals`. Nothing may be added between lines of a text file: highlights count its letters. Where a long file is cut into parts must not change either.

## 3.4.6 — checks before every release (Dec 24 2026)
- `test/phone/` runs the real screens under Robolectric: looks (words cut, clipped, overlapping, at the edge, hard to read, small buttons) at four sizes, numbers, files from outside, never getting stuck. `test/phone/run.sh`; the release build runs it in a job without the signing key. A new screen or sheet goes into `LooksTest` and `StuckTest`, a new library field into a copy under `test/phone/old`.
- `Ui.pct` writes every percentage. 100 is only for the very end.
- `Ui.Seg` measures its labels: long ones take width from short ones, then all get smaller together. `Sheet.row` shows its second line whole. `LibraryActivity.markLine` is the height of "Finished".
- The author fields of the editor stand under each other from text size 1.4 up; read them through the row's tag, not by position.
- `ReaderActivity.keepPos` leaves the book alone while its page is still loading at the saved place: how far down that page ends isn't known yet.
- `Store.saved` says once that saving fails (full phone). `Store.trouble` is what went wrong while the library was read, said by the library screen. `Backup.maybeAuto` says once a day that its folder can't be written.

## 3.4.5 — everyday rough edges (Dec 24 2026)
- One file often holds several chapters. `Section.entries` are the contents entries that point into a file; `openSection` hands their anchors to the page (`heads`), and `reportHead` in folio.js answers with the entry on the page and its last page (`Bridge.onHead`, always just before `onPos`). For "which chapter is this" use `placeTitle()` / `entryNow()`, never `Section.title`, which is only the first entry in the file.
- Text before the first anchor belongs to the chapter before, unless it is under 200 letters (an ornament, a picture).
- Chapters of places that aren't on the screen (highlights, search results, the slider, percentages in Contents) come from `titleAt` / `chapterOf` / `startOf`. They need `Section.at`, which `findHeads` works out in the background once the bars, Contents or search open; until then they fall back to the first entry. `TextIndex.anchors` counts like `ofHtml`.
- Saved places, bookmarks and highlights are stored as before.
- `LibraryActivity.open` ignores a second tap until the library is back on the screen. `markFinished` is the one way to mark books finished or unread; its Undo skips a book that was opened since.
- `PdfView.goToPage` stops a fling and a zoom itself. `ReaderActivity.held` thins out the repeats of a key held down.

## 3.4.4 — work goes on when you leave (Dec 24 2026)
- Android freezes an app about ten seconds after it leaves the screen. Work on books now runs through `Steady.run(context, title, work)`: a thread, plus a dataSync service that is started when Folio leaves the screen (or after three seconds) and ends with the work. Use it, not a bare thread, for anything that changes files or goes through many books. The service must never be stopped before its note is up (Android ends the app for that).
- A folder inside a linked folder that can't be read no longer keeps the rest out (`Sync.walk` returns false). Until it can be read, nothing in that linked folder counts as deleted.
- Folio is offered for files whose sender doesn't know their kind, by their name (second VIEW filter). Never add plain `application/octet-stream` or zip without a name.
- `importUris`: a file Android won't hand over used to end Folio itself; now it is one failed file.

## 3.4.3 — settings pushed while a chapter loads (Dec 24 2026)

- Everything sent to the page goes through `ReaderActivity.js(code)`, which does nothing while folio.js isn't there yet. `pushCss` updates `paramsJson` first, so a page still loading starts with the new values.
- `F.setCss` before `F.ready` only takes the values over. It used to "keep the place" too, which was page 1 at that moment, and put it back after `start()` had gone to the real one.

## 3.4.2 — fine audit (Dec 24 2026)

What was fixed: `releases/notes-3.4.2.md`. Rules that came out of it:
- **Sync and `BookEdit`** share `BookEdit.changedSince`: what a folder listing said about a book Folio changed after the listing began doesn't count. `srcSize` follows the file when somebody else replaces it (`Sync.scan`), never when Folio writes.
- **A write that fails**: `replace` only says "the original was put back" when the size on disk proves it. Plain "writing failed" means the good copy went to Undo (`keep`).
- **Pictures**: Android's decoder ignores the camera's turn. Everything decoded to be shown or saved goes through `BookEdit.upright(bitmap, ImageInfo.orientation(bytes))`.
- **OPF**: an ISBN Folio adds has the id `folio-isbn`, so it counts even when the book's own id is an ISBN too.
- **Notes**: a heading's text is what people read (`words(inline(..))`), its id is still made the old way, because folds and links use it.
- **folio.js `addHls`** marks a chapter's highlights from the last to the first with one index; overlapping ones go one at a time. `lowerOf` lowers one character at a time, as `TextIndex.lower` does.
- **Floating bars** over the list need `Ui.solid`, or a tap beside their buttons reaches the book underneath. Not `setClickable`: screen readers would announce the bar as a button.
- **Xlsx** keeps only the cells it will show; the space they share ends in a message, never in a sheet that is silently missing.

## 3.4 — links (Dec 23 2026)

- **`PdfLinks`** reads links from the file with `PdfOutline`'s parser (`prepare()` fills `pages` and `named`). Android's own `getGotoLinks` misses links written as `/Dest` (Word's) and any to a whole page (`/Fit`), and measures the target with the wrong page's height, so it is only used for PDFs whose text is locked (`PdfText.links`). Boxes and targets are parts of the page as shown (0 to 1), after turning and cropping.
- Only http, https and mail addresses open (`PdfLinks.address`); scripts, files and programs are ignored, and a tap there is a normal tap.
- **`WayBack`**: `leave(pos)` before a link is followed, `at(place)` for every place reported; within 800 ms of the jump or before the first report it notes the target, and going further than `far` from it lets go. folio.js calls `Folio.leaving()` for links within a chapter. The message about it shows three times (`back_hint`).
- **Share all highlights** is `Marks.allText`, Markdown, cut at 150,000 letters because Android refuses larger shares.

## 3.3 — words in PDFs (Dec 23 2026)

- **`PdfText`** (Android 15 and later, `PdfText.available()`; below that the button and long press do nothing) has its own `PdfRenderer` on its own thread, because pages being drawn hold theirs. Only this class touches the newer API; `build.sh` compiles Java against android-36 for it, so anything else newer than Android 11 needs its own version check.
- **`PdfWords`** is the plain Java side (tested by `test/TT.java`): joining cut words, the ways to write a quote mark or dash, snippets, evening out the boxes.
- **What the phone's PDF code does**: a selection's `getIndex()` is always -1, so places are kept as points; quote marks and dashes are not treated as the same (hence `variants`), accents and capitals are; a word cut at a line end comes as hyphen + CR LF; an empty selection throws; pressing a hyphen or space gives nothing (`PdfText.word` tries beside it). Coordinates are points from the page's top left after turning and cropping.
- **A PDF highlight** is a `Store.Highlight` with `sec` = page, `rects` (points on the page), `raw` (its text as the PDF has it) and `fsize` (the file's size when it was made). When the file's size differs, `PdfText.whereNow` looks for the words again and fills `nowPage`/`nowRects`, which are never saved: with the old file back, everything is where it was. Use `page()` and `boxes()` to read a place.
- **`Marks`** holds what books and PDFs share: highlight colours, sheet and list, look-up, search box, result row and pill.
- **`PdfView.byHand`**: only scrolling or turning pages can finish a PDF, not a jump from search, contents or the slider's end.
- **`Awake`**: the keep-screen-on flag is dropped N minutes after the last touch (`awake` pref: 10, 30 or 0 for always).
- **Sharing**: a single file opens, several only get added; the same file twice counts once.

## 3.2.3 — deep audit (Dec 23 2026)

- **Page width**: `W()` in folio.js is the body's exact width (`PW`, set in `measure()`), not `window.innerWidth`, which is a whole number. 1080 px at 2.625 is 411.43 wide, and every page drifted by the difference.
- **Direction**: `start()` reads the book's direction, then pins html and body to left-to-right (`folio-ltr`, `folio-rtl` for the children) and horizontal writing, because columns otherwise grow where a page can't be moved to.
- **Tables** (`fitBookTables`): `folio-small`, `folio-smaller`, then `folio-tight` (words break). Notes only in the paged layout; in the scroll layout a note's table scrolls sideways.
- **Black on black**: `BookCss` takes `!important` off text and background colours as a page or style sheet is served. `markInk` gives inline black SVG drawings `folio-ink`, the class Optimize gives pictures.
- **Search** compares `TextIndex.fold` (one kind of quote and dash, no accents). It must keep every character one character. `untag` reads tags as a browser does; the text has to match folio.js's `index()` letter for letter (checked on 166 chapters of the test set).
- **Plain text**: `TextHead.width` finds the width the lines were cut at and `flow` joins them. `oldWrapped` is the 3.2.2 rule and only decides where a long book is cut into parts, like `CUT`. Don't tidy either away.
- **PDF place**: `pageOffset()` can be below 0 (the current page is the one a third of the way down the screen).
- **Library sorting** uses keys noted beforehand (`SortKey`), since a sync changes books on another thread.
- **Excel formats** were compared with LibreOffice, 59 formats and 23 values. What still differs is on purpose (Excel's own 1900 dates, "1." for `#.##`, #### for negative times).
- Tests: more in `test/TT.java` and `test/NT.java`.

## 3.2.2 — bug hunt (Dec 22 2026)

- **Sync**: books whose file is gone are marked missing before the new files are matched, so a move inside the same check finds its book. A renamed file is matched by folder, kind, size and time (`BookMatch.renamed`), only when there is one candidate on each side. A file changed on disk loses its Optimize result (`opt`, `attention`, `optReport`).
- **Backup**: `pending_restore` (books waiting for their files) goes into every export, and a restore keeps the waiting entries the backup lacks. The day's file is built in memory first, then written over.
- **Turning chapters**: `turningAt` is set by `openSection` and cleared by the page's `ready()`. In between, `next`/`prev` and the old page's `onPos` are ignored (4 seconds at most), so folio.js must call `report()` after `ready()`.
- **Highlights** are looked up by their saved words when the text at their offsets is different (`whereHl` in folio.js). The stored offsets don't change, and words that are gone are marked at the old offsets as before.
- **Plain text**: `TextHead.HEAD` finds the headings. `TextHead.CUT` is the old pattern and still decides where a long book is cut into parts, because saved places and highlights count from there. Don't tidy it away.
- **PDF**: a page that can't be opened takes the size of the one before; pages are always closed, since one left open blocks all others.
- Tests: `test/NT.java` (headings, notes), more in `test/MT.java`.

## 3.2 — Duskfall 2.1 (Ev's picks from the One look lab, Dec 22 2026, on top of 2.0)

Look only. The picks: frosted glass, some see-through, faint outline, raised, 22 corners, roomy, mint titles in wide capitals, light white numbers, colour on bars, titles and the main button, pill buttons, lists with thin lines, one kind of card everywhere.
- **One card** (`Glass`). `CARD` is the 2.1 card: #090D1B at 46% under the 145° sheen, a 1dp white 13% outline, and the three-part raised shadow, which is clipped to outside the card (`Glass.shadow`, `clipOutPath`) because the fill is see-through. `Frost` is the same card with its piece of blurred art under it, and shares `Glass.shadow` and `Glass.outline`; its round buttons have no shadow.
- **`FLOAT`** is that card with the standard's solid fill (#0E1424), for things books scroll under: the two selection bars (were Outline Glass, `Frost.bar()` is gone), the search box, the Optimize card, the busy pill.
- **`PAGE`** is the old soft raised surface (opaque #0A0E18, five-part shading), kept for the bars, dock and pills over reading pages (`Ui.readerBar`, `Ui.pagePill`) and for text fields (`Ui.fieldGlass`). Checked: the reader and PDF pictures with only bars up are the same, pixel for pixel, as 3.1's.
- **Sheets, dialogs, toasts** keep 2.0's nearly solid fill; the cards inside them are the 2.1 card.
- **Titles**: `Ui.cardTitle` (Jost 500, 12.5, capitals, mint) for card and section titles; `Ui.kicker` and `Ui.section` use it. `Ui.overline` is the line above the screen title. Sheet and dialog headings stay white (`Ui.h2`).
- **Buttons**: `Ui.R_PILL`; `primary`, `outline`, `danger` and the small in-card buttons (`Ui.small`, `Ui.smallFill`: Undo, Stop, Unlink) are pills. Chips, fields and the search box keep 12dp corners: the picks did not name them.
- The Continue reading title is wider at 12.5, so the card gives the words a little more room and the title may shrink to 88% before it falls back to "Continue".
- Pictures and harness: /mnt/project-files/folio/duskfall-2.1/ (harness is duskfall-2.0's). Not confirmed on the phone.

## 3.1 — Duskfall 2.0 (Ev's standard of Dec 21 2026, replacing 1.1)

Look and motion only. What a later change should know:
- **Art** (`Art`, `assets/art/`). Fan, only at the top of the library. `fan.webp` is the standard's own `Duskfall.still(1080)`; `fan-wide.webp` is the same drawing on a 960x520 window at scale 1.3 (for windows over 536dp wide), both made in headless Chromium from the standard's HTML and saved as WebP at quality 94. `PtrList.dispatchDraw` draws it under the rows, so it scrolls, stretches and blurs with them; `pageTop()` works out how far the page has moved from the row heights. Whole to 330dp, gone at 520dp (sooner on narrow screens, where the picture is shorter). When the title ends below 110dp the dimming reaches that much further down (`Art.dimmer`).
- **Frosted glass** (`Frost`, not `Glass`: that is still the soft raised card). A card is cut from one small blurred copy of the art (`Art.small`, 4dp a pixel, box blur, saturation 1.35), by its place on the page, so nothing is blurred live. Only for things over the art: the Continue reading card, the round header buttons, the empty-library message. With Android's Reduce blur effects on (`disable_window_blurs`) it is solid #0E1424. `Frost.bar()` is Outline Glass, used for the two selection bars: Folio has no tab bar.
- **Continue reading** (`fillHero`): the cover (100x150) stands 50dp out of the card, at least 36dp when the words make the card taller; with little room for words (`tight`) the cover is 84 wide and the title smaller. `artRoom()` is the open space under the title. While selecting, the card is INVISIBLE, not GONE, so the grid doesn't jump.
- **Searching**: results are a list, and lists don't stand on art, so the art fades out (`showArt`) and the header takes its plain buttons.
- **Chips** over the art have a dark backing (`Ui.chipOnArt`): without it the label was 2.3 to 1 on the brightest blade.
- **Reader and PDF bars** keep their 1.1 look through `Ui.readerBar()` (14dp corners). Checked: pictures of the reader screens with the bars up are the same, pixel for pixel, as 3.0.1's. The sheets over them follow 2.0.
- `Ui.Seg`'s underline is 42dp and slides in 320ms (.3,.7,.2,1). `Ui.danger` is the filled rose button for the last step of deleting. Secondary text 13.5, labels 11.5, progress bars 6dp, side margins 20.
- Not in the standard, decided here: the selection bars, chips on art, searching, the empty library, landscape and wide windows.
- Pictures and harness: /mnt/project-files/folio/duskfall-2.0/. Not confirmed on the phone.

## 3.0.1 — audit (UX, bugs, spacing)

Ev (Dec 21 2026) asked for an audit "from numerous perspectives, starting off with user experience", then bugs, then "anywhere in the UI where spacing might be off". Fixes only; ideas that change how something works went to him as suggestions. What a later change should know:
- **Clipping.** `Ui.unclip` turns child clipping off so shadows can spill, and Android only cuts a scroller at its padding when it has some. A scroller with none drew its content over the rest of the screen, so `unclip` gives it 1px at the foot.
- **Sheets.** `Sheet` wraps content that doesn't scroll in a ScrollView, and `DragPanel.onMeasure` works out the width (at most 640dp) and height (85%, less with the keyboard up) on every measure. The space at the foot belongs to the list or scroll view the sheet ends with (`tail`, `setFoot`), so long sheets run on behind the gesture bar. Dialog buttons stack when both labels don't fit on a line. `Sheet.choice` is the row for "one of these"; `Sheet.warmth` is the warm tint card in both readers.
- **What floats at the bottom** of the library is placed only by `LibraryActivity.stack()`: search or selection bar, Optimize card, Undo, busy pill. `Ui.Floor.floor()` tells `Ui.toast` how high to sit. Toasts stay for as long as they take to read.
- **Labels.** `Ui.Even` gives the selection bar's labels one size, `Ui.oneLine` shrinks a label, `Ui.orShort` swaps in a shorter one, `Ui.leading` centres an icon together with its label.
- **Place keeping** (`folio.js`): `KEEP` holds the text at the top of the page (a text node and offset, else a fraction) from the last time the reader moved. Layout changes (`relayout`) go back to it instead of rounding to the page each time. While pictures load, the page stays on the place that was asked for (`keepAt`).
- **Search.** `TextIndex.breaks` marks where blocks meet without a space, for snippets and quotes only: the text and its offsets are unchanged, since saved highlights depend on them. `F.hitAt` reports where the hit is and `placeHitPill` keeps the pill off it and off the title.
- **Colours on light pages.** The accent is nearly white, so Sepia and Paper use their own teal (`THEMES[..][3]`) for links, selection and hits. Word text colours keep their hue but are held to a readable lightness (`.cm`, oklch). Callout titles have a light and a dark set. Word tables break words only when the table can't fit otherwise (`fitTables`).
- **Writing to a book.** The earlier file goes to `<id>.next.epub` first and becomes the Undo copy once the write went well. `BookEdit.recover` puts it back at the next start if the book no longer opens.
- **Folders.** A folder that gives no list throws instead of looking empty (its books were all taken for deleted). Unlinking keeps reading state as entries waiting for their files (`Backup.hold`).
- **JSON** can't hold NaN or infinity and one such value stopped the whole library from saving: floats go through `Store.finite`, series numbers through `OpfMeta.num`.
- Checked: 36 books through Optimize with an independent word count (only the pages the report names were gone), 90 native pictures of 3.0 beside 3.0.1, and the reader page in a desktop browser. Harness and pictures: /mnt/project-files/folio/audit-3.0.1/.
- Not confirmed on the phone.

## 3.0 — Duskfall 1.1 (Ev's standard of Dec 21 2026, replacing Moonglass)
- One dark palette, no picker: backdrop #04091A → #141F38 → #000103 (`Backdrop`, no stars or motion; `Fx` is now only `motion()` plus no-op stubs). Colours and radii are final constants in `Ui` (cards 14, buttons/fields/chips 12, sheet tops 22, checkboxes 7). Jost Light/Regular/Medium/SemiBold in `assets/fonts` (static cuts of Google Fonts' Jost).
- Raised surfaces are `Glass` (CARD, FLOAT, SHEET, CIRCLE, DIALOG, TOAST): opaque #0A0E18 (the standard's no-blur fill, since Android can't blur what scrolls behind a card), the five-part shadow stack drawn with `BlurMaskFilter` outside the view, a 145° sheen and inset edges. Shadows spill outside bounds, so every ancestor needs `clipChildren(false)` and `clipToPadding(false)`: `Ui.unclip`/`keepUnclipped` do this and leave scrolling containers alone.
- Headings uppercase with 0.16em tracking (`Ui.caps`, `Ui.Caps`); body sentence case (`Ui.titleCase` is identity now). Tabs (`Ui.Seg`) are text with a travelling gradient underline. Switch 54×32. Press swells to 1.045 over 160 ms (less on wide rows). Glide easing, 24dp/900 ms rise, 65 ms stagger capped at 5 steps. Reduced motion (animator scale 0) shows final states.
- Overlays (`Sheet`): anchored sheets dim with 5dp blur; confirmations and destructive questions are centered dialogs (`Sheet.confirm`) that can stack over an open sheet; no X, Cancel kept; focus returns to the opener. Editors use `Sheet.guard`, so scrim, Back or drag ask "Discard changes?" when something typed hasn't been saved.
- New wording: "Discard changes?", "Clear kept originals?" (Clear originals now confirms), "Close" in the picture viewer, Cancel in Edit details. Palette setting removed.
- Pictures and the render test (DuskShot): /mnt/project-files/folio/duskfall/.

## 2.9 — Optimize, version 3 (`EpubOptimizer.VERSION` 3)

Ev (Dec 20 2026): "find ways to make Folio's book optimization better, any way you can". Measured on a 24-book set of tricky books (`test/make_tricky.py`) plus the 12-book set from 2.6.
- Safe steps instead of refusing (`Limits`, `Report.left`, shown as "Left as is: …"): fixed layout or PDF-style placement (no junk pages, watermarks, sizes or spans; pictures keep their pixel size), one giant page (no junk pages), no contents list (none made up, Ev's 1.8 rule), pages that can't be repaired or are in an unknown encoding (`EpubPkg.frozen`: kept byte for byte except links to renamed pictures, and exempt from the XHTML check). `attention` is now only DRM, no reading order, or no readable pages. `cantOptimize(b)` in the library ignores flags from older versions.
- Package repairs: `ZipIo` reads the zip itself (backslash names, missing or wrong `container.xml`, mimetype first and stored); `fixMediaTypes` sniffs only vague or mismatched picture types; `fixPathCase` fixes links whose capitals are wrong (only files that need it); `dropMissingPages`; `wrapSpinePictures` puts a picture listed in the spine on a page.
- Encodings (`Xh.decode`): BOM wins; valid UTF-8 is UTF-8; else the declared charset (XML declaration, meta, CSS `@charset`; Latin-1 and ASCII read as windows-1252); else undeclared Western text is read as windows-1252 keeping valid UTF-8 runs (`lenient`). Anything else is `Xh.UNKNOWN` and frozen. Pages are written back as UTF-8 with their declarations fixed (`Xh.encode`).
- Pictures: `Png.pack` re-packs PNGs losslessly (palette 1–8 bit, grey, RGB/RGBA with adaptive filters, level 9) and keeps the result only when it is 5% and 2 KB smaller and decodes to the same pixels (`Images.pixels`, unpremultiplied ARGB). Skips 16-bit, animated, iCCP, gAMA/cHRM without sRGB, over 4.2 MP. JPEGs are re-encoded only when their quality estimate (`EpubTune.jpegQuality`, from the luminance table) is 90 or more, or they are over the size limit. `Svg.tidy`: comments, metadata, editor namespaces, unused xmlns, shortest lossless path and points data (each path checked by its canonical form), whitespace between tags; must stay well-formed and save 1 KB. Path data is skipped by the link and ink scans (`Svg.light`).
- Kobo: `kobo.N.M` sentence spans unwrapped when nothing styles or links to them, Kobo script tags removed; Calibre jacket removed as junk; unreachable scripts dropped.
- Speed and memory: `EpubPkg.save` copies unchanged entries in their compressed form, deflates changed text at 9 and pictures at 1; entries of 64 KB or more spill to `folio-opt-*.bin` next to the input once 48 MB are held (`MEM_BUDGET`); `p.refs()` is cached per file. se-alice (14 MB of drawings) 11.0 → 6.2 s on a desktop JVM; level 9 saving is still about half of that.
- Progress: `Options.progress` (`at(step, 0–1)`, `stopped()`); a stop throws `Stopped` inside the run, the output is deleted and `Report.stopped` is set, and `BookEdit.optimize` then leaves the book's state alone. The library shows `OptRun`'s card (book k of n, title, step, `AuroraBar` for the whole run, Stop), updated at most every 100 ms; import and sync show a percent in the busy pill (`BookEdit.Percent`).
- Report: repairs first, "Left as is" lines muted, drawings without a "(saved …)" figure (the zip squeezes text anyway), "Already clean" when nothing changed.
- Tests: `test/ZT.java` (run by the release build) covers encodings, JPEG quality, PNG strip and pack, drawings (with a 20,000-path fuzz), and whole books (Windows zip, raw copy, repairs, frozen pages, fixed layout, Kobo, jacket, progress, Stop, spilling).
- Not done: font subsetting, splitting giant pages (needs highlight mapping), lossy SVG precision, reading odd encodings in the reader itself, de-obfuscating fonts, a faster level 9 save for huge drawing books.

## 2.8.1 — calm motion (no glitchiness, same look)

- Ev (Dec 20 2026) asked every app to be swept for glitchiness after Lumen 0.89.1. Rules now: nothing redraws while a screen is at rest except the sky's moving parts, which only move views.
- `Fx`: the clock sleeps when nothing moves (woken by `register`, `wake`, `glareOnce`, coming to the front). Glare is one pass (0.25s wait, 3.6s glide) when a screen comes to the front, a sheet opens or the reader's bars appear (`Fx.glareOnce`), not every 8s. Shimmer only on the main action (`Ui.auroraPill()` / `openPrimary`, via `AuroraFill.shimmer()`); chips, icon buttons and `AuroraBar` hold still. `Fx.freeze(view)`: a sheet's blur target is not redrawn while the sheet is up, so RenderEffect doesn't blur again each frame.
- `Backdrop` (window background) is drawn once: sky bitmap, still stars, rings. In the library the twinkling stars, two moons and two comets are `Backdrop.Motion`, views just above it under the list that `step()` only translates, rotates and fades (twinkle opacity ~8/s, moons ~30/s while in the sky, comets every frame while flying). Pictures match the old sky to within 1–3 levels except the comet glow fade.
- No software layers: `Ui.Ring`, the reader `Slider` and `TocRow` draw their shadow layers on the GPU (supported since API 28; minSdk is 30).
- `CoverView`: a quiet panel tile while a cover is read, then a 220ms fade in (no generated-cover flash); one read per cover at a time (`LOADING`), unreadable covers remembered (`FAILED`), `prepareToDraw` off the main thread, `prefetch` of the first 24 books while the cache is under 3/4 full.
- Search: `fold` results are memoised; `visible()` works out sort keys once per book.
- Reader: `Ui.setTextSteady` for the footer and dock labels (skips equal text; a wrap-content label keeps its width so TextView redraws without a layout pass), so page turns and slider drags don't measure the WebView again. Bookmark icon only replaced when it changes.
- Library: the hero card is rebuilt only when what it shows changes; the chip strip keeps its scroll when the header is rebuilt.
- Not changed: `Store.save()` still serializes on the caller (2.2 decision); PDF view was already off the main thread.

## 2.8 — Moonglass (Ev's standard of Dec 19 2026, replacing Skyglass)

- The standard is the "Moonglass standard" HTML Ev keeps (rules, never-use list, three palettes, native Android values). Look and motion only: screens, wording, features and the 2.7 layouts he picked stay.
- `Ui`: palettes `Ui.PAL` (Selenite default, Moonstone, Holo; pref `palette`, offered in Settings where Accent used to be, applied by recreating the library), tokens that change with the palette are non-final statics (`MINT`/`BLUE`/`VIOLET` = accents 1–3, `AURORA`, `MINT_SOFT`, `INK`, `TEXT2`, `PANEL_RGB`, `BG`, `SKY_TOP`, `GLOW1/2`, `STAR`). Status colours stay fixed. Corners: `R_CARD` 22, `R_NAV` 40, `R_SHEET` 34. Motion: `Ui.floaty()` = cubic-bezier(.45,.05,.25,1) everywhere (`spring()`/`easeOut()` now return it), `SLIDE` 700, `RISE` 1100 from 34dp, `STAGGER` 60, `Ui.rise`. `Ui.Seg` is the segmented switch with a sliding highlight. `Ui.toast` draws an in-app glass pill.
- `Glass` (CARD, FLOAT, SHEET, CIRCLE) is Frosted Satin: panel .55→.66, sheen 13→3% at 150°, 21% edge, 20% top line, inner line 6dp in (cards only). Cards can't blur what scrolls behind them on Android, so a sky-coloured frost under the panel hides the stars the way the blur would. Floating bars over pages are 95% so page text never shows through; sheets are 85% over the RenderEffect blur (38dp), solid without blur.
- `Fx`: shimmer (palette fills), glare (all glass but sheets and toasts, in step on an 8s clock), spark (accent 2 ring on a choice). One clock asks for frames only while something moving is on screen: ~30/s for sweeps, every frame while a comet flies, nothing when paused or when animations are off (`ValueAnimator.areAnimatorsEnabled()`), which also makes everything appear in place.
- `Backdrop` is the library window background: gradients cached at half size, stars/rings/moons/comets drawn as vectors; still (no frames) in the reader and PDF windows. Never two comets at once.
- Fonts: Bai Jamjuree Regular/Medium/SemiBold static TTFs (`Ui.DISPLAY` = 600 for headlines and numbers). Inter and Sora removed.

## 2.7.1 — search above the keyboard

- Ev (Dec 20 2026): when the keyboard opened, the search bar shot to the very top of the screen. The search box used to be a row inside the library ListView header; it is now a floating frosted bar outside the list (`showSearchBar`/`placeSearchBar`), 12dp above the keyboard or the navigation bar, moved during the keyboard slide by a `WindowInsetsAnimation.Callback` on `root` (translation from `barInset` to the live IME inset). The list gets 72dp extra bottom padding while searching. The jump could not be reproduced on the JVM, so the fix takes the box out of the list instead of patching list scrolling.

## 2.7 — Skyglass (Ev's picks from the mock-up board, Dec 20 2026)

- Ev's picks: Library A (hero card), Book sheet A (hero sheet), Reader B (dock), Text & Page C (quick), Contents B (line), Optimize C (scoreboard), Settings A (grouped lists); aurora headline, glowing hero ring, aurora-filled main button, progress as a bar under covers, Night page in the sky colour (#070B1A). He asked for plain − and + on the text size (no "A") and found "Needs attention" unclear (now "Can't optimize").
- Fonts: Sora (600/700) and Inter (400/500/600) as variable fonts in `assets/fonts`, picked with `Typeface.Builder.setFontVariationSettings`; Michroma removed. `Ui.titleCase` for headings, buttons and row labels.
- Shared pieces in `Ui`: `title` (aurora text), `primary`/`openPrimary` (aurora pill, ink text), `glassCard`, `glassList`, `kicker`, `section`, `Ring` (aurora ring, glow for heroes), `AuroraBar` (no glow), `iconButton` (glass circle), `pressable` (dip to .96 and spring back, no ripple). Sheets: `Sheet.ROW` rows are gathered into one glass list by `Sheet.group`. A sheet with nothing blurred under it is solid, so page text never shows through.
- A paint with a shader still takes the paint's alpha: set the colour to opaque white before `setShader` (the cover bar and the slider were drawn faint because of this).
- Accent setting and `ColorPicker` removed (the look has one palette). The "Resume bar" switch is now "Continue reading card" (it always controlled the library hero).
- Pictures of every screen were made without a phone with Robolectric (see the project's android-screenshots note); the reader page there is a stand-in text view, since a WebView can't be drawn on the JVM.

## 2.6.2 — a quicker Optimize (same results)

- Text side of Optimize only; output is identical to 2.6.1 on the 12-book test set (same entries, sizes and checksums, same report).
- `EpubPkg.items()` keeps the parsed manifest until the OPF text changes (it was re-read for every `item(id)`), `Xh.attr` keeps one compiled pattern per attribute name, `EpubTune.rules` walks the braces instead of running `RULE` (which went quadratic on some stylesheets), `Xh.hasId` looks for the value first, and patterns that were compiled per call are static.
- Measured on a desktop JVM with pictures left alone: Word conversion 492 → 84 ms, Moby-Dick 1017 → 504 ms, Frankenstein 328 → 245 ms. Picture-heavy books barely move; not timed on a phone.
- Tried and dropped: jumping ahead with `Matcher.region()` and letting the pattern check each candidate. It is fast on the JVM, but on Android `region()`, `reset()` and `find(int)` copy the whole text into the native matcher on every call, so it would have been slower on the phone. Don't call those in a loop over a large text.
- What still takes the time on big books: the level 9 zip of every entry in `EpubPkg.save`, and the whole-file patterns over very large SVG drawings (`Xh.refs`, `EpubTune.svgInk`).
- Tests: `test/XT.java` checks `rules` and `hasId` against the patterns they replace.

## 2.6 — Optimize, version 2 (`EpubOptimizer.VERSION` 2)
Ev said Optimize "has not worked as well as I had hoped" (no details). Measured on a 12-book set (`test/make_testset.py`, `test/measure.py`): 2.5.1 already did the big picture wins (pictures over 1600×2560 or 300 KB), but it refused any book with a page that isn't valid XHTML, never touched fonts, markup or text sizes, and left dark line art invisible in dark themes.
- Repair (`XhtmlRepair`): pages that aren't well-formed are rebuilt the way a browser parses them (implied `</p>`/`</li>`, void tags, stray end tags, quoted attributes, bare `&`/`<`, Office `o:`/`v:`/`w:` tags dropped with text kept, `mso-` declarations dropped). Kept only if every word is the same (`XhtmlRepair.words`); otherwise flagged as before. Checked in Chromium: identical `textContent`.
- Pictures (`shrinkImages`): JPEG APP1/APP13/COM/APP3–12/APP15 dropped losslessly (ICC and Adobe APP14 kept); JPEGs over 96 KB and opaque photo PNGs (≥1500 colours in a sample) re-encoded at q85 when that saves ≥15% and ≥16 KB; PNG artwork stays PNG; EXIF-turned JPEGs untouched (BitmapFactory ignores orientation). `Images.look` gives colours, transparency and ink share.
- Fonts (`EpubTune.unusedFonts`): an `@font-face` whose family no `font-family`/`font`/`<font face>` names is removed, then its file (and its `encryption.xml` entry).
- Text sizes (`EpubTune.fixedSizes`): `font-size`/`line-height` in pt/px become rem (12pt = 16px = 1rem); the reader sets the root size to the user's text size (`html { font-size: {SIZE}px }`), so proportions stay and the setting works. `@page` untouched.
- Spans (`EpubTune.idleSpans`): `<span>`s with no attributes, or only classes that no CSS uses or that only say `font-size: 1em`/`display: inline`, are unwrapped; skipped entirely when any selector styles `span` by type.
- Dark themes: SVGs drawn only in dark grey/black (no picture inside) and PNGs that are dark ink on transparency get `class="folio-ink"`; reader.css inverts them in Night/Black (`{INKFILTER}`).
- Zip written at deflate level 9.
- Text of every page stays identical, and the spine is untouched by the new steps, so `pos`/bookmarks/highlights (section + character offset) need no mapping.
- Version marker now carries the number; unforced runs skip only books at the current version; Importer reads the number; "Optimize whole library" offers every EPUB below the current version (including ones flagged by version 1).
- Tests: `test/XT.java` (run by the release build), measured numbers in the 2.6 PR.
- Not done (possible next steps): font subsetting, SVG path precision (Standard Ebooks illustrated books are 14 MB of vector line art), splitting one-giant-page books (would need highlight offset mapping).

## 1.8
### Optimize (EPUB only) — `EpubOptimizer` (pure Java), run on the phone through `BookEdit.optimize`
- When: automatically for new EPUBs (imported, or found in a linked folder; Settings → Optimize → "Optimize new books", on by default); book menu → Optimize; selection bar → Optimize; View options → "Optimize whole library".
- Order of work: flag-only checks → junk pages → dead links → watermarks → cover page → contents list → unused files → images → details → unused files again → validate.
- Junk pages: by `epub:type` (titlepage, halftitlepage, imprint, colophon, copyright-page, dedication: removed whatever their length), by file name / section id, and by content (copyright wording, "Also by", newsletter, publisher ads, site watermark pages, title/half-title pages that only repeat the title and author). Never guesses on a page over 700 words; guesses are dropped if they add up to more than 20% of the book. A cover page is never junk (Calibre's `titlepage.xhtml` is a cover page).
- Watermarks: short blocks (≤ 25 words) naming OceanofPDF, Z-Library, libgen etc. are removed from kept pages.
- Cover: makes sure the cover image is labelled both ways (`meta name="cover"`, `cover-image`), moves an existing cover page to the front or adds `folio-cover.xhtml` (SVG wrapper) first in the spine.
- Contents: takes the nav (or NCX), drops entries to missing pages, promotes empty wrappers, links heading-only wrappers to their first chapter, removes dead anchors and repeats, ALL CAPS → Title Case, and for fiction bare numbers/Roman numerals → "Chapter X" (or "Part X" when the entry has children). Rewrites nav and NCX only if they differ. If fewer than 2 entries survive, rebuilds from h1–h3 headings.
- Images: JPEG/PNG over 1600×2560 or over 300 KB → fitted to 1600×2560, JPEG quality 85; PNGs with real transparency are only scaled; PNG → JPEG renames the file and updates every reference; SVG viewBox and img width/height are kept truthful. Size-only cases are skipped unless the result is at least 15% smaller.
- Details: title junk removed (site names, "(Z-Library)", "Kindle Edition", trailing "(Author)"), ALL CAPS → Title Case, "Last, First" → "First Last", sort names filled in, series + number from a file name like `Series [N] Title.epub`, series written as `calibre:series` and (EPUB 3 only) `belongs-to-collection`.
- Flag only ("Needs attention" chip, `Book.attention`): DRM, fixed layout, PDF-style absolute positioning, one giant page, no contents list, a page that isn't valid XHTML, a missing page.
- Validation (`EpubOptimizer.validate`): mimetype first and stored, OPF parses, every manifest file exists, spine ids resolve, every XHTML file is well-formed, every nav/NCX link and anchor resolves. On failure the original is kept and the report says why.
- Marker: `<meta name="folio:optimized" content="1"/>` in the OPF; unforced runs skip marked books. `Book.opt` records that the optimizer looked at a book.
- Reading position, bookmarks and highlights are moved to the right pages when pages are removed or added (`BookEdit.pageMap` / `movePlaces`), also on Undo.

### One path for changing files — `BookEdit.apply`
Copy the original aside → build the new file → open it with the reader's `Epub` → replace (`openOutputStream "wt"` for linked files) → keep the copy for Undo. Backups live in the app's `files/undo/`: `<id>.orig.epub` (before Folio's first change) and `<id>.prev.epub` (before the latest change). "Undo last file change" and "Restore original file" are in the book menu; the report sheet has Undo and Undo all. Backups are pruned after 7/30 days or never (Settings; default 30). A book that is open in the reader is never rewritten.

### Details editor
Title, authors (several, each with a sort name), series + number, first published (year), language, publisher, ISBN, subjects/tags, description, fiction/nonfiction. EPUB: written into the OPF by `OpfMeta.write` (only fields that changed; other bytes untouched) with the same backup and Undo. Other formats: stored in Folio. Sort by author uses the sort name; new sort "First published"; search also matches publisher, ISBN, year and subjects.

### Cover swap
"Change cover" picks an image, converts it to JPEG (fits 1600×2560, quality 90), replaces the cover found via `cover-image` / `meta name="cover"`, renames a non-JPEG cover to `.jpg` and updates every reference, fixes SVG viewBox and img sizes, and makes sure a cover page opens the book.

### Series
Subtitle = your own text if set (`Store.seriesSub`, "Edit subtitle" in the series sheet), else the one shared author, else "Various authors". Order: series number, then title.

## Tests (all on a computer; see `test/README.md` in the source)
- Real files: three Standard Ebooks builds (built from their GitHub repos with `se build`, because standardebooks.org is not reachable from the sandbox) and two IDPF EPUB 3 samples. Made for the test from Standard Ebooks text: a store-style EPUB 2 full of junk, an EPUB 3 with a broken contents list, six flag-only files.
- Results for 1.8: EPUBCheck errors never went up (broken-contents book 8 → 0, junk book 1 → 0); a second pass changed nothing on every result; every result opens with the reader's own `Epub` class; unit tests pass.
- Not run on a phone: the on-device path (`BookEdit`: backups, writing into the linked folder, Undo, Android image re-encoding, Android's XML parser) and all new screens. Ev has not yet confirmed 1.8.

## Known gaps and decisions
- JPEGs are written baseline, not progressive (Android has no progressive encoder).
- `belongs-to-collection` is only written to EPUB 3 files (not valid in EPUB 2).
- Android's XML parser rejects HTML-only entities such as `&nbsp;` in more cases than desktop parsers; the optimizer rewrites them as numeric entities when a page fails to parse, so the phone may report "Fixed invalid characters" where the desktop run did not.
- A book with no contents list at all gets no made-up one, as Ev asked. Since 2.9 it still gets the other safe steps and the report says "Left as is".
- Existing books are not optimized automatically, only new ones; use "Optimize whole library".
- The first sync after installing 1.8 re-reads every EPUB once to fill the new detail fields (`Importer.META_VERSION` 4).
- Build: `build.sh` uses aapt2 + javac + dx + zipalign + apksig (`tools/toolchain.sh`).
