package com.evpnc.ocpi.emsp.modules.sessions;

import com.evpnc.ocpi.emsp.outbox.OutboxCommand;
import com.evpnc.ocpi.emsp.outbox.OutboxTopic;
import com.evpnc.ocpi.emsp.outbox.RoamingOutboxBus;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.shared.MoneyMinorUnits;
import com.evpnc.ocpi.emsp.shared.OcpiException;
import com.evpnc.ocpi.emsp.shared.OcpiStatusCode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Manages OCPI Sessions and emits {@code ev.roaming.session-updated.v1} keyed by {@code paymentId}.
 */
@Service
public class SessionService {

    private final JdbcClient jdbcClient;
    private final RoamingOutboxBus outboxBus;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public SessionService(
            JdbcClient jdbcClient,
            RoamingOutboxBus outboxBus,
            ObjectMapper objectMapper,
            Clock clock) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.outboxBus = Objects.requireNonNull(outboxBus, "outboxBus must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public SessionDto putSession(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String sessionId,
            SessionDto incoming,
            String correlationId,
            String traceparent) {
        verifyOwnership(partner, countryCode, partyId);
        if (incoming == null
                || incoming.authorizationReference() == null
                || incoming.authorizationReference().isBlank()
                || incoming.cdrToken() == null
                || incoming.cdrToken().uid() == null
                || incoming.locationId() == null
                || incoming.evseUid() == null
                || incoming.connectorId() == null
                || incoming.currency() == null
                || incoming.status() == null
                || incoming.startDateTime() == null) {
            throw OcpiException.badRequest(
                    "Session requires authorization_reference, cdr_token, location_id, evse_uid, "
                            + "connector_id, currency, status, and start_date_time");
        }

        String normCountry = countryCode.toUpperCase(Locale.ROOT);
        String normParty = partyId.toUpperCase(Locale.ROOT);
        String normCurrency = incoming.currency().toUpperCase(Locale.ROOT);
        String normStatus = incoming.status().toUpperCase(Locale.ROOT);
        String sessionUid = buildSessionUid(normCountry, normParty, sessionId);
        String paymentId = incoming.authorizationReference();
        Instant lastUpdated = incoming.lastUpdated() != null ? incoming.lastUpdated() : clock.instant();
        BigDecimal kwh = incoming.kwh() != null ? incoming.kwh() : BigDecimal.ZERO;
        BigDecimal exclVat = incoming.totalCost() != null && incoming.totalCost().exclVat() != null
                ? incoming.totalCost().exclVat()
                : BigDecimal.ZERO;
        long totalCostMinor = MoneyMinorUnits.toMinorUnits(exclVat, normCurrency);

        SessionDto canonical = new SessionDto(
                normCountry,
                normParty,
                sessionId,
                incoming.startDateTime(),
                incoming.endDateTime(),
                kwh,
                incoming.cdrToken(),
                incoming.authMethod() != null ? incoming.authMethod() : "WHITELIST",
                paymentId,
                incoming.locationId(),
                incoming.evseUid(),
                incoming.connectorId(),
                normCurrency,
                incoming.totalCost(),
                normStatus,
                lastUpdated);

        String payloadJson = objectMapper.writeValueAsString(canonical);
        upsertSessionRow(sessionUid, normCountry, normParty, sessionId, canonical, totalCostMinor, payloadJson);

        outboxBus.publish(new OutboxCommand(
                OutboxTopic.SESSION_UPDATED,
                paymentId,
                sessionUid,
                paymentId,
                traceparent,
                lastUpdated,
                null,
                Map.of(
                        "paymentId", paymentId,
                        "sessionUid", sessionUid,
                        "evseUid", canonical.evseUid(),
                        "tokenUid", canonical.cdrToken().uid(),
                        "status", normStatus,
                        "kwh", kwh,
                        "currency", normCurrency,
                        "totalCostMinor", totalCostMinor,
                        "lastUpdated", lastUpdated.toString())));

        return canonical;
    }

