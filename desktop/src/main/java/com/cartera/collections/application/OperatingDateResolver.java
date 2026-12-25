package com.cartera.collections.application;

import com.cartera.infrastructure.persistence.entity.CashMovementEntity;
import com.cartera.infrastructure.persistence.entity.CollectionSessionEntity;
import com.cartera.infrastructure.persistence.entity.DailySettlementEntity;
import com.cartera.infrastructure.persistence.entity.LoanEntity;
import com.cartera.infrastructure.persistence.entity.PaymentEntity;
import com.cartera.infrastructure.persistence.entity.RouteEntity;
import com.cartera.infrastructure.persistence.entity.SystemSettingEntity;
import com.cartera.infrastructure.persistence.repository.CashMovementRepository;
import com.cartera.infrastructure.persistence.repository.CollectionSessionRepository;
import com.cartera.infrastructure.persistence.repository.DailySettlementRepository;
import com.cartera.infrastructure.persistence.repository.LoanRepository;
import com.cartera.infrastructure.persistence.repository.PaymentRepository;
import com.cartera.infrastructure.persistence.repository.RouteRepository;
import com.cartera.infrastructure.persistence.repository.SystemSettingRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Resolvedor determinista de la Jornada Operativa Activa por ruta.
 * Replica exactamente la regla de Móvil (`reconcileActiveSessionWithSettlements`):
 * - Una jornada permanece abierta hasta que se cierra su liquidación diaria.
 * - Si existe fecha operativa sincronizada (`operating_date::<routeId>`), la respeta y avanza si ya fue liquidada.
 * - Si aún no existe en nube/local, detecta pagos aplicados posteriores a la última liquidación cerrada y abre esa jornada.
 * - Si la fecha candidata ya fue liquidada, avanza día a día hasta el siguiente día no liquidado.
 */
@Service
public class OperatingDateResolver {

    public static final String KEY_OPERATING_DATE_PREFIX = "operating_date::";
    public static final String KEY_OPERATING_DATE_META_PREFIX = "operating_date_meta::";

    private final DailySettlementRepository settlementRepository;
    private final CollectionSessionRepository sessionRepository;
    private final PaymentRepository paymentRepository;
    private final LoanRepository loanRepository;
    private final RouteRepository routeRepository;
    private final SystemSettingRepository settingRepository;
    private final CashMovementRepository cashMovementRepository;

    public OperatingDateResolver(
            DailySettlementRepository settlementRepository,
            CollectionSessionRepository sessionRepository,
            PaymentRepository paymentRepository,
            LoanRepository loanRepository,
            RouteRepository routeRepository,
            SystemSettingRepository settingRepository
    ) {
        this(settlementRepository, sessionRepository, paymentRepository, loanRepository,
                routeRepository, settingRepository, null);
    }

    @Autowired
    public OperatingDateResolver(
            @Autowired(required = false) DailySettlementRepository settlementRepository,
            @Autowired(required = false) CollectionSessionRepository sessionRepository,
            @Autowired(required = false) PaymentRepository paymentRepository,
            @Autowired(required = false) LoanRepository loanRepository,
            @Autowired(required = false) RouteRepository routeRepository,
            @Autowired(required = false) SystemSettingRepository settingRepository,
            @Autowired(required = false) CashMovementRepository cashMovementRepository
    ) {
        this.settlementRepository = settlementRepository;
        this.sessionRepository = sessionRepository;
        this.paymentRepository = paymentRepository;
        this.loanRepository = loanRepository;
        this.routeRepository = routeRepository;
        this.settingRepository = settingRepository;
        this.cashMovementRepository = cashMovementRepository;
    }

    private boolean isExcludeSundaysEnabled() {
        if (settingRepository == null) return true;
        return settingRepository.findById("exclude_sundays")
                .map(s -> !"false".equalsIgnoreCase(s.getSettingValue()))
                .orElse(true);
    }

    public LocalDate resolveOperatingDate(String routeFilter) {
        return resolveOperatingDate(routeFilter, LocalDate.now());
    }

