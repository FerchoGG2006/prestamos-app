package com.cartera.loans.application;

import com.cartera.domain.money.Money;
import com.cartera.infrastructure.persistence.entity.AuditLogEntity;
import com.cartera.infrastructure.persistence.entity.CashMovementEntity;
import com.cartera.infrastructure.persistence.entity.InstallmentEntity;
import com.cartera.infrastructure.persistence.entity.LoanEntity;
import com.cartera.infrastructure.persistence.entity.PaymentEntity;
import com.cartera.infrastructure.persistence.entity.SystemSettingEntity;
import com.cartera.infrastructure.persistence.repository.AuditLogRepository;
import com.cartera.infrastructure.persistence.repository.CashMovementRepository;
import com.cartera.infrastructure.persistence.repository.InstallmentRepository;
import com.cartera.infrastructure.persistence.repository.LoanRepository;
import com.cartera.infrastructure.persistence.repository.PaymentRepository;
import com.cartera.infrastructure.persistence.repository.RenewalRepository;
import com.cartera.infrastructure.persistence.repository.SystemSettingRepository;
import com.cartera.infrastructure.security.FinancialAccess;
import com.cartera.infrastructure.security.UserSession;
import com.cartera.loans.domain.LoanCalculator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Spec 025: Edición segura de un crédito activo SIN ABONOS (exclusivo Administrador / Supervisor).
 * Permite corregir modalidad, cuotas, tasa, capital y fecha acordada de primera cuota en el mismo contrato,
 * regenerando las cuotas, ajustando el movimiento DESEMBOLSO si cambió el capital y registrando auditoría.
 */
@Service
public class EditUnpaidLoanUseCase {

    public static final String KEY_PENDING_PRUNED_LOANS = "sync.pending_pruned_loans";

    public record EditUnpaidLoanCommand(
            String loanId,
            BigDecimal principal,
            BigDecimal interestRate,
            int installmentCount,
            String frequency,
            LocalDate firstDueDate,
            String reason
    ) {}

    public record EditUnpaidLoanResult(
            LoanEntity loan,
            List<InstallmentEntity> installments,
            BigDecimal netDisbursed,
            boolean prunedSurplusInstallments
    ) {}

    private final FinancialAccess access;
    private final CreateLoanUseCase createLoanUseCase;
    private final LoanRepository loanRepository;
    private final InstallmentRepository installmentRepository;
    private final PaymentRepository paymentRepository;
    private final RenewalRepository renewalRepository;
    private final CashMovementRepository cashMovementRepository;
    private final AuditLogRepository auditLogRepository;
    private final SystemSettingRepository settingRepository;

    public EditUnpaidLoanUseCase(
            FinancialAccess access,
            CreateLoanUseCase createLoanUseCase,
            LoanRepository loanRepository,
            InstallmentRepository installmentRepository,
            PaymentRepository paymentRepository,
            RenewalRepository renewalRepository,
            CashMovementRepository cashMovementRepository,
            AuditLogRepository auditLogRepository,
            SystemSettingRepository settingRepository
    ) {
        this.access = access;
        this.createLoanUseCase = createLoanUseCase;
        this.loanRepository = loanRepository;
        this.installmentRepository = installmentRepository;
        this.paymentRepository = paymentRepository;
        this.renewalRepository = renewalRepository;
        this.cashMovementRepository = cashMovementRepository;
        this.auditLogRepository = auditLogRepository;
        this.settingRepository = settingRepository;
    }

