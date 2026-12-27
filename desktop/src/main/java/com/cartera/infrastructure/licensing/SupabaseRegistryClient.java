package com.cartera.infrastructure.licensing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Cliente HTTP para Supabase con soporte de RLS estricto por token de sesión (x-kredia-session)
 * y RPCs protegidas del Panel Comercial (x-kredia-vendor-key).
 */
@Component
public class SupabaseRegistryClient {

    public record RemoteOffice(
            String id,
            String companyName,
            String activationCode,
            String licenseStatus,
            String licensePlan,
            String licenseExpiresAt,
            String ownerName,
            String supportPhone,
            String city
    ) {}

    public record CloudAuthResponse(
            boolean ok,
            String error,
            String sessionToken,
            RemoteOffice office,
            JsonNode userNode
    ) {}

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private volatile String activeSessionToken = "";
    private volatile String vendorSecretKey = "";

    public SupabaseRegistryClient() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        this.objectMapper = new ObjectMapper();
    }

    public void setActiveSessionToken(String token) {
        this.activeSessionToken = token == null ? "" : token.trim();
    }

    public String getActiveSessionToken() {
        return activeSessionToken;
    }

    public void setVendorSecretKey(String vendorKey) {
        this.vendorSecretKey = vendorKey == null ? "" : vendorKey.trim();
    }

    /**
     * Autentica al usuario directamente en servidor (RPC authenticate_kredia_user) sin exponer hashes,
     * validando contraseña y licencia activa, y recibiendo un token de sesión deslizante de 365 días.
     */
    public CloudAuthResponse authenticateUser(String supabaseUrl, String apiKey, String username, String rawPassword) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/authenticate_kredia_user";

        ObjectNode body = objectMapper.createObjectNode();
        body.put("p_username", username.trim().toLowerCase());
        body.put("p_password", rawPassword);

        HttpRequest req = baseRequest(url, apiKey, null, null)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();

        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("Error autenticando en servidor (" + resp.statusCode() + "): " + resp.body());
        }

        JsonNode root = objectMapper.readTree(resp.body());
        boolean ok = root.path("ok").asBoolean(false);
        if (!ok) {
            return new CloudAuthResponse(false, root.path("error").asText("Usuario o contraseña incorrectos."), null, null, null);
        }

        String token = root.path("session_token").asText("");
        RemoteOffice office = parseOffice(root.path("office"));
        JsonNode userNode = root.path("user");
        setActiveSessionToken(token);
        return new CloudAuthResponse(true, "", token, office, userNode);
    }

    /**
     * Renueva silenciosamente la vigencia deslizante de 365 días del token x-kredia-session activo.
     */
    public boolean refreshCloudSession(String supabaseUrl, String apiKey) {
        try {
            validateConnection(supabaseUrl, apiKey);
            if (activeSessionToken == null || activeSessionToken.isBlank()) {
                return false;
            }
            String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/refresh_kredia_session";
            HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) return false;
            JsonNode root = objectMapper.readTree(resp.body());
            return root.path("ok").asBoolean(false);
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Elimina de forma segura una ruta vacía (0 clientes y 0 créditos) en Supabase (RPC delete_empty_route).
     */
    public JsonNode deleteEmptyRoute(String supabaseUrl, String apiKey, String routeId) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        if (activeSessionToken == null || activeSessionToken.isBlank()) {
            throw new IllegalStateException("Sin sesión activa.");
        }
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/delete_empty_route";
        ObjectNode body = objectMapper.createObjectNode();
        body.put("p_route_id", routeId == null ? "" : routeId.trim());
        HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("Error eliminando ruta (" + resp.statusCode() + "): " + resp.body());
        }
        return objectMapper.readTree(resp.body());
    }

    public List<RemoteOffice> listOffices(String supabaseUrl, String apiKey) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/vendor_list_offices";

        HttpRequest req = baseRequest(url, apiKey, null, vendorSecretKey)
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("Error consultando oficinas (" + resp.statusCode() + "): " + resp.body());
        }

        JsonNode arr = objectMapper.readTree(resp.body());
        List<RemoteOffice> result = new ArrayList<>();
        if (arr.isArray()) {
            for (JsonNode n : arr) {
                result.add(parseOffice(n));
            }
        }
        return result;
    }

    public Optional<RemoteOffice> findOfficeById(String supabaseUrl, String apiKey, String officeId) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        String encoded = URLEncoder.encode(officeId.trim(), StandardCharsets.UTF_8);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/offices?id=eq." + encoded + "&limit=1";

        HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null).GET().build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("Error consultando oficina (" + resp.statusCode() + "): " + resp.body());
        }

        JsonNode arr = objectMapper.readTree(resp.body());
        if (arr.isArray() && !arr.isEmpty()) {
            return Optional.of(parseOffice(arr.get(0)));
        }
        return Optional.empty();
    }

    public Optional<JsonNode> fetchOfficeSettings(String supabaseUrl, String apiKey, String officeId) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        String encoded = URLEncoder.encode(officeId.trim(), StandardCharsets.UTF_8);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/offices?id=eq." + encoded + "&select=settings&limit=1";

        HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null).GET().build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            return Optional.empty();
        }
        JsonNode arr = objectMapper.readTree(resp.body());
        if (arr.isArray() && !arr.isEmpty()) {
            JsonNode settings = arr.get(0).path("settings");
            if (settings != null && settings.isObject()) {
                return Optional.of(settings);
            }
        }
        return Optional.empty();
    }

    public void patchOfficeSettings(String supabaseUrl, String apiKey, String officeId, ObjectNode settings) throws Exception {
        patchOfficeProfileAndSettings(supabaseUrl, apiKey, officeId, null, null, null, settings);
    }

    /**
     * Actualiza atómicamente políticas (settings JSONB) y perfil de oficina (company_name, support_phone, city)
     * en public.offices para que cualquier cambio en Desktop se refleje de inmediato en Mobile/Web.
     */
    public void patchOfficeProfileAndSettings(
            String supabaseUrl,
            String apiKey,
            String officeId,
            String companyName,
            String supportPhone,
            String city,
            ObjectNode settings
    ) throws Exception {
        if (settings == null && companyName == null && supportPhone == null && city == null) return;
        validateConnection(supabaseUrl, apiKey);
        String encoded = URLEncoder.encode(officeId.trim(), StandardCharsets.UTF_8);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/offices?id=eq." + encoded;

        ObjectNode body = objectMapper.createObjectNode();
        if (settings != null) {
            body.set("settings", settings);
        }
        if (companyName != null && !companyName.isBlank()) {
            body.put("company_name", companyName.trim());
        }
        if (supportPhone != null) {
            body.put("support_phone", supportPhone.trim());
        }
        if (city != null) {
            body.put("city", city.trim());
        }
        body.put("updated_at", java.time.Instant.now().toString());

        HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                .header("Prefer", "return=minimal")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("Error actualizando configuración de oficina (" + resp.statusCode() + "): " + resp.body());
        }
    }

    /**
     * Consulta ultrarrápida (~40 bytes) del cursor monotónico `sync_version` de la oficina
     * vía RPC `get_office_sync_version`. Permite detectar cambios remotos en ~4 segundos sin descargar tablas.
     */
    public java.util.OptionalLong fetchOfficeSyncVersion(String supabaseUrl, String apiKey) {
        try {
            if (supabaseUrl == null || supabaseUrl.isBlank() || apiKey == null || apiKey.isBlank()) {
                return java.util.OptionalLong.empty();
            }
            if (activeSessionToken == null || activeSessionToken.isBlank()) {
                return java.util.OptionalLong.empty();
            }
            String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/get_office_sync_version";
            HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                    .timeout(Duration.ofSeconds(6))
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                return java.util.OptionalLong.empty();
            }
            JsonNode root = objectMapper.readTree(resp.body());
            if (!root.path("ok").asBoolean(false)) {
                return java.util.OptionalLong.empty();
            }
            long ver = root.path("sync_version").asLong(0L);
            return ver > 0L ? java.util.OptionalLong.of(ver) : java.util.OptionalLong.empty();
        } catch (Exception ignored) {
            return java.util.OptionalLong.empty();
        }
    }

    /**
     * Descarga los IDs de clientes marcados como eliminados en public.deleted_entities para la oficina.
     */
    public Set<String> fetchDeletedCustomerIds(String supabaseUrl, String apiKey, String officeId) {
        Set<String> out = new java.util.HashSet<>();
        try {
            validateConnection(supabaseUrl, apiKey);
            String encoded = URLEncoder.encode(officeId.trim(), StandardCharsets.UTF_8);
            String url = normalizeBaseUrl(supabaseUrl)
                    + "/rest/v1/deleted_entities?office_id=eq." + encoded
                    + "&entity_type=eq.CUSTOMER&select=entity_id";
            HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) return out;
            JsonNode arr = objectMapper.readTree(resp.body());
            if (arr.isArray()) {
                for (JsonNode n : arr) {
                    String eid = n.path("entity_id").asText("").trim();
                    if (!eid.isBlank()) out.add(eid);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public List<JsonNode> fetchOfficeRows(String supabaseUrl, String apiKey, String table, String officeId) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        String encoded = URLEncoder.encode(officeId.trim(), StandardCharsets.UTF_8);
        String baseUrl = normalizeBaseUrl(supabaseUrl) + "/rest/v1/" + table + "?office_id=eq." + encoded + "&order=id.asc";

        final int pageSize = 1000;
        List<JsonNode> out = new ArrayList<>();
        int offset = 0;
        while (true) {
            int end = offset + pageSize - 1;
            HttpRequest req = baseRequest(baseUrl, apiKey, activeSessionToken, null)
                    .header("Range-Unit", "items")
                    .header("Range", offset + "-" + end)
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 416) {
                // Range not satisfiable: exact boundary reached on previous page
                break;
            }
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("Error descargando " + table + " (" + resp.statusCode() + "): " + resp.body());
            }

            JsonNode arr = objectMapper.readTree(resp.body());
            int fetched = 0;
            if (arr.isArray()) {
                for (JsonNode n : arr) {
                    out.add(n);
                    fetched++;
                }
            }
            if (fetched < pageSize) {
                break;
            }
            offset += pageSize;
        }
        return out;
    }

    public void upsertRowsBatch(String supabaseUrl, String apiKey, String table, List<ObjectNode> rows, boolean ignoreDuplicates) throws Exception {
        upsertRowsBatch(supabaseUrl, apiKey, table, rows, ignoreDuplicates, null);
    }

    public void upsertRowsBatch(String supabaseUrl, String apiKey, String table, List<ObjectNode> rows, boolean ignoreDuplicates, String onConflict) throws Exception {
        if (rows == null || rows.isEmpty()) return;
        validateConnection(supabaseUrl, apiKey);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/" + table
                + (onConflict != null && !onConflict.isBlank()
                ? "?on_conflict=" + URLEncoder.encode(onConflict.trim(), StandardCharsets.UTF_8)
                : "");
        String prefer = ignoreDuplicates
                ? "resolution=ignore-duplicates,return=minimal"
                : "resolution=merge-duplicates,return=minimal";

        int chunkSize = 100;
        for (int i = 0; i < rows.size(); i += chunkSize) {
            List<ObjectNode> chunk = rows.subList(i, Math.min(i + chunkSize, rows.size()));
            ArrayNode arr = normalizeBatchChunk(chunk);
            HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                    .header("Prefer", prefer)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(arr)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("Error sincronizando " + table + " (" + resp.statusCode() + "): " + resp.body());
            }
        }
    }

    /**
     * Propaga explícitamente el estado REVERSED de un pago por (office_id, idempotency_key)
     * cuando un upsert en lote chocó por 409 de clave de idempotencia heredada.
     */
    public void patchPaymentStatusByIdempotencyKey(
            String supabaseUrl,
            String apiKey,
            String officeId,
            String idempotencyKey,
            String status
    ) throws Exception {
        if (officeId == null || officeId.isBlank() || idempotencyKey == null || idempotencyKey.isBlank()) return;
        validateConnection(supabaseUrl, apiKey);
        String url = normalizeBaseUrl(supabaseUrl)
                + "/rest/v1/payments?office_id=eq." + URLEncoder.encode(officeId.trim(), StandardCharsets.UTF_8)
                + "&idempotency_key=eq." + URLEncoder.encode(idempotencyKey.trim(), StandardCharsets.UTF_8);
        ObjectNode body = objectMapper.createObjectNode();
        body.put("status", status);
        HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                .header("Prefer", "return=minimal")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("Error actualizando estado de pago (" + resp.statusCode() + "): " + resp.body());
        }
    }

    /**
     * PostgREST exige que todos los objetos dentro de un mismo lote JSON tengan exactamente
     * el mismo conjunto de llaves de primer nivel (de lo contrario devuelve HTTP 400 PGRST102).
     * Esta normalización garantiza llaves uniformes insertando null cuando una fila omite una llave opcional.
     */
    public ArrayNode normalizeBatchChunk(List<ObjectNode> chunk) {
        java.util.LinkedHashSet<String> allKeys = new java.util.LinkedHashSet<>();
        for (ObjectNode row : chunk) {
            if (row != null) {
                row.fieldNames().forEachRemaining(allKeys::add);
            }
        }
        ArrayNode arr = objectMapper.createArrayNode();
        for (ObjectNode row : chunk) {
            if (row == null) continue;
            ObjectNode copy = row.deepCopy();
            for (String key : allKeys) {
                if (!copy.has(key)) {
                    copy.putNull(key);
                }
            }
            arr.add(copy);
        }
        return arr;
    }

    public ObjectNode createObjectNode() {
        return objectMapper.createObjectNode();
    }

    public Optional<RemoteOffice> findByActivationCode(String supabaseUrl, String apiKey, String activationCode) throws Exception {
        return listOffices(supabaseUrl, apiKey).stream()
                .filter(o -> activationCode != null && activationCode.trim().equalsIgnoreCase(o.activationCode()))
                .findFirst();
    }

    public void upsertOffice(String supabaseUrl, String apiKey, RemoteOffice office, String recoveryPin) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/vendor_upsert_office";

        ObjectNode body = objectMapper.createObjectNode();
        body.put("p_id", office.id());
        body.put("p_company_name", office.companyName());
        body.put("p_activation_code", office.activationCode());
        body.put("p_license_status", office.licenseStatus());
        body.put("p_license_plan", office.licensePlan());
        if (office.licenseExpiresAt() != null && !office.licenseExpiresAt().isBlank()) {
            body.put("p_license_expires_at", office.licenseExpiresAt());
        } else {
            body.putNull("p_license_expires_at");
        }
        body.put("p_owner_name", office.ownerName() == null ? "" : office.ownerName());
        body.put("p_support_phone", office.supportPhone() == null ? "" : office.supportPhone());
        body.put("p_city", office.city() == null ? "" : office.city());
        body.put("p_recovery_pin", recoveryPin == null ? "" : recoveryPin);

        HttpRequest req = baseRequest(url, apiKey, null, vendorSecretKey)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();

        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("No se pudo guardar la oficina (" + resp.statusCode() + "): " + resp.body());
        }
    }

    public boolean usernameExists(String supabaseUrl, String apiKey, String username) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/vendor_username_exists";

        ObjectNode body = objectMapper.createObjectNode();
        body.put("p_username", username.trim().toLowerCase());

        HttpRequest req = baseRequest(url, apiKey, null, vendorSecretKey)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("Error verificando disponibilidad de usuario (" + resp.statusCode() + "): " + resp.body());
        }
        return objectMapper.readTree(resp.body()).asBoolean(false);
    }

    public void upsertUser(
            String supabaseUrl,
            String apiKey,
            String userId,
            String officeId,
            String fullName,
            String username,
            String passwordHash,
            String role,
            List<String> assignedRouteIds,
            String phone
    ) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/vendor_upsert_user";

        ObjectNode body = objectMapper.createObjectNode();
        body.put("p_id", userId);
        body.put("p_office_id", officeId);
        body.put("p_name", fullName);
        body.put("p_username", username.trim().toLowerCase());
        body.put("p_password_hash", passwordHash);
        body.put("p_role", role);
        ArrayNode routesArr = body.putArray("p_assigned_route_ids");
        if (assignedRouteIds != null) {
            for (String rid : assignedRouteIds) routesArr.add(rid);
        }
        body.put("p_phone", phone == null ? "" : phone);

        HttpRequest req = baseRequest(url, apiKey, null, vendorSecretKey)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("No se pudo registrar el usuario (" + resp.statusCode() + "): " + resp.body());
        }
    }

    public void upsertRoute(
            String supabaseUrl,
            String apiKey,
            String routeId,
            String officeId,
            String routeName,
            String routeCode,
            String collectorId
    ) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/vendor_upsert_route";

        ObjectNode body = objectMapper.createObjectNode();
        body.put("p_id", routeId);
        body.put("p_office_id", officeId);
        body.put("p_name", routeName);
        body.put("p_code", routeCode);
        if (collectorId != null && !collectorId.isBlank()) body.put("p_collector_id", collectorId);
        else body.putNull("p_collector_id");

        HttpRequest req = baseRequest(url, apiKey, null, vendorSecretKey)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("No se pudo registrar la ruta (" + resp.statusCode() + "): " + resp.body());
        }
    }

    public void upsertAdminUser(
            String supabaseUrl,
            String apiKey,
            String userId,
            String officeId,
            String fullName,
            String username,
            String passwordHash,
            String phone
    ) throws Exception {
        upsertUser(supabaseUrl, apiKey, userId, officeId, fullName, username, passwordHash, "ADMIN", List.of("ALL"), phone);
    }

    public void updateLicenseStatus(String supabaseUrl, String apiKey, String officeId, String newStatus) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/vendor_set_license_status";

        ObjectNode body = objectMapper.createObjectNode();
        body.put("p_office_id", officeId);
        body.put("p_status", newStatus);

        HttpRequest req = baseRequest(url, apiKey, null, vendorSecretKey)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("No se pudo actualizar la licencia (" + resp.statusCode() + "): " + resp.body());
        }
    }

    public void updateActivationCode(String supabaseUrl, String apiKey, String officeId, String newCode) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/vendor_regenerate_code";

        ObjectNode body = objectMapper.createObjectNode();
        body.put("p_office_id", officeId);
        body.put("p_new_code", newCode);

        HttpRequest req = baseRequest(url, apiKey, null, vendorSecretKey)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("No se pudo regenerar el código (" + resp.statusCode() + "): " + resp.body());
        }
    }

    /**
     * Publica de forma idempotente e inmutable un comprobante oficial en Supabase (RPC issue_official_receipt).
     * Retorna el JsonNode completo de la respuesta ({ ok, existed, receipt }).
     */
    public JsonNode issueOfficialReceipt(
            String supabaseUrl,
            String apiKey,
            String receiptType,
            String entityId,
            String companyName,
            String routeName,
            String customerName,
            String customerDocument,
            String loanNumber,
            java.math.BigDecimal amount,
            String issuedAtDisplay,
            ObjectNode payload
    ) throws Exception {
        validateConnection(supabaseUrl, apiKey);
        if (activeSessionToken == null || activeSessionToken.isBlank()) {
            throw new IllegalStateException("Sin sesión de nube activa.");
        }
        String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/issue_official_receipt";

        ObjectNode body = objectMapper.createObjectNode();
        body.put("p_receipt_type", receiptType != null ? receiptType : "PAYMENT");
        body.put("p_entity_id", entityId != null ? entityId : "");
        body.put("p_company_name", companyName != null ? companyName : "Kredia");
        body.put("p_route_name", routeName != null ? routeName : "");
        body.put("p_customer_name", customerName != null ? customerName : "Cliente");
        body.put("p_customer_document", customerDocument != null ? customerDocument : "");
        body.put("p_loan_number", loanNumber != null ? loanNumber : "");
        body.put("p_amount", amount != null ? amount.max(java.math.BigDecimal.ZERO) : java.math.BigDecimal.ZERO);
        body.put("p_issued_at_display", issuedAtDisplay != null ? issuedAtDisplay : "");
        body.set("p_payload", payload != null ? payload : objectMapper.createObjectNode());

        HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new IllegalStateException("Error publicando comprobante oficial (" + resp.statusCode() + "): " + resp.body());
        }
        return objectMapper.readTree(resp.body());
    }

    /**
     * Marca un comprobante oficial como REVERSED o CANCELLED en Supabase cuando se anula la operación.
     */
    public boolean voidOfficialReceipt(
            String supabaseUrl,
            String apiKey,
            String receiptType,
            String entityId,
            String newStatus
    ) {
        try {
            validateConnection(supabaseUrl, apiKey);
            if (activeSessionToken == null || activeSessionToken.isBlank() || entityId == null || entityId.isBlank()) {
                return false;
            }
            String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/void_official_receipt";
            ObjectNode body = objectMapper.createObjectNode();
            body.put("p_receipt_type", receiptType);
            body.put("p_entity_id", entityId);
            body.put("p_new_status", newStatus);

            HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) return false;
            JsonNode root = objectMapper.readTree(resp.body());
            return root.path("ok").asBoolean(false);
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Consulta incremental (Delta Sync) de cambios posteriores a `sinceIso` en Supabase. */
    public Optional<JsonNode> pullOfficeDelta(String supabaseUrl, String apiKey, String sinceIso) {
        try {
            validateConnection(supabaseUrl, apiKey);
            if (activeSessionToken == null || activeSessionToken.isBlank()) return Optional.empty();
            String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/pull_office_delta";
            ObjectNode body = objectMapper.createObjectNode();
            if (sinceIso != null && !sinceIso.isBlank()) {
                body.put("p_since_ts", sinceIso.trim());
            } else {
                body.putNull("p_since_ts");
            }
            HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) return Optional.empty();
            JsonNode root = objectMapper.readTree(resp.body());
            return root.path("ok").asBoolean(false) ? Optional.of(root) : Optional.empty();
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    /** Lista sesiones activas de la oficina para auditoría y revocación de dispositivos. */
    public Optional<JsonNode> listActiveSessions(String supabaseUrl, String apiKey) {
        try {
            validateConnection(supabaseUrl, apiKey);
            if (activeSessionToken == null || activeSessionToken.isBlank()) return Optional.empty();
            String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/list_kredia_sessions";
            HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) return Optional.empty();
            JsonNode root = objectMapper.readTree(resp.body());
            return root.path("ok").asBoolean(false) ? Optional.of(root) : Optional.empty();
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    /** Revoca todas las sesiones activas en la nube de un usuario específico (ej. teléfono perdido). */
    public boolean revokeUserSessions(String supabaseUrl, String apiKey, String userId) {
        try {
            validateConnection(supabaseUrl, apiKey);
            if (activeSessionToken == null || activeSessionToken.isBlank() || userId == null || userId.isBlank()) return false;
            String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/revoke_user_sessions";
            ObjectNode body = objectMapper.createObjectNode();
            body.put("p_user_id", userId.trim());
            HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) return false;
            return objectMapper.readTree(resp.body()).path("ok").asBoolean(false);
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Verifica la integridad criptográfica del Libro Mayor y Partida Doble en la nube. */
    public Optional<JsonNode> verifyCloudLedgerIntegrity(String supabaseUrl, String apiKey) {
        try {
            validateConnection(supabaseUrl, apiKey);
            if (activeSessionToken == null || activeSessionToken.isBlank()) return Optional.empty();
            String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/verify_office_ledger_integrity";
            HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) return Optional.empty();
            JsonNode root = objectMapper.readTree(resp.body());
            return root.path("ok").asBoolean(false) ? Optional.of(root) : Optional.empty();
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    /** Sube un lote de telemetría operativa sin PII hacia public.operational_telemetry. */
    public boolean pushOperationalTelemetryBatch(String supabaseUrl, String apiKey, ArrayNode rows) {
        try {
            validateConnection(supabaseUrl, apiKey);
            if (activeSessionToken == null || activeSessionToken.isBlank() || rows == null || rows.isEmpty()) return false;
            String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/operational_telemetry";
            HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                    .header("Prefer", "resolution=merge-duplicates")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(rows)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            return resp.statusCode() >= 200 && resp.statusCode() < 300;
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Spec 025: Poda en Supabase las cuotas sobrantes de un crédito sin abonos tras editarlo en Desktop.
     */
    public boolean replaceUnpaidLoanInstallments(
            String supabaseUrl,
            String apiKey,
            String loanId,
            List<String> keepInstallmentIds
    ) {
        try {
            validateConnection(supabaseUrl, apiKey);
            if (activeSessionToken == null || activeSessionToken.isBlank()
                    || loanId == null || loanId.isBlank()
                    || keepInstallmentIds == null || keepInstallmentIds.isEmpty()) {
                return false;
            }
            String url = normalizeBaseUrl(supabaseUrl) + "/rest/v1/rpc/replace_unpaid_loan_installments";
            ObjectNode body = objectMapper.createObjectNode();
            body.put("p_loan_id", loanId.trim());
            ArrayNode keepArr = body.putArray("p_keep_installment_ids");
            for (String id : keepInstallmentIds) {
                if (id != null && !id.isBlank()) {
                    keepArr.add(id.trim());
                }
            }
            HttpRequest req = baseRequest(url, apiKey, activeSessionToken, null)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) return false;
            JsonNode root = objectMapper.readTree(resp.body());
            return root.path("ok").asBoolean(false);
        } catch (Exception ignored) {
            return false;
        }
    }

    private HttpRequest.Builder baseRequest(String url, String apiKey, String sessionToken, String vendorKey) {
        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("apikey", apiKey.trim())
                .header("Authorization", "Bearer " + apiKey.trim())
                .header("Content-Type", "application/json");
        if (sessionToken != null && !sessionToken.isBlank()) {
            b.header("x-kredia-session", sessionToken.trim());
        }
        if (vendorKey != null && !vendorKey.isBlank()) {
            b.header("x-kredia-vendor-key", vendorKey.trim());
        }
        return b;
    }

    private static void validateConnection(String supabaseUrl, String apiKey) {
        if (supabaseUrl == null || supabaseUrl.isBlank() || apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("Configura primero la URL y la API Key de Supabase.");
        }
    }

    private static String normalizeBaseUrl(String url) {
        String trimmed = url.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private static RemoteOffice parseOffice(JsonNode n) {
        return new RemoteOffice(
                n.path("id").asText(""),
                n.path("company_name").asText(""),
                n.path("activation_code").asText(""),
                n.path("license_status").asText("ACTIVE"),
                n.path("license_plan").asText("LIFETIME"),
                n.path("license_expires_at").isNull() ? null : n.path("license_expires_at").asText(null),
                n.path("owner_name").asText(""),
                n.path("support_phone").asText(""),
                n.path("city").asText("")
        );
    }
}
