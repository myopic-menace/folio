#!/usr/bin/env bash
# Opens one made-up book or document of each kind in Folio, the way another app would.
set -euo pipefail
cd "$(dirname "$0")"
adb shell mkdir -p /sdcard/Download/robot; adb push -q books/. /sdcard/Download/robot/ > /dev/null
adb shell content call --uri content://media --method scan_volume --arg external_primary > /dev/null
kind() { case "$1" in *epub) echo application/epub+zip;; *pdf) echo application/pdf;; *md) echo text/markdown;; *txt) echo text/plain;;
  *docx) echo application/vnd.openxmlformats-officedocument.wordprocessingml.document;; *xlsx) echo application/vnd.openxmlformats-officedocument.spreadsheetml.sheet;; *pptx) echo application/vnd.openxmlformats-officedocument.presentationml.presentation;; esac; }
for f in books/*; do
  n=$(basename "$f"); id=$(adb shell "content query --uri content://media/external/file --projection _id --where \"_display_name='$n'\"" | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | tail -1)
  adb shell "su 0 am start -W -a android.intent.action.VIEW -d content://media/external/file/$id -t $(kind "$n") --grant-read-uri-permission -n $APP/com.ev.folio.LibraryActivity" > /dev/null
  sleep 5
done
adb shell am force-stop "$APP"
