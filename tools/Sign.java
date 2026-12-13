import com.android.apksig.*;
import java.io.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;

/** Sign <keystore.p12> <pass> <alias> <in.apk> <out.apk>   or   Sign verify <apk> */
public class Sign {
  public static void main(String[] a) throws Exception {
    if (a[0].equals("verify")) { verify(new File(a[1])); return; }
    KeyStore ks = KeyStore.getInstance("PKCS12");
    try (FileInputStream f = new FileInputStream(a[0])) { ks.load(f, a[1].toCharArray()); }
    PrivateKey key = (PrivateKey) ks.getKey(a[2], a[1].toCharArray());
    X509Certificate cert = (X509Certificate) ks.getCertificate(a[2]);
    ApkSigner.SignerConfig sc = new ApkSigner.SignerConfig.Builder(a[2], key, Collections.singletonList(cert)).build();
    new ApkSigner.Builder(Collections.singletonList(sc)).setInputApk(new File(a[3])).setOutputApk(new File(a[4]))
      .setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(true).setMinSdkVersion(30).build().sign();
  }

  static void verify(File apk) throws Exception {
    ApkVerifier.Result r = new ApkVerifier.Builder(apk).build().verify();
    System.out.println("verified=" + r.isVerified() + " v2=" + r.isVerifiedUsingV2Scheme() + " v3=" + r.isVerifiedUsingV3Scheme());
    for (ApkVerifier.IssueWithParams e : r.getErrors()) System.out.println("ERR " + e);
    if (!r.isVerified()) System.exit(1);
  }
}
