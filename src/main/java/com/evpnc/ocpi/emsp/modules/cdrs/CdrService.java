package com.evpnc.ocpi.emsp.modules.cdrs;

import com.evpnc.ocpi.emsp.modules.sessions.SessionDto;
import com.evpnc.ocpi.emsp.outbox.OutboxCommand;
import com.evpnc.ocpi.emsp.outbox.OutboxTopic;
import com.evpnc.ocpi.emsp.outbox.RoamingOutboxBus;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.shared.MoneyMinorUnits;
import com.evpnc.ocpi.emsp.shared.OcpiException;
import com.evpnc.ocpi.emsp.shared.OcpiStatusCode;
import java.math.BigDecimal;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Idempotently ingests OCPI CDRs keyed by {@code (country_code, party_id, cdr_id)} and emits
 * {@code ev.roaming.cdr-received.v1} keyed by {@code paymentId} ({@code authorization_reference}).
 */
@Service
public class CdrService {

    private final JdbcClient jdbcClient;
    private final RoamingOutboxBus outboxBus;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public CdrService(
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
    public IngestResult ingestCdr(
            PartnerContext partner,
            CdrDto incoming,
            String correlationId,
            String traceparent) {
        if (incoming == null
                || incoming.id() == null || incoming.id().isBlank()
                || incoming.authorizationReference() == null || incoming.authorizationReference().isBlank()
                || incoming.cdrToken() == null || incoming.cdrToken().uid() == null
                || incoming.currency() == null || incoming.currency().isBlank()
                || incoming.totalCost() == null) {
            throw OcpiException.badRequest(
                    "CDR requires id, authorization_reference, cdr_token, currency, and total_cost");
        }

        String normCountry = incoming.countryCode() != null && !incoming.countryCode().isBlank()
                ? incoming.countryCode().toUpperCase(Locale.ROOT)
                : partner.countryCode().toUpperCase(Locale.ROOT);
        String normParty = incoming.partyId() != null && !incoming.partyId().isBlank()
                ? incoming.partyId().toUpperCase(Locale.ROOT)
                : partner.partyId().toUpperCase(Locale.ROOT);
        if (!partner.matchesParty(normCountry, normParty)) {
            throw OcpiException.forbidden("Partner may only submit CDRs for its own party_id");
        }

        String cdrUid = buildCdrUid(normCountry, normParty, incoming.id());
        URI locationUri = URI.create("/ocpi/2.2.1/cdrs/" + normCountry + "/" + normParty + "/" + incoming.id());

        Optional<String> existingJson = jdbcClient.sql("""
                SELECT payload_json
                FROM cdrs
                WHERE cdr_uid = :cdrUid
                """)
                .param("cdrUid", cdrUid)
                .query(String.class)
                .optional();

        if (existingJson.isPresent()) {
            CdrDto existing = objectMapper.readValue(existingJson.get(), CdrDto.class);
            return new IngestResult(existing, locationUri, false);
        }

        String normCurrency = incoming.currency().toUpperCase(Locale.ROOT);
        String paymentId = incoming.authorizationReference();
        Instant lastUpdated = incoming.lastUpdated() != null ? incoming.lastUpdated() : clock.instant();
        BigDecimal totalEnergy = incoming.totalEnergy() != null ? incoming.totalEnergy() : BigDecimal.ZERO;
        BigDecimal totalTime = incoming.totalTime() != null ? incoming.totalTime() : BigDecimal.ZERO;

        SessionDto.PriceDto cost = incoming.totalCost();
        BigDecimal exclVat = cost.exclVat() != null ? cost.exclVat() : BigDecimal.ZERO;
        BigDecimal inclVat = cost.inclVat() != null ? cost.inclVat() : exclVat;
        long exclMinor = MoneyMinorUnits.toMinorUnits(exclVat, normCurrency);
        long inclMinor = MoneyMinorUnits.toMinorUnits(inclVat, normCurrency);
        long vatMinor = Math.max(0L, inclMinor - exclMinor);

        CdrDto canonical = new CdrDto(
                normCountry,
                normParty,
                incoming.id(),
                incoming.startDateTime(),
                incoming.endDateTime(),
                incoming.sessionId(),
                incoming.cdrToken(),
                incoming.authMethod() != null ? incoming.authMethod() : "WHITELIST",
                paymentId,
                incoming.cdrLocation(),
                normCurrency,
                cost,
                totalEnergy,
                totalTime,
                lastUpdated);

        String payloadJson = objectMapper.writeValueAsString(canonical);
        jdbcClient.sql("""
                INSERT INTO cdrs (
                    cdr_uid, country_code, party_id, cdr_id, authorization_reference,
                    session_id, token_uid, total_energy, total_time, currency,
                    total_cost_excl_vat_minor, total_vat_minor, total_cost_incl_vat_minor,
                    payload_json, last_updated
                ) VALUES (
                    :cdrUid, :countryCode, :partyId, :cdrId, :authRef,
                    :sessionId, :tokenUid, :totalEnergy, :totalTime, :currency,
                    :exclMinor, :vatMinor, :inclMinor,
                    :payloadJson, :lastUpdated
                )
                """)
                .param("cdrUid", cdrUid)
                .param("countryCode", normCountry)
                .param("partyId", normParty)
                .param("cdrId", incoming.id())
                .param("authRef", paymentId)
                .param("sessionId", incoming.sessionId())
                .param("tokenUid", incoming.cdrToken().uid())
                .param("totalEnergy", totalEnergy)
                .param("totalTime", totalTime)
                .param("currency", normCurrency)
                .param("exclMinor", exclMinor)
                .param("vatMinor", vatMinor)
                .param("inclMinor", inclMinor)
                .param("payloadJson", payloadJson)
                .param("lastUpdated", Timestamp.from(lastUpdated))
                .update();

        outboxBus.publish(new OutboxCommand(
                OutboxTopic.CDR_RECEIVED,
                paymentId,
                cdrUid,
                paymentId,
                traceparent,
                lastUpdated,
                null,
                Map.ofEntries(
                        Map.entry("paymentId", paymentId),
                        Map.entry("cdrUid", cdrUid),
                        Map.entry("sessionId", incoming.sessionId() != null ? incoming.sessionId() : ""),
                        Map.entry("tokenUid", incoming.cdrToken().uid()),
                        Map.entry("totalEnergyKwh", totalEnergy),
                        Map.entry("totalTimeHours", totalTime),
                        Map.entry("currency", normCurrency),
                        Map.entry("totalCostExclVatMinor", exclMinor),
                        Map.entry("totalVatMinor", vatMinor),
                        Map.entry("totalCostInclVatMinor", inclMinor),
                        Map.entry("lastUpdated", lastUpdated.toString()))));

        return new IngestResult(canonical, locationUri, true);
    }

    public CdrDto getCdr(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String cdrId) {
        if (!partner.matchesParty(countryCode, partyId)) {
            throw OcpiException.forbidden("Partner may only read CDRs for its own party_id");
        }
        String cdrUid = buildCdrUid(
                countryCode.toUpperCase(Locale.ROOT),
                partyId.toUpperCase(Locale.ROOT),
                cdrId);
        String payloadJson = jdbcClient.sql("""
                SELECT payload_json
                FROM cdrs
                WHERE cdr_uid = :cdrUid
                """)
                .param("cdrUid", cdrUid)
                .query(String.class)
                .optional()
                .orElseThrow(() -> OcpiException.notFound(OcpiStatusCode.CLIENT_ERROR, "Unknown CDR " + cdrId));
        return objectMapper.readValue(payloadJson, CdrDto.class);
    }

    private static String buildCdrUid(String countryCode, String partyId, String cdrId) {
        return countryCode + ":" + partyId + ":" + cdrId;
    }

    public record IngestResult(CdrDto cdr, URI location, boolean created) {
    }
}
