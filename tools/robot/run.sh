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

adb() { # the link to the phone drops now and then: wait for it and ask again
  local i; for i in 1 2 3; do command adb "$@" && return; echo "The phone did not answer: adb ${*:1:4}" >&2; sleep 5; timeout 90 $SDK/platform-tools/adb wait-for-device || true; done; return 1
}
trap '[ $? = 0 ] || { echo "::group::What the emulator said"; tail -n 60 "$OUT/emulator.log"; free -m; pgrep -af qemu | cut -c1-200; echo "::endgroup::"; }' EXIT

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

phone() { # start one, or a new one when the last one died
  echo "::group::Start the phone"
  [ -z "${EMU:-}" ] || { kill -9 $EMU 2>/dev/null || true; pkill -9 qemu-system || true; command adb kill-server || true; sleep 3; }
  local i p
  for i in 1 2 3; do
    echo no | avdmanager create avd -f -n robot -k "$IMAGE" -d pixel_6 > "$W/avd.log" 2>&1 || cat "$W/avd.log"
    # The size of a normal phone (411 by 914), drawn with fewer dots: everything is drawn without a graphics card here.
    sed -i '/^hw.lcd\|^hw.ramSize\|^hw.cpu.ncore\|^skin\|^disk.dataPartition/d' "$ANDROID_AVD_HOME/robot.avd/config.ini"
    printf 'hw.lcd.width=720\nhw.lcd.height=1600\nhw.lcd.density=280\nhw.ramSize=4096\nhw.cpu.ncore=3\ndisk.dataPartition.size=6G\nhw.keyboard=yes\n' >> "$ANDROID_AVD_HOME/robot.avd/config.ini"
    # Other ways to draw (swiftshader_indirect, with or without Vulkan) crash the emulator when a web page starts.
    emulator -avd robot -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swangle_indirect -camera-back none -camera-front none > "$OUT/emulator.log" 2>&1 &
    EMU=$!
    if timeout 300 bash -c 'adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed | tr -d "\r")" = 1 ]; do sleep 2; done'; then break; fi
    echo "The phone did not start (try $i)"; tail -n 5 "$OUT/emulator.log"; kill -9 $EMU || true; sleep 5; command adb kill-server; [ $i = 3 ] && exit 1
  done
  adb shell 'settings put global hide_error_dialogs 1; settings put global verifier_verify_adb_installs 0; settings put system screen_off_timeout 1800000; settings put secure show_ime_with_hard_keyboard 1; settings put secure immersive_mode_confirmations confirmed; settings put system accelerometer_rotation 0; cmd uimode night yes; svc power stayon true; wm dismiss-keyguard; input keyevent 82'
  # Google's own apps wake up and update themselves in the first minutes, which takes the whole computer. None of the apps needs them.
  for p in com.google.android.googlequicksearchbox com.android.vending com.google.android.apps.messaging com.google.android.apps.photos com.google.android.youtube com.google.android.apps.maps com.google.android.adservices.api com.google.android.apps.wellbeing; do command adb shell pm disable-user --user 0 $p > /dev/null 2>&1 || true; done
  for i in $(seq 40); do [ "$(command adb shell cat /proc/loadavg | cut -d. -f1)" -lt 4 ] && break; sleep 3; done; command adb shell cat /proc/loadavg
  adb install -r "$W/aligned.apk" > /dev/null
  adb shell mkdir -p /data/local/tmp/robot; adb push tour.json /data/local/tmp/robot/tour.json > /dev/null
  echo "::endgroup::"
}
alive() { timeout 20 $SDK/platform-tools/adb shell true 2> /dev/null; }

# The downloads now and then fail.
for i in 1 2 3; do (yes || true) | sdkmanager --install emulator platform-tools "$IMAGE" > "$W/sdk.log" 2>&1 && break; tail -n 5 "$W/sdk.log"; [ $i = 3 ] && exit 1; sleep 15; done

robot() { # mode
  adb shell am force-stop robot.tapper
  timeout 2700 adb shell am instrument -w -r -e mode "$1" -e part "${PART:-1}" -e parts "${PARTS:-1}" robot.tapper/.Robot | tee "$W/am.log" | sed -un 's/^INSTRUMENTATION_STATUS: say=//p' || true
  if ! alive; then echo "The phone died"; tail -n 3 "$OUT/emulator.log"; else adb pull -q /sdcard/Android/data/robot.tapper/files/. "$OUT/" > /dev/null || true; fi
  [ -f "$OUT/report-$1.json" ] || { tail -n 30 "$W/am.log"; echo '{"mode":"'"$1"'","visited":[],"problems":[{"kind":"robot","where":"the robot","text":"It stopped without a report","steps":[]}]}' > "$OUT/report-$1.json"; }
}
# An app that needs books, songs or a week of data to have anything to show gets them here.
seed() { if [ -f "$HERE/seed.sh" ]; then APP=$APP bash "$HERE/seed.sh"; fi; }
fresh() { alive || phone; command adb uninstall "$APP" > /dev/null 2>&1 || true; adb install "$1" > /dev/null; seed; }

echo "▸ A new phone: $(basename "$NEW")"
fresh "$NEW"; robot tour
# The phone itself can die. That says nothing about the app, so a new one starts over.
for again in 1 2; do
  python3 "$HERE/report.py" "$OUT" died || break
  echo "▸ Starting over on a new phone"; mkdir -p "$OUT/try-$again"; find "$OUT" -maxdepth 1 -type f ! -name emulator.log -exec mv {} "$OUT/try-$again/" \;
  fresh "$NEW"; adb shell rm -rf /sdcard/Android/data/robot.tapper/files; robot tour
done
if [ -n "$OLD" ] && [ "${PART:-1}" = 1 ]; then
  echo "▸ Updating from $(basename "$OLD")"
  fresh "$OLD"; robot open; rm -f "$OUT/report-open.json" "$OUT"/*-opened.jpg; adb shell rm -rf /sdcard/Android/data/robot.tapper/files
  adb install -r "$NEW" > /dev/null; robot open
fi
# The same pictures and words again in the log itself, for whoever can read the log but not download files:
#   python3 tools/robot/report.py unpack <saved log> <folder>
echo "::group::Pictures and words, packed"; (cd "$OUT" && tar cz --exclude='try-*' --exclude=emulator.log . | base64 -w 3000 | sed 's/^/robot-pack:/'); echo "::endgroup::"
python3 "$HERE/report.py" "$OUT"