    @Transactional
    public EditUnpaidLoanResult execute(EditUnpaidLoanCommand cmd) {
        Objects.requireNonNull(cmd, "El comando de edición no puede ser nulo.");
        UserSession actor = access.manager();

        if (cmd.loanId() == null || cmd.loanId().isBlank()) {
            throw new IllegalArgumentException("El identificador del crédito es obligatorio.");
        }
        if (cmd.principal() == null || cmd.principal().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("El capital prestado debe ser mayor a cero.");
        }
        if (cmd.interestRate() == null || cmd.interestRate().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("La tasa de interés no puede ser negativa.");
        }

        LoanEntity loan = loanRepository.findById(cmd.loanId())
                .orElseThrow(() -> new IllegalArgumentException("Crédito no encontrado: " + cmd.loanId()));

        if (!"ACTIVO".equalsIgnoreCase(loan.getStatus()) && !"ACTIVE".equalsIgnoreCase(loan.getStatus())) {
            throw new IllegalStateException("Solo se pueden editar créditos activos sin abonos.");
        }
        if (loan.getPreviousLoanId() != null && !loan.getPreviousLoanId().isBlank()) {
            throw new IllegalStateException("Los créditos provenientes de una renovación no admiten edición directa.");
        }
        if (renewalRepository != null && renewalRepository.findByPreviousLoanId(loan.getId()).isPresent()) {
            throw new IllegalStateException("Este crédito ya fue renovado y no puede editarse.");
        }

        List<PaymentEntity> activePayments = paymentRepository.findByLoanId(loan.getId()).stream()
                .filter(p -> "APLICADO".equalsIgnoreCase(p.getStatus()) || "REGISTRADO".equalsIgnoreCase(p.getStatus()))
                .toList();
        if (!activePayments.isEmpty()) {
            throw new IllegalStateException(
                    "El crédito ya tiene " + activePayments.size() + " abono(s) aplicado(s). Usa 'Reprogramar día de pago' para cambiar solo fechas."
            );
        }

        List<InstallmentEntity> existingInstallments = installmentRepository.findByLoanIdOrderByInstallmentNumberAsc(loan.getId());
        boolean hasAnyPaidInstallment = existingInstallments.stream()
                .anyMatch(i -> i.getPaidAmount() != null && i.getPaidAmount().compareTo(BigDecimal.ZERO) > 0);
        if (hasAnyPaidInstallment) {
            throw new IllegalStateException(
                    "El crédito tiene cuotas previamente abonadas (o migradas cobradas) y no puede reescribirse. Usa 'Reprogramar día de pago'."
            );
        }

        boolean isMigration = "MIGRACION".equalsIgnoreCase(loan.getOperationType());
        if (!isMigration) {
            access.requireOpen(loan.getRouteId(), loan.getCollectorId(), LocalDate.now());
            if (loan.getCreatedAt() != null && loan.getCreatedAt().length() >= 10) {
                try {
                    access.requireOpen(loan.getRouteId(), loan.getCollectorId(), LocalDate.parse(loan.getCreatedAt().substring(0, 10)));
                } catch (IllegalStateException closedEx) {
                    throw closedEx;
                } catch (Exception ignored) {}
            }
        }

        String normalizedFreq = normalizeFrequency(cmd.frequency());
        boolean isFixedDate = CreateLoanUseCase.isFixedDateFrequency(normalizedFreq);
        int effectiveCount = isFixedDate ? 1 : cmd.installmentCount();
        if (effectiveCount <= 0) {
            throw new IllegalArgumentException("La cantidad de cuotas debe ser mayor a cero.");
        }

        LocalDate startDate = parseLocalDate(loan.getStartDate(), LocalDate.now());
        LocalDate validatedFirstDueDate = createLoanUseCase.validateAgreedFirstDueDate(cmd.firstDueDate(), startDate, false);
        if (isFixedDate && validatedFirstDueDate == null) {
            validatedFirstDueDate = parseLocalDate(loan.getEndDate(), startDate.plusDays(30));
        }

        BigDecimal cleanPrincipal = new Money(cmd.principal()).amount();
        BigDecimal ratePercent = cmd.interestRate().compareTo(BigDecimal.ONE) <= 0
                ? cmd.interestRate().multiply(BigDecimal.valueOf(100))
                : cmd.interestRate();
        BigDecimal rateDecimal = ratePercent.divide(BigDecimal.valueOf(100), 6, java.math.RoundingMode.HALF_UP);
        BigDecimal totalAgreed = new Money(cleanPrincipal.add(cleanPrincipal.multiply(rateDecimal))).amount();
        BigDecimal interestAmount = totalAgreed.subtract(cleanPrincipal);

        List<CreateLoanUseCase.InstallmentPlanItem> plan = createLoanUseCase.simulatePlan(
                totalAgreed,
                effectiveCount,
                normalizedFreq,
                startDate,
                validatedFirstDueDate
        );

        String prevSnapshot = String.format(
                "principal=%s;rate=%s;total=%s;count=%d;freq=%s;endDate=%s",
                loan.getPrincipal(), loan.getInterestRate(), loan.getTotalAgreed(),
                loan.getInstallmentCount(), loan.getFrequency(), loan.getEndDate()
        );

        BigDecimal oldPrincipal = loan.getPrincipal() != null ? loan.getPrincipal() : BigDecimal.ZERO;
        LocalDate newEndDate = plan.isEmpty() ? startDate : plan.get(plan.size() - 1).dueDate();

        loan.setPrincipal(cleanPrincipal);
        loan.setInterestRate(rateDecimal);
        loan.setInterestAmount(interestAmount);
        loan.setTotalAgreed(totalAgreed);
        loan.setInstallmentCount(effectiveCount);
        loan.setFrequency(normalizedFreq);
        loan.setEndDate(newEndDate.format(DateTimeFormatter.ISO_LOCAL_DATE));
        loanRepository.save(loan);

        Map<Integer, InstallmentEntity> existingByNum = new HashMap<>();
        for (InstallmentEntity inst : existingInstallments) {
            existingByNum.put(inst.getInstallmentNumber(), inst);
        }

        List<InstallmentEntity> surviving = new ArrayList<>(plan.size());
        Set<String> keepIds = new LinkedHashSet<>();
        for (CreateLoanUseCase.InstallmentPlanItem item : plan) {
            InstallmentEntity target = existingByNum.get(item.installmentNumber());
            if (target != null) {
                target.setDueDate(item.dueDate().format(DateTimeFormatter.ISO_LOCAL_DATE));
                target.setAmount(item.amount());
                target.setPaidAmount(BigDecimal.ZERO);
                target.setStatus("PENDIENTE");
                installmentRepository.save(target);
                surviving.add(target);
                keepIds.add(target.getId());
            } else {
                String newId = loan.getId() + "-cuota-" + item.installmentNumber();
                if (installmentRepository.findById(newId).isPresent()) {
                    newId = UUID.randomUUID().toString();
                }
                InstallmentEntity created = new InstallmentEntity(
                        newId,
                        loan.getId(),
                        item.installmentNumber(),
                        item.dueDate().format(DateTimeFormatter.ISO_LOCAL_DATE),
                        item.amount(),
                        BigDecimal.ZERO,
                        "PENDIENTE"
                );
                installmentRepository.save(created);
                surviving.add(created);
                keepIds.add(created.getId());
            }
        }

        boolean prunedSurplus = false;
        for (InstallmentEntity oldInst : existingInstallments) {
            if (!keepIds.contains(oldInst.getId())) {
                installmentRepository.delete(oldInst);
                prunedSurplus = true;
            }
        }
        installmentRepository.flush();

        if (prunedSurplus) {
            enqueuePendingPrunedLoan(loan.getId());
        }

        BigDecimal effectiveNetDisbursed = BigDecimal.ZERO;
        if (!isMigration) {
            List<CashMovementEntity> disbMovements = cashMovementRepository.findByRouteId(loan.getRouteId()).stream()
                    .filter(m -> loan.getId().equals(m.getReferenceId()))
                    .filter(m -> "EGRESO".equalsIgnoreCase(m.getMovementType()) || "SALIDA".equalsIgnoreCase(m.getMovementType()))
                    .filter(m -> "DESEMBOLSO".equalsIgnoreCase(m.getCategory())
                            || "DESEMBOLSO_CREDITO".equalsIgnoreCase(m.getCategory())
                            || "LOAN_DISBURSEMENT".equalsIgnoreCase(m.getCategory()))
                    .toList();

            boolean principalChanged = oldPrincipal.compareTo(cleanPrincipal) != 0;
            if (!principalChanged && !disbMovements.isEmpty()) {
                effectiveNetDisbursed = disbMovements.get(0).getAmount();
            } else {
                BigDecimal paperworkFee = createLoanUseCase.resolvePaperworkFee(cleanPrincipal, null);
                effectiveNetDisbursed = cleanPrincipal.subtract(paperworkFee).max(BigDecimal.ZERO);
                String desc = "Desembolso neto de crédito (editado) para cliente ID " + loan.getCustomerId()
                        + (paperworkFee.compareTo(BigDecimal.ZERO) > 0
                        ? " (Capital: $" + cleanPrincipal + " - Papelería: $" + paperworkFee + ")"
                        : " (Capital: $" + cleanPrincipal + ")");
                if (!disbMovements.isEmpty()) {
                    CashMovementEntity primary = disbMovements.get(0);
                    primary.setAmount(effectiveNetDisbursed);
                    primary.setDescription(desc);
                    cashMovementRepository.save(primary);
                } else if (effectiveNetDisbursed.compareTo(BigDecimal.ZERO) > 0) {
                    String nowStr = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
                    cashMovementRepository.save(new CashMovementEntity(
                            UUID.randomUUID().toString(),
                            loan.getRouteId(),
                            actor.userId(),
                            null,
                            "EGRESO",
                            "DESEMBOLSO",
                            effectiveNetDisbursed,
                            loan.getId(),
                            desc,
                            nowStr
                    ));
                }
            }
        }

        String cleanReason = (cmd.reason() == null || cmd.reason().trim().isEmpty())
                ? "Corrección de condiciones en crédito sin abonos"
                : cmd.reason().trim();
        String newSnapshot = String.format(
                "principal=%s;rate=%s;total=%s;count=%d;freq=%s;firstDue=%s;endDate=%s;netDisb=%s",
                loan.getPrincipal(), loan.getInterestRate(), loan.getTotalAgreed(),
                loan.getInstallmentCount(), loan.getFrequency(),
                plan.isEmpty() ? "" : plan.get(0).dueDate(), loan.getEndDate(), effectiveNetDisbursed
        );
        auditLogRepository.save(new AuditLogEntity(
                UUID.randomUUID().toString(),
                actor.userId(),
                "LOAN",
                loan.getId(),
                "EDITAR_CREDITO_SIN_ABONOS",
                prevSnapshot,
                newSnapshot,
                cleanReason,
                LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        ));

        return new EditUnpaidLoanResult(loan, surviving, effectiveNetDisbursed, prunedSurplus);
    }

