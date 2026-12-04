package com.cartera.infrastructure.backup;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;

/**
 * Cifrado autenticado para paquetes de respaldo de Kredia Desktop (.kredia-backup).
 * Formato binario KRDB1:
 *   [0..7]   MAGIC ("KRDB1\0\0\0")
 *   [8..11]  PBKDF2 iterations (big-endian int, default 210,000)
 *   [12..27] Random salt (16 bytes)
 *   [28..39] Random GCM IV (12 bytes)
 *   [40..N]  AES-256-GCM ciphertext + 128-bit authentication tag (header [0..39] bound as AAD)
 */
public final class BackupEncryptionUtil {

    public static final String ENCRYPTED_EXTENSION = ".kredia-backup";
    public static final int MIN_PASSPHRASE_LENGTH = 8;
    public static final int DEFAULT_PBKDF2_ITERATIONS = 210_000;
    private static final int MIN_ALLOWED_ITERATIONS = 100_000;
    private static final int MAX_ALLOWED_ITERATIONS = 2_000_000;
    private static final byte[] MAGIC = new byte[]{'K', 'R', 'D', 'B', '1', 0, 0, 0};
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int HEADER_BYTES = MAGIC.length + 4 + SALT_BYTES + IV_BYTES; // 40 bytes
    private static final int GCM_TAG_BITS = 128;
    private static final int AES_KEY_BITS = 256;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private BackupEncryptionUtil() {}

