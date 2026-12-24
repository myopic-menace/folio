#!/usr/bin/env bash
# Checks Folio's reader page in a real Chromium: badly made books, notes, page counts, chapter names, places. About a minute.
#   test/page/run.sh              all of them
#   test/page/run.sh bad notes    some
# Needs node with playwright (or playwright-core and CHROME=/path/to/chrome).
set -uo pipefail
cd "$(dirname "$0")"
LOG=$(mktemp -d); wrong=0; names=${*:-bad quirks notes count heads early page scroll long}; pids=()
for n in $names; do
  if [ "$n" = quirks ]; then QUIRKS=1 timeout 400 node bad.js > "$LOG/$n" 2>&1 & else timeout 400 node "$n.js" > "$LOG/$n" 2>&1 & fi
  pids+=($!)
done
i=0
for n in $names; do
  if wait "${pids[$i]}"; then echo "✓ $n"; else echo "✗ $n"; grep -v '^ok' "$LOG/$n" | tail -20; wrong=1; fi
  i=$((i + 1))
done
exit $wrong
