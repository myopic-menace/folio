#!/usr/bin/env bash
# Opens one made-up book or document of each kind in Folio, the way another app would.
set -euo pipefail
cd "$(dirname "$0")"
D=/data/data/$APP/cache/robot
adb shell am start -W -n "$APP/com.ev.folio.LibraryActivity" > /dev/null; sleep 3 # makes the app's folders
adb shell mkdir -p /data/local/tmp/robot-books; adb push -q books/. /data/local/tmp/robot-books/ > /dev/null
adb shell "su 0 sh -c 'mkdir -p $D; cp /data/local/tmp/robot-books/* $D/; chown -R \$(stat -c %u:%g /data/data/$APP) $D; chcon -R \$(stat -c %C /data/data/$APP) $D'"
kind() { case "$1" in *epub) echo application/epub+zip;; *pdf) echo application/pdf;; *md) echo text/markdown;; *txt) echo text/plain;;
  *docx) echo application/vnd.openxmlformats-officedocument.wordprocessingml.document;; *xlsx) echo application/vnd.openxmlformats-officedocument.spreadsheetml.sheet;; *pptx) echo application/vnd.openxmlformats-officedocument.presentationml.presentation;; esac; }
for f in books/*; do
  n=$(basename "$f")
  adb shell "am start -W -a android.intent.action.VIEW -d 'file://$D/${n// /%20}' -t $(kind "$n") -n $APP/com.ev.folio.LibraryActivity" | grep -i "error\|exception" || true
  sleep 5
done
echo "Books in Folio: $(adb shell "su 0 sh -c 'find /data/data/$APP /storage/emulated/0/Android/data/$APP -path \"*books/*\" -type f'" | wc -l)"
adb shell am force-stop "$APP"
