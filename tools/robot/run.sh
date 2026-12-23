#!/usr/bin/env bash
# Starts an Android emulator, installs an APK and lets the robot (Robot.java) tap through it. See README.md.
#   tools/robot/run.sh <new.apk> [<the version people have now>.apk]
# PART=1 PARTS=3 takes a third of the screens, so three phones can share the work.
# Needs ANDROID_HOME, Java and a computer that can run the emulator, such as GitHub's.
# The pictures, the words on each screen and the report go to robot-out/.
set -euo pipefail
NEW=$(realpath "$1"); OLD=${2:+$(realpath "$2")}
cd "$(dirname "$0")"
HERE=$PWD; OUT=$(git rev-parse --show-toplevel)/robot-out; rm -rf "$OUT"; mkdir -p "$OUT"
export ANDROID_AVD_HOME=$HOME/.android/avd; mkdir -p "$ANDROID_AVD_HOME"
API=36; IMAGE="system-images;android-$API;google_apis;x86_64"
SDK=$ANDROID_HOME; SM=$SDK/cmdline-tools/latest/bin; export PATH=$SDK/platform-tools:$SDK/emulator:$SM:$PATH
APP=$(python3 -c 'import json;print(json.load(open("tour.json"))["app"])')

echo "::group::Build the robot"
W=$(mktemp -d); BT=$(ls -d "$SDK"/build-tools/3[4-9]* | sort -V | tail -1); JAR=$(ls "$SDK"/platforms/android-3[4-6]/android.jar | sort -V | tail -1)
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -o "$W/robot.apk"
mkdir "$W/classes"; javac -nowarn -source 8 -target 8 -bootclasspath "$JAR" -d "$W/classes" Robot.java
"$BT/d8" --lib "$JAR" --min-api 34 --output "$W" $(find "$W/classes" -name '*.class')
(cd "$W" && zip -q robot.apk classes.dex)
"$BT/zipalign" -f 4 "$W/robot.apk" "$W/aligned.apk"
# A throwaway key, only for the robot itself. It never signs an app.
keytool -genkeypair -keystore "$W/k" -storepass robots -alias robot -keyalg RSA -dname CN=robot -validity 30 2>/dev/null
"$BT/apksigner" sign --ks "$W/k" --ks-pass pass:robots "$W/aligned.apk"
echo "::endgroup::"

echo "::group::Start the phone"
if [ -z "$(adb devices | grep -w device || true)" ]; then
  # The downloads now and then fail; the phone itself now and then does not start.
  for i in 1 2 3; do (yes || true) | sdkmanager --install emulator platform-tools "$IMAGE" > "$W/sdk.log" 2>&1 && break; tail -5 "$W/sdk.log"; [ $i = 3 ] && exit 1; sleep 15; done
  for i in 1 2 3; do
    echo no | avdmanager create avd -f -n robot -k "$IMAGE" -d pixel_6 > "$W/avd.log" 2>&1 || cat "$W/avd.log"
    printf 'hw.ramSize=4096\nhw.cpu.ncore=4\ndisk.dataPartition.size=6G\nhw.keyboard=yes\n' >> "$ANDROID_AVD_HOME/robot.avd/config.ini"
    emulator -avd robot -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -camera-back none -camera-front none > "$OUT/emulator.log" 2>&1 &
    EMU=$!
    if timeout 300 bash -c 'adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed | tr -d "\r")" = 1 ]; do sleep 2; done'; then break; fi
    echo "The phone did not start (try $i)"; tail -5 "$OUT/emulator.log"; kill $EMU || true; sleep 5; adb kill-server; [ $i = 3 ] && exit 1
  done
fi
adb shell 'settings put global hide_error_dialogs 1; settings put global verifier_verify_adb_installs 0; settings put system screen_off_timeout 1800000; settings put secure show_ime_with_hard_keyboard 1; settings put system accelerometer_rotation 0; cmd uimode night yes; svc power stayon true; wm dismiss-keyguard; input keyevent 82'
adb install -r "$W/aligned.apk" > /dev/null
adb shell mkdir -p /data/local/tmp/robot; adb push tour.json /data/local/tmp/robot/tour.json > /dev/null
echo "::endgroup::"

adb() { # the link to the phone drops now and then: wait for it and ask again
  local i; for i in 1 2 3; do command adb "$@" && return; [ $? = 255 ] || return 1; echo "Lost the phone during: adb ${*:1:4}" >&2; sleep 5; timeout 90 $SDK/platform-tools/adb wait-for-device || tail -5 "$OUT/emulator.log" >&2; done; return 1
}
robot() { # mode
  adb shell am force-stop robot.tapper
  timeout 2700 adb shell am instrument -w -r -e mode "$1" -e part "${PART:-1}" -e parts "${PARTS:-1}" robot.tapper/.Robot | tee "$W/am.log" | sed -un 's/^INSTRUMENTATION_STATUS: say=//p' || true
  adb pull -q /sdcard/Android/data/robot.tapper/files/. "$OUT/" > /dev/null || true
  [ -f "$OUT/report-$1.json" ] || { tail -30 "$W/am.log" "$OUT/emulator.log"; echo '{"mode":"'"$1"'","visited":[],"problems":[{"kind":"robot","where":"the robot","text":"It stopped without a report","steps":[]}]}' > "$OUT/report-$1.json"; }
}
# An app that needs books, songs or a week of data to have anything to show gets them here.
seed() { if [ -f "$HERE/seed.sh" ]; then APP=$APP bash "$HERE/seed.sh"; fi; }
fresh() { command adb uninstall "$APP" > /dev/null 2>&1 || true; adb install "$1" > /dev/null; seed; }

echo "▸ A new phone: $(basename "$NEW")"
fresh "$NEW"; robot tour
# A crash is a crash. A slow phone can look like a missing screen, so that has to happen twice.
if python3 "$HERE/report.py" "$OUT" soft; then
  echo "▸ Once more, to be sure"; mkdir -p "$OUT/first-try"; mv "$OUT"/*.jpg "$OUT"/*.txt "$OUT"/report-tour.json "$OUT/first-try/"
  adb shell rm -rf /sdcard/Android/data/robot.tapper/files; fresh "$NEW"; robot tour
fi
if [ -n "$OLD" ] && [ "${PART:-1}" = 1 ]; then
  echo "▸ Updating from $(basename "$OLD")"
  fresh "$OLD"; robot open; rm -f "$OUT/report-open.json" "$OUT"/*-opened.jpg; adb shell rm -rf /sdcard/Android/data/robot.tapper/files
  adb install -r "$NEW" > /dev/null; robot open
fi
# The same pictures and words again in the log itself, for whoever can read the log but not download files:
#   python3 tools/robot/report.py unpack <saved log> <folder>
echo "::group::Pictures and words, packed"; (cd "$OUT" && tar cz --exclude=first-try --exclude=emulator.log . | base64 -w 3000 | sed 's/^/robot-pack:/'); echo "::endgroup::"
python3 "$HERE/report.py" "$OUT"
