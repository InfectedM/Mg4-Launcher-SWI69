import com.android.apksig.ApkSigner;

import java.io.File;
import java.io.FileInputStream;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Collections;

/** Signs an APK (v1 + v2 schemes) with the key stored in a PKCS12 keystore. */
public class Sign {
    public static void main(String[] a) throws Exception {
        if (a.length != 5) {
            System.err.println("usage: Sign <keystore.p12> <password-file> <alias> <in.apk> <out.apk>");
            System.exit(2);
        }
        KeyStore ks = KeyStore.getInstance("PKCS12");
        char[] password = java.nio.file.Files.readString(java.nio.file.Path.of(a[1])).stripTrailing().toCharArray();
        PrivateKey key;
        try (FileInputStream in = new FileInputStream(a[0])) {
            ks.load(in, password);
            key = (PrivateKey) ks.getKey(a[2], password);
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
        X509Certificate cert = (X509Certificate) ks.getCertificate(a[2]);
        String digest = java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));
        boolean production = digest.equals("c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8");
        if (production != "platform".equals(a[2]))
            throw new IllegalArgumentException("Wrong signing certificate for " + a[2]);
        ApkSigner.SignerConfig cfg = new ApkSigner.SignerConfig.Builder(
                "CERT", key, Collections.singletonList(cert)).build();
        new ApkSigner.Builder(Collections.singletonList(cfg))
                .setInputApk(new File(a[3]))
                .setOutputApk(new File(a[4]))
                .setMinSdkVersion(26)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(false)
                .build()
                .sign();
        System.out.println("signed: " + a[4]);
    }
}
