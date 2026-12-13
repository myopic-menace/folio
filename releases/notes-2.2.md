Folio 2.2: fixes and small improvements

- PDFs are now marked Finished when you reach the end of the last page (before, only EPUBs and other books could finish).
- Library search ignores accents: "pokemon" finds "Pokémon", "bronte" finds "Brontë".
- Sorting by title skips "The", "A" and "An", and numbers count up properly ("Book 2" before "Book 10").
- Your library index can't be wiped by one damaged save any more: Folio keeps the last good copy and falls back to it.
- Saving your place no longer writes to storage on the main thread, so page turns stay smooth in big libraries.
- Two changes to the same book at once (for example Optimize running on new books while you edit one) can no longer step on each other; the second one asks you to try again in a moment.
- A book that's open in the reader is never swapped for its folder original mid-read.
- Removing a book or unlinking its folder also clears its Undo copies, so they stop taking space.
- Same signing key as 1.4 onward: installs over 2.1 and keeps your library.
