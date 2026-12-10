#!/bin/bash
# Rebuilds the SDK-free Android toolchain Folio's build.sh expects in /home/claude/tc. Needs GitHub and PyPI only.
set -e
T=/home/claude/tc
mkdir -p $T && cd $T
[ -d bt ] || { git clone -q --depth 1 --filter=blob:none --sparse https://github.com/GrapheneOS/platform_prebuilts_build-tools bt && git -C bt sparse-checkout set common/framework linux-x86/bin linux-x86/lib64; chmod +x bt/linux-x86/bin/zipalign; }
[ -d aj ] || { git clone -q --depth 1 --filter=blob:none --sparse https://github.com/Reginer/aosp-android-jar aj && git -C aj sparse-checkout set android-34; }
[ -d apksig ] || git clone -q --depth 1 https://github.com/GrapheneOS/platform_tools_apksig apksig
[ -d apksig-out ] || { mkdir apksig-out && javac -nowarn -d apksig-out $(find apksig/src/main -name '*.java' | grep -v -E 'kms/(gcp|aws)'); }
[ -d aapt ] || { mkdir aapt && (cd aapt && pip download aapt2 --no-deps -q && unzip -qo *.whl && chmod +x aapt2/bin/Linux/aapt2); }
mkdir -p tools
cat > tools/Sign.java <<'J'
import com.android.apksig.*;
import java.io.File;
import java.io.FileInputStream;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
public class Sign {
  public static void main(String[] a) throws Exception {
    if (a[0].equals("verify")) {
      ApkVerifier.Result r = new ApkVerifier.Builder(new File(a[1])).build().verify();
      System.out.println("verified=" + r.isVerified() + " v2=" + r.isVerifiedUsingV2Scheme() + " v3=" + r.isVerifiedUsingV3Scheme());
      for (ApkVerifier.IssueWithParams i : r.getErrors()) System.out.println("ERR " + i);
      return;
    }
    KeyStore ks = KeyStore.getInstance("PKCS12");
    ks.load(new FileInputStream(a[0]), a[1].toCharArray());
    PrivateKey k = (PrivateKey) ks.getKey(a[2], a[1].toCharArray());
    List<X509Certificate> c = new ArrayList<>();
    for (java.security.cert.Certificate x : ks.getCertificateChain(a[2])) c.add((X509Certificate) x);
    ApkSigner.SignerConfig sc = new ApkSigner.SignerConfig.Builder("folio", k, c).build();
    new ApkSigner.Builder(Collections.singletonList(sc)).setInputApk(new File(a[3])).setOutputApk(new File(a[4]))
      .setMinSdkVersion(26).setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(true).build().sign();
  }
}
J
javac -nowarn -cp apksig-out -d tools tools/Sign.java
# XmlPullParser on the JVM (for test/RT.java, which runs the reader's own Epub class): kxml2 + the interfaces from android.jar
if [ ! -d jvmxml ]; then
  [ -d kxml2 ] || git clone -q --depth 1 https://github.com/kobjects/kxml2
  mkdir jvmxml && cd jvmxml && unzip -qo ../aj/android-34/android.jar 'org/xmlpull/*' && rm -f org/xmlpull/v1/XmlPullParserFactory.class
  mkdir -p src/org/xmlpull/v1 && cat > src/org/xmlpull/v1/XmlPullParserFactory.java <<'J'
package org.xmlpull.v1;
public class XmlPullParserFactory {
    boolean ns;
    public static XmlPullParserFactory newInstance() { return new XmlPullParserFactory(); }
    public void setNamespaceAware(boolean b) { ns = b; }
    public void setFeature(String n, boolean v) {}
    public XmlPullParser newPullParser() throws XmlPullParserException {
        org.kxml2.io.KXmlParser p = new org.kxml2.io.KXmlParser();
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, ns);
        return p;
    }
}
J
  javac -nowarn -cp . -d . ../kxml2/src/main/java/org/kxml2/io/KXmlParser.java src/org/xmlpull/v1/XmlPullParserFactory.java
fi
echo "toolchain ready in $T — restore the signing key to $T/folio.p12 (project doc folio-signing-key), then: VC=<code> VN=<version> ./build.sh"