    public static boolean isEncryptedBackup(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return false;
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] prefix = in.readNBytes(MAGIC.length);
            return Arrays.equals(MAGIC, prefix);
        } catch (IOException ignored) {
            return false;
        }
    }

    public static Path encryptFile(Path plainSource, Path encryptedTarget, char[] passphrase) {
        if (plainSource == null || !Files.isRegularFile(plainSource)) {
            throw new IllegalArgumentException("El archivo origen para cifrar no existe.");
        }
        if (encryptedTarget == null || Files.isDirectory(encryptedTarget)) {
            throw new IllegalArgumentException("El destino del respaldo cifrado debe ser un archivo válido.");
        }
        if (passphrase == null || passphrase.length < MIN_PASSPHRASE_LENGTH) {
            throw new IllegalArgumentException(
                    "La contraseña del respaldo cifrado debe tener al menos " + MIN_PASSPHRASE_LENGTH + " caracteres."
            );
        }

        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        SECURE_RANDOM.nextBytes(salt);
        SECURE_RANDOM.nextBytes(iv);

        byte[] header = buildHeader(DEFAULT_PBKDF2_ITERATIONS, salt, iv);
        Path parent = encryptedTarget.toAbsolutePath().normalize().getParent();
        Path partial = encryptedTarget.resolveSibling(encryptedTarget.getFileName() + ".partial-" + UUID.randomUUID());

        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
            SecretKeySpec key = deriveKey(passphrase, salt, DEFAULT_PBKDF2_ITERATIONS);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(header);

            try (InputStream in = Files.newInputStream(plainSource);
                 OutputStream rawOut = Files.newOutputStream(partial)) {
                rawOut.write(header);
                try (CipherOutputStream cipherOut = new CipherOutputStream(rawOut, cipher)) {
                    in.transferTo(cipherOut);
                }
            }
            Files.move(partial, encryptedTarget, StandardCopyOption.REPLACE_EXISTING);
            return encryptedTarget;
        } catch (Exception ex) {
            try {
                Files.deleteIfExists(partial);
            } catch (IOException cleanup) {
                ex.addSuppressed(cleanup);
            }
            throw new IllegalStateException("No se pudo cifrar el paquete de respaldo: " + ex.getMessage(), ex);
        }
    }

    /**
     * Descifra y autentica un archivo .kredia-backup hacia un archivo temporal que el llamador debe eliminar.
     * Rechaza de forma determinista contraseñas inválidas o alteraciones de 1 byte en encabezado o carga útil.
     */
    public static Path decryptToTempFile(Path encryptedSource, char[] passphrase) {
        if (encryptedSource == null || !Files.isRegularFile(encryptedSource)) {
            throw new IllegalArgumentException("El archivo de respaldo cifrado no existe.");
        }
        if (passphrase == null || passphrase.length == 0) {
            throw new IllegalArgumentException("Este respaldo está cifrado. Ingrese la contraseña para continuar.");
        }

        Path tempPlain = null;
        try {
            tempPlain = Files.createTempFile("kredia-decrypted-", ".zip");
            try (InputStream rawIn = Files.newInputStream(encryptedSource)) {
                byte[] header = rawIn.readNBytes(HEADER_BYTES);
                if (header.length < HEADER_BYTES) {
                    throw new IllegalArgumentException("El archivo de respaldo cifrado está truncado o corrupto.");
                }
                if (!Arrays.equals(MAGIC, 0, MAGIC.length, header, 0, MAGIC.length)) {
                    throw new IllegalArgumentException("Formato de respaldo cifrado no reconocido.");
                }

                ByteBuffer buf = ByteBuffer.wrap(header, MAGIC.length, HEADER_BYTES - MAGIC.length);
                int iterations = buf.getInt();
                if (iterations < MIN_ALLOWED_ITERATIONS || iterations > MAX_ALLOWED_ITERATIONS) {
                    throw new IllegalArgumentException("Parámetros criptográficos fuera de rango seguro.");
                }
                byte[] salt = new byte[SALT_BYTES];
                byte[] iv = new byte[IV_BYTES];
                buf.get(salt);
                buf.get(iv);

                SecretKeySpec key = deriveKey(passphrase, salt, iterations);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
                cipher.updateAAD(header);

                try (CipherInputStream cipherIn = new CipherInputStream(rawIn, cipher);
                     OutputStream out = Files.newOutputStream(tempPlain)) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = cipherIn.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
            }
            return tempPlain;
        } catch (IllegalArgumentException ex) {
            deleteQuietly(tempPlain);
            throw ex;
        } catch (IOException ex) {
            deleteQuietly(tempPlain);
            if (containsAuthFailure(ex)) {
                throw new IllegalArgumentException(
                        "Contraseña incorrecta o archivo de respaldo alterado (falló la verificación criptográfica GCM).", ex
                );
            }
            throw new IllegalArgumentException("No se pudo descifrar el respaldo: " + ex.getMessage(), ex);
        } catch (GeneralSecurityException ex) {
            deleteQuietly(tempPlain);
            throw new IllegalArgumentException(
                    "Contraseña incorrecta o archivo de respaldo alterado (falló la verificación criptográfica GCM).", ex
            );
        }
    }

    private static boolean containsAuthFailure(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof AEADBadTagException) {
                return true;
            }
            String msg = cur.getMessage();
            if (msg != null && (msg.contains("Tag mismatch") || msg.contains("AEADBadTagException"))) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static byte[] buildHeader(int iterations, byte[] salt, byte[] iv) {
        ByteBuffer buf = ByteBuffer.allocate(HEADER_BYTES);
        buf.put(MAGIC);
        buf.putInt(iterations);
        buf.put(salt);
        buf.put(iv);
        return buf.array();
    }

    private static SecretKeySpec deriveKey(char[] passphrase, byte[] salt, int iterations) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(passphrase, salt, iterations, AES_KEY_BITS);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] keyBytes = factory.generateSecret(spec).getEncoded();
            try {
                return new SecretKeySpec(keyBytes, "AES");
            } finally {
                Arrays.fill(keyBytes, (byte) 0);
            }
        } finally {
            spec.clearPassword();
        }
    }

    public static void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {}
        }
    }

    public static String magicLabel() {
        return new String(MAGIC, 0, 5, StandardCharsets.US_ASCII);
    }
}
