package com.cartera.customers.application;

import com.cartera.infrastructure.persistence.entity.AuditLogEntity;
import com.cartera.infrastructure.persistence.entity.CustomerEntity;
import com.cartera.infrastructure.persistence.entity.InstallmentEntity;
import com.cartera.infrastructure.persistence.entity.LoanEntity;
import com.cartera.infrastructure.persistence.entity.PaymentEntity;
import com.cartera.infrastructure.persistence.entity.PaymentPromiseEntity;
import com.cartera.infrastructure.persistence.repository.AuditLogRepository;
import com.cartera.infrastructure.persistence.repository.CustomerRepository;
import com.cartera.infrastructure.persistence.repository.InstallmentRepository;
import com.cartera.infrastructure.persistence.repository.LoanRepository;
import com.cartera.infrastructure.persistence.repository.PaymentPromiseRepository;
import com.cartera.infrastructure.persistence.repository.PaymentRepository;
import com.cartera.infrastructure.security.UserSessionContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Servicio de Cumplimiento Habeas Data (Ley 1581 de 2012 y Ley 1266 de 2008 — Colombia)
 * y Gestión de Derechos ARCO (Acceso, Rectificación, Cancelación/Supresión, Oposición):
 * - Registra evidencia auditable de autorización previa, expresa e informada del titular.
 * - Exporta el expediente completo de datos personales del titular en JSON estructurado.
 * - Permite la anonimización irreversible únicamente cuando el titular NO tiene obligaciones activas
 *   ni saldo pendiente, preservando intactos el libro mayor inmutable y los comprobantes contables.
 */
@Service
public class HabeasDataArcoService {

    public static final String DEFAULT_POLICY_VERSION = "LEY-1581-v1.0";

    public record AnonymizationResult(boolean ok, String customerId, String message) {
        public static AnonymizationResult success(String id, String msg) { return new AnonymizationResult(true, id, msg); }
        public static AnonymizationResult blocked(String id, String msg) { return new AnonymizationResult(false, id, msg); }
    }

    private final CustomerRepository customerRepository;
    private final LoanRepository loanRepository;
    private final InstallmentRepository installmentRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentPromiseRepository paymentPromiseRepository;
    private final AuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public HabeasDataArcoService(
            CustomerRepository customerRepository,
            LoanRepository loanRepository,
            InstallmentRepository installmentRepository,
            PaymentRepository paymentRepository,
            PaymentPromiseRepository paymentPromiseRepository,
            AuditLogRepository auditLogRepository
    ) {
        this.customerRepository = customerRepository;
        this.loanRepository = loanRepository;
        this.installmentRepository = installmentRepository;
        this.paymentRepository = paymentRepository;
        this.paymentPromiseRepository = paymentPromiseRepository;
        this.auditLogRepository = auditLogRepository;
    }

    /** Registra la autorización previa, expresa e informada del titular conforme a la Ley 1581 de 2012. */
    @Transactional
    public CustomerEntity recordConsent(String customerId, String policyVersion, String evidence) {
        CustomerEntity customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado: " + customerId));
        String version = (policyVersion == null || policyVersion.isBlank()) ? DEFAULT_POLICY_VERSION : policyVersion.trim();
        String safeEvidence = (evidence == null || evidence.isBlank())
                ? "Autorización expresa registrada por la oficina"
                : evidence.trim();
        String nowIso = Instant.now().toString();

        customer.setHabeasDataAcceptedAt(nowIso);
        customer.setHabeasDataPolicyVersion(version);
        customer.setHabeasDataEvidence(safeEvidence);
        CustomerEntity saved = customerRepository.save(customer);

        recordAudit("HABEAS_DATA_CONSENT", customer.getId(), null,
                "Versión: " + version + " | Evidencia: " + safeEvidence,
                "Registro de autorización Ley 1581 de 2012");
        return saved;
    }

