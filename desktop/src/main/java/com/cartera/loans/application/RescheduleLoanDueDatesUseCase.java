package com.cartera.loans.application;

import com.cartera.infrastructure.persistence.entity.AuditLogEntity;
import com.cartera.infrastructure.persistence.entity.InstallmentEntity;
import com.cartera.infrastructure.persistence.entity.LoanEntity;
import com.cartera.infrastructure.persistence.repository.AuditLogRepository;
import com.cartera.infrastructure.persistence.repository.InstallmentRepository;
import com.cartera.infrastructure.persistence.repository.LoanRepository;
import com.cartera.infrastructure.security.FinancialAccess;
import com.cartera.infrastructure.security.UserSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Spec 025: Reprogramación de fechas de cuotas pendientes (exclusivo Administrador / Supervisor).
 * Actualiza únicamente `due_date` de las cuotas con saldo pendiente (`pendingAmount > 0`) y `loan.end_date`,
 * sin tocar cuotas ya pagadas, montos de cuota ni movimientos de caja.
 */
@Service
public class RescheduleLoanDueDatesUseCase {

    public record RescheduleCommand(
            String loanId,
            LocalDate nextDueDate,
            String reason
    ) {}

    public record RescheduleResult(
            LoanEntity loan,
            List<InstallmentEntity> installments,
            int updatedCount
    ) {}

    private final FinancialAccess access;
    private final CreateLoanUseCase createLoanUseCase;
    private final LoanRepository loanRepository;
    private final InstallmentRepository installmentRepository;
    private final AuditLogRepository auditLogRepository;

    public RescheduleLoanDueDatesUseCase(
            FinancialAccess access,
            CreateLoanUseCase createLoanUseCase,
            LoanRepository loanRepository,
            InstallmentRepository installmentRepository,
            AuditLogRepository auditLogRepository
    ) {
        this.access = access;
        this.createLoanUseCase = createLoanUseCase;
        this.loanRepository = loanRepository;
        this.installmentRepository = installmentRepository;
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional
    public RescheduleResult execute(RescheduleCommand cmd) {
        Objects.requireNonNull(cmd, "El comando de reprogramación no puede ser nulo.");
        UserSession actor = access.manager();

        if (cmd.loanId() == null || cmd.loanId().isBlank()) {
            throw new IllegalArgumentException("El identificador del crédito es obligatorio.");
        }
        if (cmd.nextDueDate() == null) {
            throw new IllegalArgumentException("Debe seleccionar una nueva fecha válida para la próxima cuota pendiente.");
        }

        LoanEntity loan = loanRepository.findById(cmd.loanId())
                .orElseThrow(() -> new IllegalArgumentException("Crédito no encontrado: " + cmd.loanId()));

        if (!"ACTIVO".equalsIgnoreCase(loan.getStatus()) && !"ACTIVE".equalsIgnoreCase(loan.getStatus())) {
            throw new IllegalStateException("Solo se pueden reprogramar fechas en créditos activos.");
        }

        List<InstallmentEntity> installments = installmentRepository.findByLoanIdOrderByInstallmentNumberAsc(loan.getId());
        List<InstallmentEntity> pendingList = installments.stream()
                .filter(i -> i.getPendingAmount().compareTo(BigDecimal.ZERO) > 0
                        && !"PAGADA".equalsIgnoreCase(i.getStatus())
                        && !"ANULADA".equalsIgnoreCase(i.getStatus()))
                .toList();

        if (pendingList.isEmpty()) {
            throw new IllegalStateException("Este crédito no tiene cuotas pendientes por reprogramar.");
        }

        boolean excludeSundays = createLoanUseCase.isExcludeSundaysEnabled();
        String freq = loan.getFrequency() != null ? loan.getFrequency().trim().toUpperCase() : "DIARIO";
        boolean isFixed = CreateLoanUseCase.isFixedDateFrequency(freq);
        boolean isMonthly = "MENSUAL".equals(freq) || "MONTHLY".equals(freq);

        LocalDate anchor = cmd.nextDueDate();
        if (!isFixed && excludeSundays && anchor.getDayOfWeek() == DayOfWeek.SUNDAY) {
            anchor = anchor.plusDays(1);
        }
        final LocalDate effectiveAnchor = anchor;

        String oldNextDue = pendingList.get(0).getDueDate();
        String oldEndDate = loan.getEndDate();

        LocalDate cursor = effectiveAnchor;
        int idx = 0;
        for (InstallmentEntity inst : pendingList) {
            if (idx > 0) {
                if (isFixed) {
                    cursor = effectiveAnchor;
                } else if (isMonthly) {
                    LocalDate m = effectiveAnchor.plusMonths(idx);
                    cursor = (excludeSundays && m.getDayOfWeek() == DayOfWeek.SUNDAY) ? m.plusDays(1) : m;
                } else {
                    cursor = CreateLoanUseCase.stepDate(cursor, freq, 1, excludeSundays);
                }
            }
            inst.setDueDate(cursor.format(DateTimeFormatter.ISO_LOCAL_DATE));
            installmentRepository.save(inst);
            idx++;
        }

        LocalDate maxDue = installments.stream()
                .map(i -> {
                    try {
                        return LocalDate.parse(i.getDueDate().substring(0, 10));
                    } catch (Exception ignored) {
                        return effectiveAnchor;
                    }
                })
                .max(LocalDate::compareTo)
                .orElse(effectiveAnchor);
        loan.setEndDate(maxDue.format(DateTimeFormatter.ISO_LOCAL_DATE));
        loanRepository.save(loan);

        String cleanReason = (cmd.reason() == null || cmd.reason().trim().isEmpty())
                ? "Reprogramación de fecha de cobro acordada con el cliente"
                : cmd.reason().trim();
        auditLogRepository.save(new AuditLogEntity(
                UUID.randomUUID().toString(),
                actor.userId(),
                "LOAN",
                loan.getId(),
                "REPROGRAMAR_FECHAS_CUOTAS",
                "nextDue=" + oldNextDue + ";endDate=" + oldEndDate,
                "nextDue=" + anchor + ";endDate=" + loan.getEndDate() + ";updated=" + pendingList.size(),
                cleanReason,
                LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        ));

        return new RescheduleResult(loan, installments, pendingList.size());
    }
}
