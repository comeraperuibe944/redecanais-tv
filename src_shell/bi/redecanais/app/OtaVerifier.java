package bi.redecanais.app;

import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;

public final class OtaVerifier {

    private OtaVerifier() {}

    public static String sha256Hex(byte[] data) {
        if (data == null) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            return toHex(digest);
        } catch (Exception e) {
            return "";
        }
    }

    public static String sha256Hex(File file) {
        if (file == null || !file.isFile()) return "";
        FileInputStream fis = null;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            fis = new FileInputStream(file);
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            return toHex(md.digest());
        } catch (Exception e) {
            return "";
        } finally {
            if (fis != null) {
                try { fis.close(); } catch (Exception ignored) {}
            }
        }
    }

    private static String toHex(byte[] bytes) {
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    public static boolean verifyRsaSha256(byte[] data, String signatureBase64) {
        if (data == null || signatureBase64 == null || signatureBase64.trim().isEmpty()) {
            return false;
        }
        try {
            byte[] pubDer = Base64.decode(OtaPublicKey.RSA_PUBLIC_KEY_B64, Base64.DEFAULT);
            KeyFactory kf = KeyFactory.getInstance("RSA");
            PublicKey pubKey = kf.generatePublic(new X509EncodedKeySpec(pubDer));

            byte[] sigBytes = Base64.decode(signatureBase64.trim(), Base64.DEFAULT);
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initVerify(pubKey);
            sig.update(data);
            return sig.verify(sigBytes);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean verifyManifestSignature(JSONObject manifest) {
        if (manifest == null) return false;
        String manifestSig = manifest.optString("manifestSig", "").trim();
        if (manifestSig.isEmpty()) return false;

        int webVersion = manifest.optInt("webVersion", -1);
        String configSha256 = manifest.optString("configSha256", "");
        String cssSha256 = manifest.optString("cssSha256", "");
        String jsSha256 = manifest.optString("jsSha256", "");
        int dexVersion = manifest.optInt("dexVersion", -1);
        String dexSha256 = manifest.optString("dexSha256", "");
        int minShellVersion = manifest.optInt("minShellVersion", -1);
        String apkSha256 = manifest.optString("apkSha256", "");

        if (webVersion < 0 || dexVersion < 0 || minShellVersion < 0) {
            return false;
        }

        String canonical = webVersion + "|" + configSha256 + "|" + cssSha256 + "|" + jsSha256
                + "|" + dexVersion + "|" + dexSha256 + "|" + minShellVersion + "|" + apkSha256;
        return verifyRsaSha256(canonical.getBytes(StandardCharsets.UTF_8), manifestSig);
    }
}
