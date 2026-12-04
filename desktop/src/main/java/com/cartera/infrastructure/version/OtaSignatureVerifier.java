package com.cartera.infrastructure.version;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Locale;

/**
 * Verificador criptográfico Ed25519 (JDK 21 nativo) para manifiestos de actualización OTA.
 * Garantiza que un parche OTA solo se instale si la firma asimétrica coincide con la clave pública oficial.
 */
public final class OtaSignatureVerifier {

    private OtaSignatureVerifier() {}

    /** Construye el mensaje canónico firmado para un manifiesto OTA. */
    public static String canonicalPayload(String latestVersion, String sha256, long sizeBytes, String coreJarUrl) {
        return String.join("|",
                safe(latestVersion),
                safe(sha256).toLowerCase(Locale.ROOT),
                String.valueOf(Math.max(0L, sizeBytes)),
                safe(coreJarUrl)
        );
    }

    public static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
            return kpg.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException("Ed25519 no disponible en el JDK actual", ex);
        }
    }

    public static String signBase64(String canonicalMessage, PrivateKey privateKey) {
        try {
            Signature sig = Signature.getInstance("Ed25519");
            sig.initSign(privateKey);
            sig.update(canonicalMessage.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sig.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Error firmando manifiesto OTA con Ed25519", ex);
        }
    }

    public static boolean verifyBase64(String canonicalMessage, String signatureBase64, String publicKeyX509Base64) {
        if (canonicalMessage == null || signatureBase64 == null || signatureBase64.isBlank()
                || publicKeyX509Base64 == null || publicKeyX509Base64.isBlank()) {
            return false;
        }
        try {
            byte[] pubBytes = Base64.getDecoder().decode(publicKeyX509Base64.trim());
            PublicKey publicKey = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(pubBytes));
            byte[] sigBytes = Base64.getDecoder().decode(signatureBase64.trim());
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey);
            verifier.update(canonicalMessage.getBytes(StandardCharsets.UTF_8));
            return verifier.verify(sigBytes);
        } catch (Exception ex) {
            return false;
        }
    }

    public static PrivateKey parsePrivateKeyBase64(String pkcs8Base64) {
        try {
            byte[] raw = Base64.getDecoder().decode(pkcs8Base64.trim());
            return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(raw));
        } catch (Exception ex) {
            throw new IllegalArgumentException("Clave privada Ed25519 PKCS#8 inválida", ex);
        }
    }

    public static String encodePublicKeyBase64(PublicKey key) {
        return Base64.getEncoder().encodeToString(key.getEncoded());
    }

    private static String safe(String val) {
        return val == null ? "" : val.trim();
    }
}
