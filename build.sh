#!/bin/bash
# Builds Folio without the Android SDK: aapt2 + javac + dx + zipalign + apksig.
set -e
T=${TC:-/home/claude/tc}
export LD_LIBRARY_PATH=$T/bt/linux-x86/lib64
JAR=$T/aj/android-34/android.jar
JAVA_JAR=$T/aj/android-36/android.jar     # the words of a PDF can be read since Android 15 (PdfText checks before it does)
VC=${VC:-1}
VN=${VN:-1.0}
cd "$(dirname "$0")"
rm -rf build && mkdir -p build/classes build/apk

sed -e "s/android:versionCode=\"[0-9]*\"/android:versionCode=\"$VC\"/" -e "s/android:versionName=\"[^\"]*\"/android:versionName=\"$VN\"/" AndroidManifest.xml > build/AndroidManifest.xml
AAPT=$T/aapt/aapt2/bin/Linux/aapt2
$AAPT compile --dir res -o build/res.zip
$AAPT link -o build/base.apk -I $JAR --manifest build/AndroidManifest.xml --min-sdk-version 30 --target-sdk-version 36 --version-code $VC --version-name $VN build/res.zip
mkdir -p build/apk && (cd build/apk && unzip -qo ../base.apk)
cp -r assets build/apk/assets

javac -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath $JAVA_JAR -cp $JAVA_JAR -d build/classes $(find src -name '*.java') 2>&1 \
  | grep -v -E "JAVA_TOOL|^Note:|bootstrap class path|source value 8|target value 8|To suppress warnings|^warning: \[options\]|^[0-9]+ warnings?$" || true
[ -f build/classes/com/ev/folio/LibraryActivity.class ] || { echo "javac failed"; exit 1; }
java -cp $T/bt/common/framework/dx.jar com.android.dx.command.Main --dex --min-sdk-version=26 \
  --output=build/apk/classes.dex build/classes 2>&1 | grep -v JAVA_TOOL || true
[ -f build/apk/classes.dex ] || { echo "dx failed"; exit 1; }

python3 - <<'EOF'
import zipfile, os
z = zipfile.ZipFile('build/unsigned.apk', 'w')
root = 'build/apk'
order = ['AndroidManifest.xml', 'classes.dex', 'resources.arsc']
files = order + sorted(os.path.relpath(os.path.join(d, f), root) for d, _, fs in os.walk(root) for f in fs if os.path.relpath(os.path.join(d, f), root) not in order)
for rel in files:
    stored = rel == 'resources.arsc' or rel.endswith('.png')
    z.write(os.path.join(root, rel), rel, compress_type=zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED)
z.close()
EOF
$T/bt/linux-x86/bin/zipalign -f -p 4 build/unsigned.apk build/aligned.apk
mkdir -p out
java -cp $T/apksig-out:$T/tools Sign ${KEY:-$T/folio.p12} "${KEY_PASS:?set KEY_PASS to the keystore password}" folio build/aligned.apk out/Folio-$VN.apk 2>&1 | grep -v JAVA_TOOL || true
java -cp $T/apksig-out:$T/tools Sign verify out/Folio-$VN.apk 2>&1 | grep -v JAVA_TOOL || true
# Signing key guard: the APK must be signed by the key pinned in signing-cert.sha256, or it
# will not install as an update. Never make a new key to get past this; restore the existing one.
python3 -I tools/apk-cert.py "out/Folio-$VN.apk" --expect "$(tr -d ' \n' < signing-cert.sha256)" >/dev/null || { rm -f "out/Folio-$VN.apk"; echo "✗ Wrong signing key: restore the original key, do not create a new one." >&2; exit 1; }
echo "▸ Signer matches signing-cert.sha256"
$T/bt/linux-x86/bin/zipalign -c -p 4 out/Folio-$VN.apk && echo "aligned ok"
ls -l out/Folio-$VN.apk