    /** Derecho de Acceso (ARCO): exporta el expediente completo de datos personales y crediticios del titular. */
    @Transactional(readOnly = true)
    public String exportCustomerArcoDossierJson(String customerId) {
        CustomerEntity customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado: " + customerId));

        List<LoanEntity> loans = loanRepository.findAll().stream()
                .filter(l -> customerId.equals(l.getCustomerId()))
                .toList();
        List<PaymentEntity> payments = paymentRepository.findAll().stream()
                .filter(p -> customerId.equals(p.getCustomerId()))
                .toList();
        List<PaymentPromiseEntity> promises = paymentPromiseRepository != null
                ? paymentPromiseRepository.findAll().stream().filter(pr -> customerId.equals(pr.getCustomerId())).toList()
                : List.of();

        ObjectNode root = objectMapper.createObjectNode();
        root.put("schema", "kredia_habeas_data_arco_v1");
        root.put("legal_basis", "Ley Estatutaria 1581 de 2012 / Ley 1266 de 2008 (Colombia)");
        root.put("exported_at", Instant.now().toString());

        ObjectNode holder = root.putObject("titular");
        holder.put("id", customer.getId());
        holder.put("full_name", safe(customer.getFullName()));
        holder.put("document_number", safe(customer.getDocumentNumber()));
        holder.put("phone", safe(customer.getPhone()));
        holder.put("alt_phone", safe(customer.getAltPhone()));
        holder.put("address", safe(customer.getAddress()));
        holder.put("neighborhood", safe(customer.getNeighborhood()));
        holder.put("city", safe(customer.getCity()));
        holder.put("occupation", safe(customer.getOccupation()));
        holder.put("business_name", safe(customer.getBusinessName()));
        holder.put("status", safe(customer.getStatus()));
        holder.put("is_anonymized", customer.isAnonymized());
        holder.put("habeas_data_accepted_at", safe(customer.getHabeasDataAcceptedAt()));
        holder.put("habeas_data_policy_version", safe(customer.getHabeasDataPolicyVersion()));
        holder.put("habeas_data_evidence", safe(customer.getHabeasDataEvidence()));

        ArrayNode loansArr = root.putArray("creditos");
        for (LoanEntity l : loans) {
            ObjectNode ln = loansArr.addObject();
            ln.put("id", l.getId());
            ln.put("loan_number", safe(l.getLoanNumber()));
            ln.put("principal", l.getPrincipal() != null ? l.getPrincipal().toPlainString() : "0");
            ln.put("total_agreed", l.getTotalAgreed() != null ? l.getTotalAgreed().toPlainString() : "0");
            ln.put("status", safe(l.getStatus()));
            ln.put("start_date", safe(l.getStartDate()));
        }

        ArrayNode payArr = root.putArray("pagos");
        for (PaymentEntity p : payments) {
            ObjectNode pn = payArr.addObject();
            pn.put("id", p.getId());
            pn.put("loan_id", p.getLoanId());
            pn.put("amount", p.getAmount() != null ? p.getAmount().toPlainString() : "0");
            pn.put("method", safe(p.getMethod()));
            pn.put("status", safe(p.getStatus()));
            pn.put("created_at", safe(p.getCreatedAt()));
        }

        root.put("promesas_count", promises.size());

        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception ex) {
            throw new IllegalStateException("Error serializando expediente ARCO", ex);
        }
    }

    /**
     * Derecho de Supresión / Anonimización (ARCO):
     * - Bloquea si el cliente tiene algún crédito ACTIVO o saldo pendiente > 0.
     * - Reemplaza irreversiblemente todos los campos PII identificables sin tocar el libro mayor inmutable.
     */
    @Transactional
    public AnonymizationResult anonymizeCustomer(String customerId, String reason) {
        CustomerEntity customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado: " + customerId));

        if (customer.isAnonymized()) {
            return AnonymizationResult.success(customerId, "El cliente ya se encontraba anonimizado.");
        }

        List<LoanEntity> loans = loanRepository.findAll().stream()
                .filter(l -> customerId.equals(l.getCustomerId()))
                .toList();

        boolean hasActiveLoan = loans.stream().anyMatch(l -> "ACTIVE".equalsIgnoreCase(l.getStatus()) || "ACTIVO".equalsIgnoreCase(l.getStatus()));
        Set<String> loanIds = loans.stream().map(LoanEntity::getId).collect(Collectors.toSet());

        BigDecimal pendingBalance = BigDecimal.ZERO;
        if (!loanIds.isEmpty() && installmentRepository != null) {
            for (InstallmentEntity inst : installmentRepository.findAll()) {
                if (!loanIds.contains(inst.getLoanId())) continue;
                String loanStatus = loans.stream()
                        .filter(l -> l.getId().equals(inst.getLoanId()))
                        .map(LoanEntity::getStatus)
                        .findFirst().orElse("");
                if ("CANCELLED".equalsIgnoreCase(loanStatus) || "ANULADO".equalsIgnoreCase(loanStatus)
                        || "PAID".equalsIgnoreCase(loanStatus) || "PAGADO".equalsIgnoreCase(loanStatus)
                        || "RENEWED".equalsIgnoreCase(loanStatus) || "RENOVADO".equalsIgnoreCase(loanStatus)) {
                    continue;
                }
                BigDecimal expected = inst.getAmount() != null ? inst.getAmount() : BigDecimal.ZERO;
                BigDecimal paid = inst.getPaidAmount() != null ? inst.getPaidAmount() : BigDecimal.ZERO;
                BigDecimal rem = expected.subtract(paid);
                if (rem.signum() > 0) {
                    pendingBalance = pendingBalance.add(rem);
                }
            }
        }

        if (hasActiveLoan || pendingBalance.signum() > 0) {
            return AnonymizationResult.blocked(
                    customerId,
                    "No se puede anonimizar: el titular conserva obligación activa o saldo pendiente ($"
                            + pendingBalance.toPlainString() + ")."
            );
        }

        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        String nowIso = Instant.now().toString();
        String previousSummary = "Cliente anonimizado bajo solicitud ARCO";

        customer.setFullName("TITULAR ANONIMIZADO #" + token);
        customer.setDocumentNumber("ANON-" + token);
        customer.setPhone("0000000000");
        customer.setAltPhone(null);
        customer.setAddress("ANONIMIZADO");
        customer.setNeighborhood("ANONIMIZADO");
        customer.setCity("ANONIMIZADO");
        customer.setOccupation("ANONIMIZADO");
        customer.setBusinessName(null);
        customer.setNotes("Datos personales suprimidos conforme a Ley 1581 de 2012 (ARCO) el " + nowIso);
        customer.setStatus("INACTIVE");
        customer.setAnonymized(true);
        customer.setAnonymizedAt(nowIso);
        customerRepository.save(customer);

        recordAudit("ARCO_ANONYMIZATION", customerId, previousSummary,
                "ANON-" + token,
                (reason == null || reason.isBlank()) ? "Solicitud de supresión Ley 1581 de 2012" : reason.trim());

        return AnonymizationResult.success(customerId, "Datos personales anonimizados irreversiblemente preservando el libro mayor contable.");
    }

    private void recordAudit(String action, String entityId, String prev, String next, String reason) {
        if (auditLogRepository == null) return;
        String actorId = UserSessionContext.getSession().map(s -> s.userId()).orElse(null);
        auditLogRepository.save(new AuditLogEntity(
                UUID.randomUUID().toString(),
                actorId,
                "CUSTOMER",
                entityId,
                action,
                prev,
                next,
                reason,
                LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        ));
    }

    private static String safe(String v) {
        return v == null ? "" : v;
    }
}