    private void enqueuePendingPrunedLoan(String loanId) {
        if (settingRepository == null || loanId == null || loanId.isBlank()) return;
        Set<String> ids = new LinkedHashSet<>();
        settingRepository.findById(KEY_PENDING_PRUNED_LOANS).ifPresent(s -> {
            String raw = s.getSettingValue();
            if (raw != null && !raw.isBlank()) {
                for (String token : raw.split(",")) {
                    String t = token.trim();
                    if (!t.isBlank()) ids.add(t);
                }
            }
        });
        ids.add(loanId.trim());
        String now = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        settingRepository.save(new SystemSettingEntity(KEY_PENDING_PRUNED_LOANS, String.join(",", ids), now));
    }

    private static String normalizeFrequency(String raw) {
        if (raw == null || raw.isBlank()) return "DIARIO";
        return switch (raw.trim().toUpperCase()) {
            case "SEMANAL", "WEEKLY" -> "SEMANAL";
            case "QUINCENAL", "BIWEEKLY" -> "QUINCENAL";
            case "MENSUAL", "MONTHLY" -> "MENSUAL";
            case "FECHA_FIJA", "FECHA FIJA", "FIXED_DATE" -> "FECHA FIJA";
            default -> "DIARIO";
        };
    }

    private static LocalDate parseLocalDate(String raw, LocalDate fallback) {
        if (raw == null || raw.length() < 10) return fallback;
        try {
            return LocalDate.parse(raw.substring(0, 10));
        } catch (Exception ignored) {
            return fallback;
        }
    }
}
