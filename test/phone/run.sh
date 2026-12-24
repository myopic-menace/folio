#!/usr/bin/env bash
# Runs Folio's real screens on a pretend phone (Robolectric), the checks every release has to pass.
#   test/phone/run.sh                        all of them (about 6 minutes on 4 cores)
#   test/phone/run.sh LooksTest              one class
#   test/phone/run.sh LooksTest smallPdf     one test
#   OPTS="-Dsteps=2000 -Dmore=100" test/phone/run.sh MonkeyTest     longer, in another order
# Needs java 17 or newer, maven and git. Downloads go to $W (default ~/.cache/folio-phone); pictures of every screen to $W/shots.
set -euo pipefail
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
HERE=$(cd "$(dirname "$0")" && pwd); REPO=$(cd "$HERE/../.." && pwd)
W=${W:-$HOME/.cache/folio-phone}
MIRRORS="https://maven-central.storage-download.googleapis.com/maven2 https://repo1.maven.org/maven2"     # Google's copy of Maven Central, and the real one
SDKS="14-robolectric-10818077-i7 15-robolectric-12650502-i7"     # the tests run on 14; Robolectric looks for its newest one too
SABLE=1e98db1a199e8f7f85541af26bfc27019501b132     # Sable/android-platforms, as in tools/toolchain.sh
ATEST=d32bb14109c3a7dcff24166dbdbe5c13acd0825e     # android/android-test
mkdir -p "$W/sdk" "$W/log"
get() { # file, addresses to try in turn
  local to=$1 u; shift; [ -f "$to" ] && return
  for u in "$@"; do curl -sfL --retry 3 --connect-timeout 20 --max-time 400 "$u" -o "$to.part" && mv "$to.part" "$to" && return; done
  echo "✗ couldn't fetch $1" >&2; exit 1
}

get "$W/android.jar" https://raw.githubusercontent.com/Sable/android-platforms/$SABLE/android-36/android.jar
echo "d9eb9da824d9e247a352f570f01e1169e725b2954bca9e283a71786c59b59f9a  $W/android.jar" | sha256sum -c --quiet -
for V in $SDKS; do J=android-all-instrumented-$V.jar; get "$W/sdk/$J" $(printf "%s/org/robolectric/android-all-instrumented/$V/$J " $MIRRORS); done
G=org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath
[ -s "$W/cp.txt" ] || (cd "$HERE" && { mvn -q -B -s mirror.xml $G -Dmdep.outputFile="$W/cp.txt" || mvn -q -B $G -Dmdep.outputFile="$W/cp.txt"; })
CP=$(cat "$W/cp.txt")

# androidx.test comes as Android libraries, which plain java can't read; the part Robolectric needs is compiled from its source
if [ ! -f "$W/androidx/ok" ]; then
  rm -rf "$W/atest" "$W/androidx"; mkdir -p "$W/androidx"
  git init -q "$W/atest"; git -C "$W/atest" sparse-checkout set runner/monitor/java espresso/idling_resource/java
  git -C "$W/atest" fetch -q --depth 1 --filter=blob:none https://github.com/android/android-test $ATEST
  git -C "$W/atest" checkout -q FETCH_HEAD
  S=$W/atest/src; mkdir -p "$S/androidx/annotation" "$S/androidx/tracing"
  cp -r "$W/atest/runner/monitor/java/." "$W/atest/espresso/idling_resource/java/." "$S/"
  for f in MonitoringInstrumentation FileTestStorage AndroidXTracer ExposedInstrumentationApi InstrumentationConnection DefaultInterceptingActivityFactory PlatformTestStorageRegistry Tracing; do find "$S" -name "$f.java" -delete; done
  A="package androidx.annotation; import java.lang.annotation.*; @Retention(RetentionPolicy.CLASS) public @interface"
  echo "$A NonNull {}" > "$S/androidx/annotation/NonNull.java"
  echo "$A Nullable {}" > "$S/androidx/annotation/Nullable.java"
  echo "$A VisibleForTesting { int PRIVATE = 2; int PACKAGE_PRIVATE = 3; int PROTECTED = 4; int NONE = 5; int otherwise() default PRIVATE; }" > "$S/androidx/annotation/VisibleForTesting.java"
  echo "$A RestrictTo { Scope[] value(); enum Scope { LIBRARY, LIBRARY_GROUP, LIBRARY_GROUP_PREFIX, GROUP_ID, TESTS, SUBCLASSES } }" > "$S/androidx/annotation/RestrictTo.java"
  echo 'package androidx.tracing; public final class Trace { public static void beginSection(String s) {} public static void endSection() {} public static boolean isEnabled() { return false; } public static void beginAsyncSection(String s, int c) {} public static void endAsyncSection(String s, int c) {} }' > "$S/androidx/tracing/Trace.java"
  find "$S" -name '*.java' > "$W/atest/files"
  javac -nowarn -encoding UTF-8 -d "$W/androidx" -cp "$W/android.jar:$CP" @"$W/atest/files" 2>&1 | grep -v '^Note' || true
  [ -f "$W/androidx/androidx/test/platform/app/InstrumentationRegistry.class" ] || { echo "androidx.test didn't compile" >&2; exit 1; }
  touch "$W/androidx/ok"
fi

rm -rf "$W/app" "$W/tests"; mkdir -p "$W/app" "$W/tests"
find "$REPO/src" -name '*.java' > "$W/files"
javac -nowarn -encoding UTF-8 -d "$W/app" -cp "$W/android.jar" @"$W/files" 2>&1 | grep -v '^Note' || true
javac -nowarn -encoding UTF-8 -d "$W/tests" -cp "$W/android.jar:$W/app:$W/androidx:$CP" "$HERE"/java/*.java 2>&1 | grep -v '^Note' || true

# every test as "Class method", each in a java of its own
all() { for f in "$HERE"/java/${1:-*}Test.java; do c=$(basename "$f" .java); grep -oE '@Test[^{]*void [a-zA-Z0-9]+\(' "$f" | sed -E "s/.*void ([a-zA-Z0-9]+)\(/$c \1/"; done; }
if [ $# -ge 2 ]; then C=$1; shift; LIST=$(printf "$C %s\n" "$@"); else LIST=$(all "${1:+${1%Test}}"); fi
one() {
  L=$W/log/$1-$2.log
  timeout 400 java -Xmx2g --add-opens java.base/java.io=ALL-UNNAMED -Drobolectric.offline=true -Drobolectric.dependency.dir="$W/sdk" -Drepo="$REPO" -Dshots="$W/shots" ${OPTS:-} \
    -cp "$W/tests:$W/app:$W/androidx:$CP:$W/android.jar" com.ev.folio.One "$1" "$2" > "$L" 2>&1 && grep '^PASS' "$L" && return
  echo "FAIL $1 $2"; grep '^LOOK' "$L" || grep -A 12 '^FAIL' "$L" | grep -vE 'org.junit|jdk.internal|java.base|org.robolectric' | cut -c1-300 || tail -20 "$L"
  return 1
}
export -f one; export W REPO CP OPTS
if echo "$LIST" | xargs -P "${JOBS:-$(nproc)}" -L 1 bash -c 'one $0 $1'; then echo "All $(echo "$LIST" | wc -l) phone checks passed"; else echo "✗ phone checks failed" >&2; exit 1; fi
