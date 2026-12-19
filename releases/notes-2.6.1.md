Folio 2.6.1: Optimize no longer gets stuck

- Optimize could run forever on a book with a stray quote in one of its tags: a doubled quote, such as `<p class="a"">`, or an apostrophe in an unquoted link, such as `href=it's`. The repair step went round in circles on it and never finished. It now steps over the stray quote, repairs the page and keeps every word.