    public LocalDate resolveOperatingDate(String routeFilter, LocalDate calendarToday) {
        LocalDate today = calendarToday != null ? calendarToday : LocalDate.now();
        Map<String, Set<String>> settledByRoute = loadSettledDatesByRoute();
        Map<String, String> loanRouteMap = loadLoanRouteMap();

        boolean filterByRoute = routeFilter != null && !routeFilter.isBlank() && !"ALL".equalsIgnoreCase(routeFilter);
        if (filterByRoute) {
            return resolveForSingleRoute(TodayCollectionsService.normalizeRouteId(routeFilter), today, settledByRoute, loanRouteMap);
        }

        List<String> activeRoutes = loadActiveRouteIds();
        if (activeRoutes.isEmpty()) {
            return resolveForSingleRoute("", today, settledByRoute, loanRouteMap);
        }
        if (activeRoutes.size() == 1) {
            return resolveForSingleRoute(activeRoutes.get(0), today, settledByRoute, loanRouteMap);
        }

        LocalDate latestOpenWithPayments = null;
        List<LocalDate> resolved = new ArrayList<>();
        for (String routeId : activeRoutes) {
            LocalDate rDate = resolveForSingleRoute(routeId, today, settledByRoute, loanRouteMap);
            resolved.add(rDate);
            if (!rDate.equals(today) && hasAppliedPaymentsOnDate(routeId, rDate.toString(), loanRouteMap)) {
                if (latestOpenWithPayments == null || rDate.isAfter(latestOpenWithPayments)) {
                    latestOpenWithPayments = rDate;
                }
            }
        }
        if (latestOpenWithPayments != null) {
            return latestOpenWithPayments;
        }
        return resolved.stream().min(LocalDate::compareTo).orElse(today);
    }

    public void recordRouteOperatingDate(String routeId, LocalDate date, String updatedAtIso, boolean markDirty) {
        if (settingRepository == null || routeId == null || routeId.isBlank() || date == null) {
            return;
        }
        String cleanRoute = TodayCollectionsService.normalizeRouteId(routeId);
        String nowStr = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        String metaTs = (updatedAtIso != null && !updatedAtIso.isBlank()) ? updatedAtIso.trim() : Instant.now().toString();
        settingRepository.save(new SystemSettingEntity(KEY_OPERATING_DATE_PREFIX + cleanRoute, date.toString(), nowStr));
        settingRepository.save(new SystemSettingEntity(KEY_OPERATING_DATE_META_PREFIX + cleanRoute, metaTs, nowStr));
    }

    /**
     * Avanza la jornada operativa de la ruta tras cerrar una liquidación diaria (Spec 026):
     * - Salta domingos cuando `exclude_sundays` está activo.
     * - Salta fechas ya liquidadas.
     * - Si el día siguiente queda en el pasado (< hoy real) sin actividad pendiente, salta hasta
     *   la primera fecha con actividad sin liquidar o hasta el calendario real (paridad 1:1 con Móvil).
     */
    public LocalDate advanceAfterSettlement(String routeId, LocalDate settledDate) {
        return advanceAfterSettlement(routeId, settledDate, LocalDate.now());
    }

    public LocalDate advanceAfterSettlement(String routeId, LocalDate settledDate, LocalDate calendarToday) {
        LocalDate today = calendarToday != null ? calendarToday : LocalDate.now();
        boolean excludeSundays = isExcludeSundaysEnabled();
        if (routeId == null || routeId.isBlank() || settledDate == null) {
            LocalDate base = settledDate != null ? settledDate.plusDays(1) : today;
            return (excludeSundays && base.getDayOfWeek() == DayOfWeek.SUNDAY && !base.equals(today))
                    ? base.plusDays(1)
                    : base;
        }
        String cleanRoute = TodayCollectionsService.normalizeRouteId(routeId);
        Map<String, Set<String>> settledByRoute = loadSettledDatesByRoute();
        Map<String, String> loanRouteMap = loadLoanRouteMap();
        Set<String> settled = new HashSet<>(settledByRoute.getOrDefault(cleanRoute, Set.of()));
        settled.add(settledDate.toString());

        LocalDate next = advancePastSettledAndSundays(settledDate.plusDays(1), settled, excludeSundays);
        int catchupGuard = 0;
        while (catchupGuard < 60 && next.isBefore(today) && !hasUnsettledActivityOnDate(cleanRoute, next.toString(), loanRouteMap)) {
            LocalDate step = next.plusDays(1);
            if (!step.isBefore(today)) {
                next = settled.contains(today.toString())
                        ? advancePastSettledAndSundays(today.plusDays(1), settled, excludeSundays)
                        : today;
                break;
            }
            next = advancePastSettledAndSundays(step, settled, excludeSundays);
            catchupGuard++;
        }
        recordRouteOperatingDate(cleanRoute, next, Instant.now().toString(), true);
        return next;
    }

    public Optional<LocalDate> getPersistedOperatingDate(String routeId) {
        if (settingRepository == null || routeId == null || routeId.isBlank()) {
            return Optional.empty();
        }
        String cleanRoute = TodayCollectionsService.normalizeRouteId(routeId);
        return settingRepository.findById(KEY_OPERATING_DATE_PREFIX + cleanRoute)
                .map(SystemSettingEntity::getSettingValue)
                .flatMap(OperatingDateResolver::parseIsoDate);
    }

