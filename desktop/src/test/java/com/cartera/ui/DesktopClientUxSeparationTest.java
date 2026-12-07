package com.cartera.ui;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pruebas de regresión para Spec 023:
 * Verifica la separación estricta entre el Modo Cliente Operativo y la Consola Técnica Exclusiva del Creador,
 * así como la simplificación de Liquidación y Arqueo con acordeones cerrados por defecto.
 */
class DesktopClientUxSeparationTest {

    private static final Path UI_ROOT = Path.of("src/main/java/com/cartera/ui");

    @Test
    void todayCollectionsViewRemovesLegacyMobileSyncButton() throws Exception {
        String src = Files.readString(UI_ROOT.resolve("views/TodayCollectionsView.java"));
        assertFalse(src.contains("Sincronizar Móvil"), "Legacy 'Sincronizar Móvil' button must not appear in client collections view");
        assertFalse(src.contains("btnSyncMobile"), "btnSyncMobile field must be removed from TodayCollectionsView");
        assertTrue(src.contains("Gasto de Ruta"), "Operational expense button must remain available");
        assertTrue(src.contains("Actualizar"), "Refresh button must remain available");
    }

    @Test
    void configurationViewShowsOnlyBusinessControlsAndCalmProtectionNote() throws Exception {
        String src = Files.readString(UI_ROOT.resolve("views/ConfigurationView.java"));

        // Must retain business sections
        assertTrue(src.contains("1. Sede y Datos de la Empresa"));
        assertTrue(src.contains("2. Políticas de Crédito"));
        assertTrue(src.contains("3. Permisos Operativos de Ruta"));
        assertTrue(src.contains("Protección Automática y Soporte"));
        assertTrue(src.contains("5. Gestión de Cobradores y Credenciales de Ruta"));

        // Must NOT expose technical/cybersecurity/vendor controls to clients
        assertFalse(src.contains("Respaldo Instantáneo"), "Technical backup action must move to Creator console");
        assertFalse(src.contains("Destino 3-2-1"), "3-2-1 USB action must move to Creator console");
        assertFalse(src.contains("Respaldo Cifrado / Simulacro / Recuperar"), "Recovery dialog trigger must move to Creator console");
        assertFalse(src.contains("Exportar Copia..."), "Export backup button must move to Creator console");
        assertFalse(src.contains("Abrir Carpeta"), "Open DB folder button must move to Creator console");
        assertFalse(src.contains("Panel Comercial (Oficinas y Licencias)"), "Commercial panel button must never appear in client configuration");
        assertFalse(src.contains("Buscar actualizaciones"), "Manual update button must move to Creator console");
        assertFalse(src.contains("Seguridad Avanzada (2FA TOTP)"), "2FA/SFC card must move to Creator console");
        assertFalse(src.contains("new Button(\"Contener\")"), "Incident containment button must move to Creator console");
    }

    @Test
    void auditAndReportsViewsRemoveForensicAndKriTechnicalControls() throws Exception {
        String audit = Files.readString(UI_ROOT.resolve("views/AuditView.java"));
        assertFalse(audit.contains("Exportar Evidencia Forense"), "Forensic export button must move to Creator console");
        assertFalse(audit.contains("Verificar Paquete Forense"), "Forensic verify button must move to Creator console");
        assertTrue(audit.contains("Ver Detalle"), "Simple event detail viewer must remain available");

        String reports = Files.readString(UI_ROOT.resolve("views/ReportsView.java"));
        assertFalse(reports.contains("Postura de Ciberseguridad"), "KRI technical card must move to Creator console");
        assertFalse(reports.contains("Exportar Evidencia Forense"), "Forensic quick button must move to Creator console");
        assertFalse(reports.contains("Verificar Integridad Hash-Chain"), "Hash-Chain technical button must move to Creator console");
        assertFalse(reports.contains("Telemetría operativa"), "Technical telemetry must move to Creator console");

        // Must retain business reports & analytics
        assertTrue(reports.contains("Proyección de Flujo de Caja Esperado"));
        assertTrue(reports.contains("PAR 1+ días"));
        assertTrue(reports.contains("Análisis de Cosechas Mensuales (Vintage)"));
        assertTrue(reports.contains("Detector de Anomalías y Antifraude Operativo"));
    }

