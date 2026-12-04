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
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.UserPrincipal;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Almacenamiento local protegido para la opción "Recordar contraseña en este equipo"
 * del login de escritorio:
 * - En Windows, envuelve los datos con Windows DPAPI (CurrentUser) + ACL exclusivo del usuario propietario.
 * - Mantiene respaldo cifrado AES-256-GCM (PBKDF2 65.536 iteraciones) con lectura retrocompatible del formato v1.
 * - Nunca escribe credenciales en texto claro ni las sincroniza a la nube.
 */
public final class RememberedLoginStore {

    public record Credentials(String username, String password) {}

    private static final byte[] MAGIC_DPAPI_V2 = "KRD2DPAPI:".getBytes(StandardCharsets.US_ASCII);
    private static final int SALT_LEN = 16;
    private static final int IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int PBKDF2_ITERS = 65_536;
    private static final String PEPPER = "KrediaDesktop::RememberedLogin::v1";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path filePath;
    private final boolean dpapiEnabled;

    public RememberedLoginStore(Path filePath) {
        this(filePath, isWindows() && !"false".equalsIgnoreCase(System.getProperty("kredia.dpapi.enabled", "true")));
    }

    public RememberedLoginStore(Path filePath, boolean dpapiEnabled) {
        this.filePath = filePath;
        this.dpapiEnabled = dpapiEnabled;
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

            ByteArrayOutputStream plainOut = new ByteArrayOutputStream();
            try (DataOutputStream dos = new DataOutputStream(plainOut)) {
                dos.writeUTF(username.trim());
                dos.writeUTF(password);
            }
            byte[] plainBytes = plainOut.toByteArray();

            byte[] outputBlob = null;
            if (dpapiEnabled) {
                outputBlob = protectWithWindowsDpapi(plainBytes);
            }
            if (outputBlob == null) {
                outputBlob = encryptAesGcmV1(plainBytes);
            }

            Files.write(filePath, outputBlob);
            restrictFileToCurrentUser(filePath);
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
            if (raw.length == 0) {
                return Optional.empty();
            }

            byte[] plain;
            if (startsWith(raw, MAGIC_DPAPI_V2)) {
                byte[] dpapiPayload = new byte[raw.length - MAGIC_DPAPI_V2.length];
                System.arraycopy(raw, MAGIC_DPAPI_V2.length, dpapiPayload, 0, dpapiPayload.length);
                plain = unprotectWithWindowsDpapi(dpapiPayload);
                if (plain == null) return Optional.empty();
            } else {
                plain = decryptAesGcmV1(raw);
                if (plain == null) return Optional.empty();
            }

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

    private static byte[] encryptAesGcmV1(byte[] plainBytes) throws Exception {
        byte[] salt = new byte[SALT_LEN];
        byte[] iv = new byte[IV_LEN];
        RANDOM.nextBytes(salt);
        RANDOM.nextBytes(iv);

        SecretKey key = deriveKey(salt);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] encrypted = cipher.doFinal(plainBytes);

        ByteArrayOutputStream blob = new ByteArrayOutputStream(SALT_LEN + IV_LEN + encrypted.length);
        blob.write(salt);
        blob.write(iv);
        blob.write(encrypted);
        return blob.toByteArray();
    }

    private static byte[] decryptAesGcmV1(byte[] raw) {
        try {
            if (raw.length <= SALT_LEN + IV_LEN) return null;
            byte[] salt = new byte[SALT_LEN];
            byte[] iv = new byte[IV_LEN];
            byte[] encrypted = new byte[raw.length - SALT_LEN - IV_LEN];
            System.arraycopy(raw, 0, salt, 0, SALT_LEN);
            System.arraycopy(raw, SALT_LEN, iv, 0, IV_LEN);
            System.arraycopy(raw, SALT_LEN + IV_LEN, encrypted, 0, encrypted.length);

            SecretKey key = deriveKey(salt);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return cipher.doFinal(encrypted);
        } catch (Exception ex) {
            return null;
        }
    }

    private static byte[] protectWithWindowsDpapi(byte[] plainBytes) {
        try {
            String b64In = Base64.getEncoder().encodeToString(plainBytes);
            String script = "Add-Type -AssemblyName System.Security; "
                    + "$b = [Convert]::FromBase64String([Console]::In.ReadToEnd().Trim()); "
                    + "$p = [System.Security.Cryptography.ProtectedData]::Protect($b, $null, [System.Security.Cryptography.DataProtectionScope]::CurrentUser); "
                    + "[Convert]::ToBase64String($p)";
            String b64Out = runPowerShell(script, b64In);
            if (b64Out == null || b64Out.isBlank()) return null;
            byte[] protectedBytes = Base64.getDecoder().decode(b64Out.trim());
            ByteArrayOutputStream out = new ByteArrayOutputStream(MAGIC_DPAPI_V2.length + protectedBytes.length);
            out.write(MAGIC_DPAPI_V2);
            out.write(protectedBytes);
            return out.toByteArray();
        } catch (Exception ex) {
            return null;
        }
    }

    private static byte[] unprotectWithWindowsDpapi(byte[] protectedBytes) {
        try {
            String b64In = Base64.getEncoder().encodeToString(protectedBytes);
            String script = "Add-Type -AssemblyName System.Security; "
                    + "$b = [Convert]::FromBase64String([Console]::In.ReadToEnd().Trim()); "
                    + "$u = [System.Security.Cryptography.ProtectedData]::Unprotect($b, $null, [System.Security.Cryptography.DataProtectionScope]::CurrentUser); "
                    + "[Convert]::ToBase64String($u)";
            String b64Out = runPowerShell(script, b64In);
            if (b64Out == null || b64Out.isBlank()) return null;
            return Base64.getDecoder().decode(b64Out.trim());
        } catch (Exception ex) {
            return null;
        }
    }

    private static String runPowerShell(String script, String stdinPayload) throws Exception {
        Process proc = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script)
                .redirectErrorStream(false)
                .start();
        try (var os = proc.getOutputStream()) {
            os.write(stdinPayload.getBytes(StandardCharsets.UTF_8));
            os.flush();
        }
        boolean finished = proc.waitFor(5, TimeUnit.SECONDS);
        if (!finished) {
            proc.destroyForcibly();
            return null;
        }
        if (proc.exitValue() != 0) return null;
        return new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
    }

    private static void restrictFileToCurrentUser(Path path) {
        try {
            AclFileAttributeView aclView = Files.getFileAttributeView(path, AclFileAttributeView.class);
            if (aclView != null) {
                UserPrincipal owner = aclView.getOwner();
                if (owner != null) {
                    AclEntry ownerFull = AclEntry.newBuilder()
                            .setType(AclEntryType.ALLOW)
                            .setPrincipal(owner)
                            .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                            .build();
                    aclView.setAcl(List.of(ownerFull));
                }
            }
        } catch (Exception ignored) {
            // Best-effort OS ACL hardening
        }
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) return false;
        }
        return true;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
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