    private LocalDate resolveForSingleRoute(
            String routeId,
            LocalDate calendarToday,
            Map<String, Set<String>> settledByRoute,
            Map<String, String> loanRouteMap
    ) {
        Set<String> settled = routeId.isBlank()
                ? flattenAllSettled(settledByRoute)
                : settledByRoute.getOrDefault(routeId, Set.of());
        String lastSettled = settled.stream().max(String::compareTo).orElse("");
        String todayIso = calendarToday.toString();

        boolean excludeSundays = isExcludeSundaysEnabled();
        Optional<LocalDate> persisted = getPersistedOperatingDate(routeId);
        if (persisted.isPresent()) {
            LocalDate candidate = persisted.get();
            candidate = advancePastSettled(candidate, settled, excludeSundays, calendarToday);
            // Spec 026: Auto-alinear jornadas pasadas vacías (< hoy real) hacia el calendario real,
            // conservando intactas aquellas fechas pasadas que SÍ tengan movimientos sin liquidar.
            int pastGuard = 0;
            while (pastGuard < 60
                    && candidate.isBefore(calendarToday)
                    && !hasUnsettledActivityOnDate(routeId, candidate.toString(), loanRouteMap)) {
                LocalDate step = candidate.plusDays(1);
                if (!step.isBefore(calendarToday)) {
                    candidate = settled.contains(calendarToday.toString())
                            ? advancePastSettledAndSundays(calendarToday.plusDays(1), settled, excludeSundays)
                            : calendarToday;
                    break;
                }
                candidate = advancePastSettled(step, settled, excludeSundays, calendarToday);
                pastGuard++;
            }
            if (!routeId.isBlank() && !candidate.equals(persisted.get())) {
                recordRouteOperatingDate(routeId, candidate, Instant.now().toString(), true);
            }
            return candidate;
        }

        // Deducción determinista sin configuración explícita:
        // Si existen pagos aplicados posteriores a la última liquidación cerrada en una fecha abierta <= hoy,
        // esa jornada abierta sigue siendo la jornada operativa activa (exactamente igual que el celular).
        String latestUnsettledPaymentDate = findLatestUnsettledPaymentDate(routeId, lastSettled, todayIso, settled, loanRouteMap);
        if (latestUnsettledPaymentDate != null) {
            Optional<LocalDate> parsed = parseIsoDate(latestUnsettledPaymentDate);
            if (parsed.isPresent()) {
                return parsed.get();
            }
        }

        return advancePastSettled(calendarToday, settled, excludeSundays, calendarToday);
    }

    private String findLatestUnsettledPaymentDate(
            String routeId,
            String lastSettledIso,
            String calendarTodayIso,
            Set<String> settledDates,
            Map<String, String> loanRouteMap
    ) {
        if (paymentRepository == null) return null;
        String latest = null;
        for (PaymentEntity p : paymentRepository.findAll()) {
            String st = p.getStatus() == null ? "" : p.getStatus().trim().toUpperCase(Locale.ROOT);
            if (!("APLICADO".equals(st) || "REGISTRADO".equals(st) || "COMPLETED".equals(st))) {
                continue;
            }
            if (!routeId.isBlank()) {
                String pRoute = loanRouteMap.getOrDefault(p.getLoanId(), "");
                if (!routeId.equalsIgnoreCase(pRoute)) {
                    continue;
                }
            }
            String raw = p.getCreatedAt();
            if (raw == null || raw.length() < 10) continue;
            String d = raw.substring(0, 10);
            if (parseIsoDate(d).isEmpty()) continue;
            if (!lastSettledIso.isEmpty() && d.compareTo(lastSettledIso) <= 0) continue;
            if (settledDates.contains(d)) continue;
            if (d.compareTo(calendarTodayIso) > 0) continue;
            if (latest == null || d.compareTo(latest) > 0) {
                latest = d;
            }
        }
        return latest;
    }

    private boolean hasAppliedPaymentsOnDate(String routeId, String dateIso, Map<String, String> loanRouteMap) {
        if (paymentRepository == null) return false;
        for (PaymentEntity p : paymentRepository.findByCreatedAtStartingWith(dateIso)) {
            String st = p.getStatus() == null ? "" : p.getStatus().trim().toUpperCase(Locale.ROOT);
            if (!("APLICADO".equals(st) || "REGISTRADO".equals(st) || "COMPLETED".equals(st))) continue;
            if (routeId.isBlank() || routeId.equalsIgnoreCase(loanRouteMap.getOrDefault(p.getLoanId(), ""))) {
                return true;
            }
        }
        return false;
    }