    @Transactional
    public SessionDto patchSession(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String sessionId,
            SessionDto patch,
            String correlationId,
            String traceparent) {
        verifyOwnership(partner, countryCode, partyId);
        SessionDto existing = getSession(partner, countryCode, partyId, sessionId);
        if (patch == null) {
            throw OcpiException.badRequest("Session patch payload is required");
        }
        SessionDto merged = new SessionDto(
                existing.countryCode(),
                existing.partyId(),
                existing.id(),
                patch.startDateTime() != null ? patch.startDateTime() : existing.startDateTime(),
                patch.endDateTime() != null ? patch.endDateTime() : existing.endDateTime(),
                patch.kwh() != null ? patch.kwh() : existing.kwh(),
                patch.cdrToken() != null ? patch.cdrToken() : existing.cdrToken(),
                patch.authMethod() != null ? patch.authMethod() : existing.authMethod(),
                patch.authorizationReference() != null
                        ? patch.authorizationReference()
                        : existing.authorizationReference(),
                patch.locationId() != null ? patch.locationId() : existing.locationId(),
                patch.evseUid() != null ? patch.evseUid() : existing.evseUid(),
                patch.connectorId() != null ? patch.connectorId() : existing.connectorId(),
                patch.currency() != null ? patch.currency() : existing.currency(),
                patch.totalCost() != null ? patch.totalCost() : existing.totalCost(),
                patch.status() != null ? patch.status() : existing.status(),
                patch.lastUpdated() != null ? patch.lastUpdated() : clock.instant());
        return putSession(partner, countryCode, partyId, sessionId, merged, correlationId, traceparent);
    }

    public SessionDto getSession(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String sessionId) {
        verifyOwnership(partner, countryCode, partyId);
        String sessionUid = buildSessionUid(
                countryCode.toUpperCase(Locale.ROOT),
                partyId.toUpperCase(Locale.ROOT),
                sessionId);
        String payloadJson = jdbcClient.sql("""
                SELECT payload_json
                FROM sessions
                WHERE session_uid = :sessionUid
                """)
                .param("sessionUid", sessionUid)
                .query(String.class)
                .optional()
                .orElseThrow(() -> OcpiException.notFound(
                        OcpiStatusCode.CLIENT_ERROR,
                        "Unknown session " + sessionId));
        return objectMapper.readValue(payloadJson, SessionDto.class);
    }

    private void upsertSessionRow(
            String sessionUid,
            String countryCode,
            String partyId,
            String sessionId,
            SessionDto dto,
            long totalCostMinor,
            String payloadJson) {
        Timestamp endTs = dto.endDateTime() != null ? Timestamp.from(dto.endDateTime()) : null;
        int updated = jdbcClient.sql("""
                UPDATE sessions
                SET authorization_reference = :authRef,
                    kwh = :kwh,
                    currency = :currency,
                    total_cost_minor = :totalCostMinor,
                    status = :status,
                    end_date_time = :endDateTime,
                    payload_json = :payloadJson,
                    last_updated = :lastUpdated
                WHERE session_uid = :sessionUid
                """)
                .param("authRef", dto.authorizationReference())
                .param("kwh", dto.kwh())
                .param("currency", dto.currency())
                .param("totalCostMinor", totalCostMinor)
                .param("status", dto.status())
                .param("endDateTime", endTs)
                .param("payloadJson", payloadJson)
                .param("lastUpdated", Timestamp.from(dto.lastUpdated()))
                .param("sessionUid", sessionUid)
                .update();

        if (updated == 0) {
            jdbcClient.sql("""
                    INSERT INTO sessions (
                        session_uid, country_code, party_id, session_id, authorization_reference,
                        location_id, evse_uid, connector_id, token_uid, kwh, currency,
                        total_cost_minor, status, start_date_time, end_date_time,
                        payload_json, last_updated
                    ) VALUES (
                        :sessionUid, :countryCode, :partyId, :sessionId, :authRef,
                        :locationId, :evseUid, :connectorId, :tokenUid, :kwh, :currency,
                        :totalCostMinor, :status, :startDateTime, :endDateTime,
                        :payloadJson, :lastUpdated
                    )
                    """)
                    .param("sessionUid", sessionUid)
                    .param("countryCode", countryCode)
                    .param("partyId", partyId)
                    .param("sessionId", sessionId)
                    .param("authRef", dto.authorizationReference())
                    .param("locationId", dto.locationId())
                    .param("evseUid", dto.evseUid())
                    .param("connectorId", dto.connectorId())
                    .param("tokenUid", dto.cdrToken().uid())
                    .param("kwh", dto.kwh())
                    .param("currency", dto.currency())
                    .param("totalCostMinor", totalCostMinor)
                    .param("status", dto.status())
                    .param("startDateTime", Timestamp.from(dto.startDateTime()))
                    .param("endDateTime", endTs)
                    .param("payloadJson", payloadJson)
                    .param("lastUpdated", Timestamp.from(dto.lastUpdated()))
                    .update();
        }
    }

    private static void verifyOwnership(PartnerContext partner, String countryCode, String partyId) {
        if (!partner.matchesParty(countryCode, partyId)) {
            throw OcpiException.forbidden("Partner may only manage sessions for its own party_id");
        }
    }

    private static String buildSessionUid(String countryCode, String partyId, String sessionId) {
        return countryCode + ":" + partyId + ":" + sessionId;
    }
}