    @Test
    void creatorConsoleCentralizesAllTechnicalToolsBehindMasterPinAndDistributorGate() throws Exception {
        String vendor = Files.readString(UI_ROOT.resolve("views/VendorLicensingDialog.java"));
        assertTrue(vendor.contains("promptVendorAccess()"), "Panel Maestro must enforce PIN Maestro gate");
        assertTrue(vendor.contains("Oficinas y Licencias"), "Tab 1 must preserve commercial offices management");
        assertTrue(vendor.contains("Soporte Técnico, Respaldos y Seguridad"), "Tab 2 must host Creator technical console");
        assertTrue(vendor.contains("CreatorSupportPane"), "VendorLicensingDialog must mount CreatorSupportPane");

        String creator = Files.readString(UI_ROOT.resolve("views/CreatorSupportPane.java"));
        assertTrue(creator.contains("Respaldo Instantáneo"));
        assertTrue(creator.contains("Destino 3-2-1 (USB/Externo)"));
        assertTrue(creator.contains("Respaldo Cifrado / Simulacro / Recuperar"));
        assertTrue(creator.contains("Exportar Copia..."));
        assertTrue(creator.contains("Abrir Carpeta"));
        assertTrue(creator.contains("Buscar actualizaciones"));
        assertTrue(creator.contains("Configurar / Gestionar 2FA (TOTP)"));
        assertTrue(creator.contains("Guardar Políticas Seguridad / EA%"));
        assertTrue(creator.contains("Contener Usuario Seleccionado"));
        assertTrue(creator.contains("Verificar Integridad Hash-Chain"));
        assertTrue(creator.contains("Exportar Evidencia Forense (.zip)"));
        assertTrue(creator.contains("Verificar Paquete Forense"));

        String app = Files.readString(UI_ROOT.resolve("CarteraApplication.java"));
        assertTrue(app.contains("isDistributorDeviceConfigured()"), "Visible Panel Maestro button must remain strictly distributor-gated");
        assertTrue(app.contains("KeyCode.K") && app.contains("isControlDown()") && app.contains("isShiftDown()"),
                "Hidden Ctrl+Shift+K shortcut must allow Creator remote support in logged-in workspace");
        assertTrue(app.contains("new com.cartera.ui.views.CreatorSupportServices("),
                "CarteraApplication must wire all technical services into CreatorSupportServices");
    }

    @Test
    void settlementViewUsesCollapsedAccordionsAndCompactSecondaryTabs() throws Exception {
        String settlement = Files.readString(UI_ROOT.resolve("views/SettlementManagementView.java"));
        assertTrue(settlement.contains("tpDenomination = new TitledPane(\"Conteo de billetes y monedas (opcional)\", denominationPanel)"),
                "Denomination counter must be wrapped in a TitledPane");
        assertTrue(settlement.contains("tpDenomination.setExpanded(false)"),
                "Denomination counter must be collapsed by default");
        assertTrue(settlement.contains("tpPayroll = new TitledPane(\"Descuento a nómina por faltante (opcional)\", payrollBox)"),
                "Payroll deduction must be wrapped in a TitledPane");
        assertTrue(settlement.contains("tpPayroll.setExpanded(false)"),
                "Payroll deduction must be collapsed by default");
        assertTrue(settlement.contains("chkPayrollDeduction.isSelected() && tpPayroll != null && tpPayroll.isVisible()"),
                "Payroll deduction must only apply when explicitly selected");
        assertTrue(settlement.contains("buildSecondaryDetailsTabs()"),
                "Expenses and settlement history must be grouped into compact tabs");
    }
}