    private boolean hasUnsettledActivityOnDate(String routeId, String dateIso, Map<String, String> loanRouteMap) {
        if (hasAppliedPaymentsOnDate(routeId, dateIso, loanRouteMap)) {
            return true;
        }
        if (loanRepository != null) {
            for (LoanEntity l : loanRepository.findAll()) {
                String st = l.getStatus() == null ? "" : l.getStatus().trim().toUpperCase(Locale.ROOT);
                if ("ANULADO".equals(st) || "CANCELLED".equals(st)) continue;
                String notes = l.getOperationType() == null ? "" : l.getOperationType().trim().toUpperCase(Locale.ROOT);
                if (notes.contains("MIGRA")) continue;
                if (dateIso.equals(l.getStartDate())) {
                    String lRoute = TodayCollectionsService.normalizeRouteId(l.getRouteId());
                    if (routeId.isBlank() || routeId.equalsIgnoreCase(lRoute)) {
                        return true;
                    }
                }
            }
        }
        if (cashMovementRepository != null) {
            for (CashMovementEntity cm : cashMovementRepository.findAll()) {
                String created = cm.getCreatedAt();
                if (created == null || !created.startsWith(dateIso)) continue;
                String cat = cm.getCategory() == null ? "" : cm.getCategory().trim().toUpperCase(Locale.ROOT);
                if ("ANULACION_PAGO".equals(cat) || "PAYMENT_REVERSAL".equals(cat)
                        || "ANULACION_CREDITO".equals(cat) || "LOAN_CANCELLATION".equals(cat)) {
                    continue;
                }
                String cmRoute = TodayCollectionsService.normalizeRouteId(cm.getRouteId());
                if (routeId.isBlank() || routeId.equalsIgnoreCase(cmRoute)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static LocalDate advancePastSettled(LocalDate candidate, Set<String> settled, boolean excludeSundays, LocalDate calendarToday) {
        LocalDate cur = candidate;
        int guard = 0;
        while (guard < 31 && settled.contains(cur.toString())) {
            cur = cur.plusDays(1);
            if (excludeSundays && cur.getDayOfWeek() == DayOfWeek.SUNDAY && !cur.equals(calendarToday)) {
                cur = cur.plusDays(1);
            }
            guard++;
        }
        return cur;
    }

    private static LocalDate advancePastSettledAndSundays(LocalDate candidate, Set<String> settled, boolean excludeSundays) {
        LocalDate cur = candidate;
        int guard = 0;
        while (guard < 31 && (settled.contains(cur.toString()) || (excludeSundays && cur.getDayOfWeek() == DayOfWeek.SUNDAY))) {
            cur = cur.plusDays(1);
            guard++;
        }
        return cur;
    }

    private Map<String, Set<String>> loadSettledDatesByRoute() {
        Map<String, Set<String>> result = new HashMap<>();
        if (settlementRepository == null || sessionRepository == null) {
            return result;
        }
        Map<String, CollectionSessionEntity> sessionsById = new HashMap<>();
        for (CollectionSessionEntity s : sessionRepository.findAll()) {
            if (s.getId() != null) {
                sessionsById.put(s.getId(), s);
            }
        }
        for (DailySettlementEntity ds : settlementRepository.findAll()) {
            String st = ds.getStatus() == null ? "" : ds.getStatus().trim().toUpperCase(Locale.ROOT);
            if (!("CERRADO".equals(st) || "CERRADA".equals(st) || "LIQUIDADA".equals(st) || "SETTLED".equals(st) || "CLOSED".equals(st))) {
                continue;
            }
            CollectionSessionEntity ses = ds.getSessionId() != null ? sessionsById.get(ds.getSessionId()) : null;
            if (ses == null || ses.getSessionDate() == null || ses.getSessionDate().length() < 10) {
                continue;
            }
            String route = TodayCollectionsService.normalizeRouteId(ses.getRouteId());
            String dateIso = ses.getSessionDate().substring(0, 10);
            result.computeIfAbsent(route, k -> new HashSet<>()).add(dateIso);
        }
        return result;
    }

    private static Set<String> flattenAllSettled(Map<String, Set<String>> settledByRoute) {
        Set<String> all = new HashSet<>();
        settledByRoute.values().forEach(all::addAll);
        return all;
    }

    private Map<String, String> loadLoanRouteMap() {
        Map<String, String> map = new HashMap<>();
        if (loanRepository == null) return map;
        for (LoanEntity l : loanRepository.findAll()) {
            if (l.getId() != null) {
                map.put(l.getId(), TodayCollectionsService.normalizeRouteId(l.getRouteId()));
            }
        }
        return map;
    }

    private List<String> loadActiveRouteIds() {
        if (routeRepository == null) return List.of();
        List<String> ids = new ArrayList<>();
        for (RouteEntity r : routeRepository.findAll()) {
            if (r.getActive() == null || r.getActive() == 1) {
                String clean = TodayCollectionsService.normalizeRouteId(r.getId());
                if (!clean.isBlank()) ids.add(clean);
            }
        }
        return ids;
    }

    public static Optional<LocalDate> parseIsoDate(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        String trimmed = raw.trim();
        if (trimmed.length() >= 10) {
            trimmed = trimmed.substring(0, 10);
        }
        try {
            return Optional.of(LocalDate.parse(trimmed));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }
}
