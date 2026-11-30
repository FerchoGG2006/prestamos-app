package com.cartera.infrastructure.security;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Optional;

/**
 * Almacenamiento local cifrado (AES-256-GCM) para la opción "Recordar contraseña en este equipo"
 * del login de escritorio. Nunca escribe credenciales en texto claro ni las sincroniza a la nube.
 */
public final class RememberedLoginStore {

    public record Credentials(String username, String password) {}

    private static final int SALT_LEN = 16;
    private static final int IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int PBKDF2_ITERS = 65_536;
    private static final String PEPPER = "KrediaDesktop::RememberedLogin::v1";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path filePath;

    public RememberedLoginStore(Path filePath) {
        this.filePath = filePath;
    }

    public static RememberedLoginStore defaultStore() {
        String customDir = System.getProperty("cartera.office.dir", "").trim();
        Path baseDir = customDir.isEmpty()
                ? Path.of(System.getProperty("user.home", "."), ".sistema-cartera")
                : Path.of(customDir);
        return new RememberedLoginStore(baseDir.resolve(".remembered_login.dat"));
    }

    public void save(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            clear();
            return;
        }
        try {
            if (filePath.getParent() != null) {
                Files.createDirectories(filePath.getParent());
            }
            byte[] salt = new byte[SALT_LEN];
            byte[] iv = new byte[IV_LEN];
            RANDOM.nextBytes(salt);
            RANDOM.nextBytes(iv);

            ByteArrayOutputStream plainOut = new ByteArrayOutputStream();
            try (DataOutputStream dos = new DataOutputStream(plainOut)) {
                dos.writeUTF(username.trim());
                dos.writeUTF(password);
            }

            SecretKey key = deriveKey(salt);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plainOut.toByteArray());

            ByteArrayOutputStream blob = new ByteArrayOutputStream(SALT_LEN + IV_LEN + encrypted.length);
            blob.write(salt);
            blob.write(iv);
            blob.write(encrypted);
            Files.write(filePath, blob.toByteArray());
        } catch (Exception ignored) {
            // Never block login flow if local disk prevents saving remembered state
        }
    }

    public Optional<Credentials> load() {
        try {
            if (!Files.exists(filePath)) {
                return Optional.empty();
            }
            byte[] raw = Files.readAllBytes(filePath);
            if (raw.length <= SALT_LEN + IV_LEN) {
                return Optional.empty();
            }
            byte[] salt = new byte[SALT_LEN];
            byte[] iv = new byte[IV_LEN];
            byte[] encrypted = new byte[raw.length - SALT_LEN - IV_LEN];
            System.arraycopy(raw, 0, salt, 0, SALT_LEN);
            System.arraycopy(raw, SALT_LEN, iv, 0, IV_LEN);
            System.arraycopy(raw, SALT_LEN + IV_LEN, encrypted, 0, encrypted.length);

            SecretKey key = deriveKey(salt);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(encrypted);

            try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(plain))) {
                String user = dis.readUTF();
                String pass = dis.readUTF();
                if (user.isBlank() || pass.isEmpty()) {
                    return Optional.empty();
                }
                return Optional.of(new Credentials(user, pass));
            }
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    public void clear() {
        try {
            Files.deleteIfExists(filePath);
        } catch (Exception ignored) {}
    }

    private static SecretKey deriveKey(byte[] salt) throws Exception {
        String machineSeed = System.getProperty("user.name", "kredia")
                + "|" + System.getProperty("user.home", "")
                + "|" + PEPPER;
        PBEKeySpec spec = new PBEKeySpec(machineSeed.toCharArray(), salt, PBKDF2_ITERS, 256);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] encoded = factory.generateSecret(spec).getEncoded();
            return new SecretKeySpec(encoded, "AES");
        } finally {
            spec.clearPassword();
        }
    }
}
