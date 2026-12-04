package com.cartera.ui.views;

import com.cartera.infrastructure.backup.BackupEncryptionUtil;
import com.cartera.infrastructure.backup.OfficeRecoveryService;
import com.cartera.ui.util.UiLabels;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;

import java.awt.Desktop;
import java.io.File;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Optional;

public final class RecoveryDialog extends Stage {

    public RecoveryDialog(Stage owner, OfficeRecoveryService service) {
        initOwner(owner);
        initModality(Modality.WINDOW_MODAL);
        setTitle("Respaldo Cifrado, Simulacro y Recuperación de Oficina");

        Label header = new Label("Respaldo Completo, Cifrado 3-2-1 y Recuperación Segura");
        header.setStyle("-fx-text-fill: #0f172a; -fx-font-size: 16px; -fx-font-weight: bold;");

        Label result = new Label(
                "La oficina actual permanece abierta y sin cambios. Usa respaldo cifrado (.kredia-backup) para USB o nube (Ley 1581), y ejecuta simulacros periódicos sin alterar tus datos."
        );
        result.setWrapText(true);
        result.setStyle("-fx-text-fill: #334155; -fx-font-size: 12px;");

        ProgressBar progress = new ProgressBar(ProgressBar.INDETERMINATE_PROGRESS);
        progress.setMaxWidth(Double.MAX_VALUE);
        progress.setVisible(false);
        progress.setManaged(false);

        VBox commandBox = new VBox(6);
        commandBox.setVisible(false);
        commandBox.setManaged(false);
        commandBox.setStyle("-fx-background-color: #f8fafc; -fx-border-color: #cbd5e1; -fx-border-radius: 8; -fx-background-radius: 8; -fx-padding: 10;");
        Label lblCmdTitle = new Label("Comando para abrir la oficina recuperada:");
        lblCmdTitle.setStyle("-fx-text-fill: #475569; -fx-font-size: 11px; -fx-font-weight: bold;");
        TextField txtCommand = new TextField();
        txtCommand.setEditable(false);
        txtCommand.setStyle("-fx-font-family: 'Consolas', monospace; -fx-font-size: 11px;");
        HBox.setHgrow(txtCommand, Priority.ALWAYS);

        final Path[] lastRecoveredDir = { null };
        Button btnCopyCmd = new Button("Copiar Comando");
        btnCopyCmd.getStyleClass().add("btn-primary");
        btnCopyCmd.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(txtCommand.getText());
            Clipboard.getSystemClipboard().setContent(content);
            result.setText("Comando copiado al portapapeles.");
            result.setStyle("-fx-text-fill: #059669; -fx-font-size: 12px; -fx-font-weight: bold;");
        });

        Button btnOpenRecovered = new Button("Abrir Carpeta");
        btnOpenRecovered.getStyleClass().add("btn-secondary");
        btnOpenRecovered.setOnAction(e -> {
            try {
                if (lastRecoveredDir[0] != null && Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().open(lastRecoveredDir[0].toFile());
                }
            } catch (Exception ex) {
                result.setText("No se pudo abrir la carpeta: " + ex.getMessage());
                result.setStyle("-fx-text-fill: #dc2626; -fx-font-size: 12px;");
            }
        });

        HBox cmdRow = new HBox(8, txtCommand, btnCopyCmd, btnOpenRecovered);
        cmdRow.setAlignment(Pos.CENTER_LEFT);
        commandBox.getChildren().addAll(lblCmdTitle, cmdRow);

        Button exportEncrypted = new Button("Exportar Cifrado (.kredia-backup)");
        exportEncrypted.getStyleClass().add("btn-primary");

        Button exportPlain = new Button("Exportar ZIP (.zip)");
        exportPlain.getStyleClass().add("btn-secondary");

        Button drill = new Button("Simulacro de Restauración");
        drill.getStyleClass().add("btn-success");

        Button restore = new Button("Recuperar en Carpeta Nueva");
        restore.getStyleClass().add("btn-secondary");

        Button close = new Button("Cerrar");
        close.getStyleClass().add("btn-secondary");
        close.setOnAction(e -> close());

        Runnable disableAll = () -> {
            exportEncrypted.setDisable(true);
            exportPlain.setDisable(true);
            drill.setDisable(true);
            restore.setDisable(true);
            progress.setVisible(true);
            progress.setManaged(true);
        };
        Runnable enableAll = () -> {
            exportEncrypted.setDisable(false);
            exportPlain.setDisable(false);
            drill.setDisable(false);
            restore.setDisable(false);
            progress.setVisible(false);
            progress.setManaged(false);
        };

        exportEncrypted.setOnAction(e -> {
            Optional<char[]> passOpt = promptNewPassphrase();
            if (passOpt.isEmpty()) return;
            char[] passphrase = passOpt.get();

            FileChooser chooser = new FileChooser();
            chooser.setTitle("Exportar Paquete Cifrado de Oficina (.kredia-backup)");
            chooser.setInitialFileName("Oficina-" + LocalDate.now() + BackupEncryptionUtil.ENCRYPTED_EXTENSION);
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(
                    "Respaldo Cifrado Kredia (*" + BackupEncryptionUtil.ENCRYPTED_EXTENSION + ")",
                    "*" + BackupEncryptionUtil.ENCRYPTED_EXTENSION
            ));
            File chosen = chooser.showSaveDialog(this);
            if (chosen == null) {
                Arrays.fill(passphrase, '\0');
                return;
            }
            Path targetPath = chosen.getName().toLowerCase().endsWith(BackupEncryptionUtil.ENCRYPTED_EXTENSION)
                    ? chosen.toPath()
                    : chosen.toPath().resolveSibling(chosen.getName() + BackupEncryptionUtil.ENCRYPTED_EXTENSION);

            disableAll.run();
            commandBox.setVisible(false);
            commandBox.setManaged(false);
            result.setText("Empaquetando y cifrando base de datos y adjuntos con AES-256-GCM...");
            result.setStyle("-fx-text-fill: #2563eb; -fx-font-size: 12px;");

            Thread t = new Thread(() -> {
                try {
                    Path saved = service.exportEncryptedOffice(targetPath, passphrase);
                    Platform.runLater(() -> {
                        enableAll.run();
                        result.setText("Respaldo CIFRADO (AES-256-GCM) exportado con éxito en:\n" + saved
                                + "\nGuarde la contraseña en un lugar seguro separado de la USB.");
                        result.setStyle("-fx-text-fill: #059669; -fx-font-size: 12px; -fx-font-weight: bold;");
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        enableAll.run();
                        result.setText("Error al exportar respaldo cifrado: " + ex.getMessage());
                        result.setStyle("-fx-text-fill: #dc2626; -fx-font-size: 12px;");
                    });
                } finally {
                    Arrays.fill(passphrase, '\0');
                }
            }, "cartera-office-export-encrypted");
            t.setDaemon(true);
            t.start();
        });

        exportPlain.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Exportar Paquete Completo de Oficina (.zip)");
            chooser.setInitialFileName("Oficina-" + LocalDate.now() + ".zip");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Paquete de oficina (*.zip)", "*.zip"));
            File chosen = chooser.showSaveDialog(this);
            if (chosen == null) return;
            Path targetPath = chosen.getName().toLowerCase().endsWith(".zip")
                    ? chosen.toPath()
                    : chosen.toPath().resolveSibling(chosen.getName() + ".zip");

            disableAll.run();
            commandBox.setVisible(false);
            commandBox.setManaged(false);
            result.setText("Empaquetando base de datos y adjuntos verificados...");
            result.setStyle("-fx-text-fill: #2563eb; -fx-font-size: 12px;");

            Thread t = new Thread(() -> {
                try {
                    Path saved = service.exportOffice(targetPath);
                    Platform.runLater(() -> {
                        enableAll.run();
                        result.setText("Paquete verificado exportado con éxito en:\n" + saved);
                        result.setStyle("-fx-text-fill: #059669; -fx-font-size: 12px; -fx-font-weight: bold;");
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        enableAll.run();
                        result.setText("Error al exportar: " + ex.getMessage());
                        result.setStyle("-fx-text-fill: #dc2626; -fx-font-size: 12px;");
                    });
                }
            }, "cartera-office-export");
            t.setDaemon(true);
            t.start();
        });

        drill.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Seleccionar Respaldo para Simulacro de Restauración");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(
                    "Respaldos Kredia (*.kredia-backup, *.zip, *.db)",
                    "*.kredia-backup", "*.zip", "*.db"
            ));
            File source = chooser.showOpenDialog(this);
            if (source == null) return;

            char[] passphrase = null;
            if (BackupEncryptionUtil.isEncryptedBackup(source.toPath())) {
                Optional<char[]> passOpt = promptExistingPassphrase(source.getName());
                if (passOpt.isEmpty()) return;
                passphrase = passOpt.get();
            }
            final char[] finalPass = passphrase;

            disableAll.run();
            commandBox.setVisible(false);
            commandBox.setManaged(false);
            result.setText("Ejecutando simulacro de verificación de integridad sin alterar la oficina activa...");
            result.setStyle("-fx-text-fill: #2563eb; -fx-font-size: 12px;");

            Thread t = new Thread(() -> {
                try {
                    var dr = service.runRecoveryDrill(source.toPath(), finalPass);
                    Platform.runLater(() -> {
                        enableAll.run();
                        result.setText(dr.summary() + "\nSHA-256: " + dr.sha256());
                        result.setStyle("-fx-text-fill: #047857; -fx-font-size: 12px; -fx-font-weight: bold;");
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        enableAll.run();
                        result.setText("Simulacro FALLIDO: " + ex.getMessage());
                        result.setStyle("-fx-text-fill: #dc2626; -fx-font-size: 12px; -fx-font-weight: bold;");
                    });
                } finally {
                    if (finalPass != null) Arrays.fill(finalPass, '\0');
                }
            }, "cartera-recovery-drill");
            t.setDaemon(true);
            t.start();
        });

        restore.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Seleccionar Respaldo (.kredia-backup, .zip o .db)");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(
                    "Respaldo de oficina (*.kredia-backup, *.zip, *.db)",
                    "*.kredia-backup", "*.zip", "*.db"
            ));
            File source = chooser.showOpenDialog(this);
            if (source == null) return;

            char[] passphrase = null;
            if (BackupEncryptionUtil.isEncryptedBackup(source.toPath())) {
                Optional<char[]> passOpt = promptExistingPassphrase(source.getName());
                if (passOpt.isEmpty()) return;
                passphrase = passOpt.get();
            }
            final char[] finalPass = passphrase;

            DirectoryChooser directory = new DirectoryChooser();
            directory.setTitle("Carpeta donde crear la oficina recuperada");
            File parent = directory.showDialog(this);
            if (parent == null) {
                if (finalPass != null) Arrays.fill(finalPass, '\0');
                return;
            }

            TextInputDialog reason = new TextInputDialog();
            reason.initOwner(this);
            reason.setTitle("Motivo de recuperación");
            reason.setHeaderText("Motivo de recuperación. No reemplaza la oficina actual.");
            Optional<String> reasonOpt = reason.showAndWait();
            if (reasonOpt.isEmpty()) {
                if (finalPass != null) Arrays.fill(finalPass, '\0');
                return;
            }
            String reasonVal = reasonOpt.get();

            disableAll.run();
            commandBox.setVisible(false);
            commandBox.setManaged(false);
            result.setText("Verificando integridad SQLite y preparando oficina recuperada...");
            result.setStyle("-fx-text-fill: #2563eb; -fx-font-size: 12px;");

            Thread t = new Thread(() -> {
                try {
                    Path target = service.recover(source.toPath(), parent.toPath(), reasonVal, finalPass);
                    String warning = service.getLastRecoveryWarning();
                    Platform.runLater(() -> {
                        enableAll.run();
                        lastRecoveredDir[0] = target;
                        txtCommand.setText("SistemaCartera.exe --office-dir=\"" + target + "\"");
                        commandBox.setVisible(true);
                        commandBox.setManaged(true);
                        String msg = "Oficina recuperada y verificada en: " + target
                                + "\n(Modo seguro activado: no enviará datos históricos a la nube).";
                        if (warning != null && !warning.isBlank()) {
                            msg += "\n" + warning;
                        }
                        result.setText(msg);
                        result.setStyle("-fx-text-fill: #059669; -fx-font-size: 12px; -fx-font-weight: bold;");
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        enableAll.run();
                        result.setText("No se pudo recuperar: " + ex.getMessage());
                        result.setStyle("-fx-text-fill: #dc2626; -fx-font-size: 12px;");
                    });
                } finally {
                    if (finalPass != null) Arrays.fill(finalPass, '\0');
                }
            }, "cartera-office-recovery");
            t.setDaemon(true);
            t.start();
        });

        FlowPane actionBtns = UiLabels.actionFlow(10, 8, exportEncrypted, drill, restore, exportPlain);

        HBox bottomRow = new HBox(close);
        bottomRow.setAlignment(Pos.CENTER_RIGHT);

        VBox root = new VBox(14, header, result, progress, actionBtns, commandBox, bottomRow);
        root.setPadding(new Insets(22));
        root.setStyle("-fx-background-color: #ffffff;");
        root.setPrefWidth(720);
        UiLabels.ensureReadableButtons(root);

        Scene scene = new Scene(root);
        var css = getClass().getResource("/ui/theme.css");
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        setScene(scene);
    }

    private Optional<char[]> promptNewPassphrase() {
        Dialog<char[]> dialog = new Dialog<>();
        dialog.initOwner(this);
        dialog.setTitle("Contraseña del Respaldo Cifrado");
        dialog.setHeaderText("Defina una contraseña de al menos 8 caracteres para cifrar el respaldo (.kredia-backup).");

        ButtonType btnOk = new ButtonType("Cifrar y Exportar", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(btnOk, ButtonType.CANCEL);

        PasswordField pf1 = new PasswordField();
        pf1.setPromptText("Contraseña (mínimo 8 caracteres)");
        PasswordField pf2 = new PasswordField();
        pf2.setPromptText("Confirmar contraseña");
        Label err = new Label();
        err.setStyle("-fx-text-fill: #dc2626; -fx-font-size: 11px;");

        VBox box = new VBox(8, new Label("Contraseña:"), pf1, new Label("Confirmar:"), pf2, err);
        box.setPadding(new Insets(10));
        dialog.getDialogPane().setContent(box);

        Button okNode = (Button) dialog.getDialogPane().lookupButton(btnOk);
        okNode.addEventFilter(javafx.event.ActionEvent.ACTION, ev -> {
            String p1 = pf1.getText() == null ? "" : pf1.getText();
            String p2 = pf2.getText() == null ? "" : pf2.getText();
            if (p1.length() < BackupEncryptionUtil.MIN_PASSPHRASE_LENGTH) {
                err.setText("La contraseña debe tener al menos " + BackupEncryptionUtil.MIN_PASSPHRASE_LENGTH + " caracteres.");
                ev.consume();
            } else if (!p1.equals(p2)) {
                err.setText("Las contraseñas no coinciden.");
                ev.consume();
            }
        });

        dialog.setResultConverter(btn -> btn == btnOk ? pf1.getText().toCharArray() : null);
        return dialog.showAndWait();
    }

    private Optional<char[]> promptExistingPassphrase(String fileName) {
        Dialog<char[]> dialog = new Dialog<>();
        dialog.initOwner(this);
        dialog.setTitle("Respaldo Cifrado");
        dialog.setHeaderText("Ingrese la contraseña para descifrar \"" + fileName + "\":");

        ButtonType btnOk = new ButtonType("Continuar", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(btnOk, ButtonType.CANCEL);

        PasswordField pf = new PasswordField();
        pf.setPromptText("Contraseña del respaldo");
        VBox box = new VBox(8, new Label("Contraseña:"), pf);
        box.setPadding(new Insets(10));
        dialog.getDialogPane().setContent(box);
        dialog.setResultConverter(btn -> btn == btnOk && pf.getText() != null && !pf.getText().isEmpty()
                ? pf.getText().toCharArray()
                : null);
        return dialog.showAndWait();
    }
}
