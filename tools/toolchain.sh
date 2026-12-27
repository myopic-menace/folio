#!/usr/bin/env bash
# Sets up the Gradle-free toolchain build.sh expects, in $TC (default /home/claude/tc).
# Used by .github/workflows/build-release.yml and by anyone building locally.
# Every download is pinned to a commit or version and checked against its SHA-256,
# because this toolchain runs in the same job that holds the signing key.
set -euo pipefail
TC=${TC:-/home/claude/tc}
SABLE=1e98db1a199e8f7f85541af26bfc27019501b132     # Sable/android-platforms (android.jar stubs)
PREBUILT=f61cfbcb609173e1040753a2b9e8fbe8517343f9  # LineageOS/android_prebuilts_build-tools lineage-21.0
APKSIG=6447768c0e8ab4385a47e7bb85e6bdba0085dced    # LineageOS/android_tools_apksig lineage-20.0
JSON=66163bfe4b14afbef54b4cc0512c7693b384aca1      # stleary/JSON-java
AAPT2_WHL=https://files.pythonhosted.org/packages/8d/18/9af0fde83ea6b2d05ed23ec2005d799df6d2e363e887279c5308fc3c7473/aapt2-0.2.1-py3-none-any.whl
HERE=$(cd "$(dirname "$0")" && pwd)

# The file server turns builds away for a while now and then (429): the waits double, up to about four minutes in all.
get() { # url, dest, sha256
  mkdir -p "$(dirname "$2")"
  if [ ! -f "$2" ] || ! echo "$3  $2" | sha256sum -c --quiet - 2>/dev/null; then
    curl -sfL --retry 8 --retry-max-time 400 "$1" -o "$2.part"
    echo "$3  $2.part" | sha256sum -c --quiet - || { echo "✗ checksum mismatch: $1" >&2; rm -f "$2.part"; exit 1; }
    mv "$2.part" "$2"
  fi
}
fetch_commit() { # repo, sha, dir
  [ -d "$3/.git" ] && [ "$(git -C "$3" rev-parse HEAD 2>/dev/null)" = "$2" ] && return
  rm -rf "$3"; git init -q "$3"
  git -C "$3" fetch -q --depth 1 "https://github.com/$1" "$2"
  git -C "$3" checkout -q FETCH_HEAD
}

echo "▸ android.jar 34 + 36"
get https://raw.githubusercontent.com/Sable/android-platforms/$SABLE/android-36/android.jar $TC/aj/android-36/android.jar d9eb9da824d9e247a352f570f01e1169e725b2954bca9e283a71786c59b59f9a
get https://raw.githubusercontent.com/Sable/android-platforms/$SABLE/android-34/android.jar $TC/aj/android-34/android.jar 6cea1df3efb77103ac3e2beb9bf4718964b0e0869ab16d39d29d5cbae1c147ad

echo "▸ dx, zipalign"
P=https://raw.githubusercontent.com/LineageOS/android_prebuilts_build-tools/$PREBUILT
get $P/common/framework/dx.jar $TC/bt/common/framework/dx.jar 5f6487da171f50eb500abe1f1a465f19b1978ca3ef4cbfcc05ce01418bfaba3a
get $P/linux-x86/bin/zipalign $TC/bt/linux-x86/bin/zipalign 056bd37923be0dd91b4af1764189a938490e2df0450efc2df0cae711170812a6
get $P/linux-x86/lib64/libc++.so $TC/bt/linux-x86/lib64/libc++.so 81fbdd02883b70fa321a9e60bcff7d851110966881640a43f0ec2d7adbb9fc01
chmod +x $TC/bt/linux-x86/bin/zipalign

echo "▸ aapt2"
get $AAPT2_WHL $TC/aapt2-0.2.1-py3-none-any.whl a49805fdf6b92ce3fbf237b5f3fb988b2d6eb43131cd2cdd5e3cfe55d6b93ab8
rm -rf $TC/aapt2dl; mkdir -p $TC/aapt2dl
(cd $TC/aapt2dl && python3 -I -m zipfile -e $TC/aapt2-0.2.1-py3-none-any.whl .)
chmod +x $TC/aapt2dl/aapt2/bin/Linux/aapt2

echo "▸ apksig"
fetch_commit LineageOS/android_tools_apksig $APKSIG $TC/src/apksig
rm -rf $TC/apksig-classes; mkdir -p $TC/apksig-classes
javac -nowarn -d $TC/apksig-classes $(find $TC/src/apksig/src/main/java -name '*.java' | grep -vE 'kms/(gcp|aws)/') 2>&1 | grep -vE 'JAVA_TOOL|^Note' || true
test -f $TC/apksig-classes/com/android/apksig/ApkSigner.class

echo "▸ org.json (JVM tests)"
fetch_commit stleary/JSON-java $JSON $TC/src/json
rm -rf $TC/json/classes; mkdir -p $TC/json/classes
javac -nowarn -d $TC/json/classes $(find $TC/src/json/src/main/java -name '*.java') 2>&1 | grep -vE 'JAVA_TOOL|^Note' || true
test -f $TC/json/classes/org/json/JSONObject.class

echo "▸ Sign"
rm -rf $TC/sign; mkdir -p $TC/sign
javac -nowarn -cp $TC/apksig-classes -d $TC/sign "$HERE/Sign.java" 2>&1 | grep -v JAVA_TOOL || true
test -f $TC/sign/Sign.class

echo "▸ Paths build.sh expects"
ln -sfn aapt2dl $TC/aapt
ln -sfn apksig-classes $TC/apksig-out
ln -sfn sign $TC/tools
echo "▸ Toolchain ready in $TC"
