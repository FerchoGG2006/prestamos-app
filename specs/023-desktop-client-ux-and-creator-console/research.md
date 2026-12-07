# Research & Design Decisions: Spec 023

## 1. Access Gate for Creator Technical Tools
- **Decision**: Reuse `VendorLicensingDialog` (`Panel Maestro`) gated by `promptVendorAccess()` (PIN Maestro hashed via `PasswordHasher`) plus `OfficeLicensingService.isDistributorDeviceConfigured()` for button visibility.
- **Rationale**: Client PCs never contain `cloud.vendor_secret_key`, so `isDistributorDeviceConfigured()` is always `false` and the `"Panel Maestro"` button is completely invisible to clients. On remote support sessions (e.g., AnyDesk), the Creator presses `Ctrl+Shift+K` (wired on both `LoginView` and the main logged-in `Scene` in `CarteraApplication`) and unlocks `Panel Maestro` with their PIN Maestro.
- **Double-trigger guard**: In `CarteraApplication`, the main-scene `Ctrl+Shift+K` filter checks `if (loginView != null && loginView.isVisible()) return;` so `LoginView` handles it while logged out and `CarteraApplication` handles it while logged in, preventing duplicate dialogs.

## 2. Payroll Deduction Safety Inside Collapsed Accordion
- **Decision**: Wrap `payrollBox` in `TitledPane tpPayroll` (collapsed by default) that is only visible/managed when `diff < 0` on an open settlement, AND do **not** auto-select `chkPayrollDeduction` while collapsed.
- **Rationale**: Previously `payrollBox` auto-checked `chkPayrollDeduction` when visible. If an accordion is collapsed by default, auto-checking a hidden checkbox would silently apply an unintended payroll deduction when closing a settlement. Keeping it unchecked until the administrator explicitly expands the accordion and checks `"Descontar faltante de nómina"` is safer and clearer.

## 3. Keeping Existing Tests & Legacy Classes Compatible
- **Decision**: Retain `ImportMobileSyncDialog.java` intact on disk (referenced in `UiButtonReadabilityTest`) and preserve backward-compatible overloaded constructors on `VendorLicensingDialog`, `ConfigurationView`, `ReportsView`, and `AuditView`.
- **Rationale**: Minimizes blast radius, keeps all 139 existing tests compiling cleanly, and ensures only the user-visible UI boundaries change.
