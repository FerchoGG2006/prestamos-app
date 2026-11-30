package com.cartera.ui;

import com.cartera.infrastructure.licensing.OfficeLicensingService;
import com.cartera.infrastructure.security.RememberedLoginStore;
import com.cartera.ui.views.DashboardView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class DesktopLoginOnboardingTest {

    @Test
    void rememberedLoginStoreEncryptsCredentialsAndClearsCleanly(@TempDir Path tempDir) throws Exception {
        Path storeFile = tempDir.resolve(".remembered_login.dat");
        RememberedLoginStore store = new RememberedLoginStore(storeFile);

        assertTrue(store.load().isEmpty(), "Empty store must return Optional.empty()");

        store.save("admin_fbv", "MiClaveSecreta2026!");
        assertTrue(Files.exists(storeFile), "Encrypted credentials file must be created");

        String rawFileText = new String(Files.readAllBytes(storeFile), StandardCharsets.ISO_8859_1);
        assertFalse(rawFileText.contains("MiClaveSecreta2026!"), "Password must NEVER appear in plaintext on disk");
        assertFalse(rawFileText.contains("admin_fbv"), "Username must NEVER appear in plaintext on disk");

        var loaded = store.load();
        assertTrue(loaded.isPresent(), "Encrypted credentials must decrypt cleanly");
        assertEquals("admin_fbv", loaded.get().username());
        assertEquals("MiClaveSecreta2026!", loaded.get().password());

        store.clear();
        assertFalse(Files.exists(storeFile), "clear() must delete remembered credentials file");
        assertTrue(store.load().isEmpty(), "Cleared store must return Optional.empty()");
    }

    @Test
    void vendorWhatsAppUrlsUseOfficialDistributorNumber() {
        assertEquals("573005390069", OfficeLicensingService.VENDOR_WHATSAPP_PHONE);
        assertEquals("+57 300 539 0069", OfficeLicensingService.VENDOR_WHATSAPP_DISPLAY);

        String accessUrl = OfficeLicensingService.buildVendorAccessRequestUrl();
        assertTrue(accessUrl.startsWith("https://wa.me/573005390069?text="));
        assertTrue(accessUrl.contains("Kredia"));

        String resetUrl = OfficeLicensingService.buildVendorPasswordSupportUrl("admin_fbv");
        assertTrue(resetUrl.startsWith("https://wa.me/573005390069?text="));
        assertTrue(resetUrl.contains("admin_fbv"));
    }

    @Test
    void welcomeBannerShowsOnlyForAdminInBrandNewUndismissedOffice() {
        assertTrue(DashboardView.shouldShowNewOfficeWelcomeBanner(true, 0L, false));
        assertFalse(DashboardView.shouldShowNewOfficeWelcomeBanner(false, 0L, false));
        assertFalse(DashboardView.shouldShowNewOfficeWelcomeBanner(true, 1L, false));
        assertFalse(DashboardView.shouldShowNewOfficeWelcomeBanner(true, 0L, true));
    }

    @Test
    void loginViewHidesDistributorButtonAndIncludesParityControls() throws Exception {
        String src = Files.readString(Path.of("src/main/java/com/cartera/ui/views/LoginView.java"));
        assertFalse(src.contains("new Button(\"Acceso distribuidor\")"),
                "Visible distributor button must be removed from public login screen");
        assertTrue(src.contains("KeyCode.K") && src.contains("isControlDown") && src.contains("isShiftDown"),
                "Hidden Ctrl+Shift+K shortcut must remain wired");
        assertTrue(src.contains("SECRET_LOGO_CLICKS = 5"),
                "Hidden 5-click logo trigger must remain wired");
        assertTrue(src.contains("Recordar contraseña en este equipo"),
                "Remember password checkbox must be present on Desktop login");
        assertTrue(src.contains("togglePasswordVisibility"),
                "Show/hide password toggle must be present on Desktop login");
        assertTrue(src.contains("¿Olvidaste tu contraseña?"),
                "Forgot password link must be present on Desktop login");
        assertTrue(src.contains("Solicitar acceso por WhatsApp"),
                "WhatsApp access request link must be present on Desktop login");
    }
}
