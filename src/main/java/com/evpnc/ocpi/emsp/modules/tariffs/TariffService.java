package com.evpnc.ocpi.emsp.modules.tariffs;

import com.evpnc.ocpi.emsp.outbox.OutboxCommand;
import com.evpnc.ocpi.emsp.outbox.OutboxTopic;
import com.evpnc.ocpi.emsp.outbox.RoamingOutboxBus;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.shared.OcpiException;
import com.evpnc.ocpi.emsp.shared.OcpiStatusCode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Manages CPO-pushed OCPI Tariffs and publishes tariff change events via the outbox.
 */
@Service
public class TariffService {

    private final JdbcClient jdbcClient;
    private final RoamingOutboxBus outboxBus;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public TariffService(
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
    public TariffDto putTariff(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String tariffId,
            TariffDto incoming,
            String correlationId,
            String traceparent) {
        verifyOwnership(partner, countryCode, partyId);
        if (incoming == null || incoming.currency() == null || incoming.currency().isBlank()
                || incoming.elements() == null || incoming.elements().isEmpty()) {
            throw OcpiException.badRequest("Tariff currency and elements are required");
        }

        String normCountry = countryCode.toUpperCase(Locale.ROOT);
        String normParty = partyId.toUpperCase(Locale.ROOT);
        String normCurrency = incoming.currency().toUpperCase(Locale.ROOT);
        String tariffUid = buildTariffUid(normCountry, normParty, tariffId);
        Instant lastUpdated = incoming.lastUpdated() != null ? incoming.lastUpdated() : clock.instant();

        TariffDto canonical = new TariffDto(
                normCountry,
                normParty,
                tariffId,
                normCurrency,
                incoming.type(),
                List.copyOf(incoming.elements()),
                lastUpdated);

        String payloadJson = objectMapper.writeValueAsString(canonical);
        upsertTariffRow(tariffUid, normCountry, normParty, tariffId, normCurrency, true, payloadJson, lastUpdated);

        outboxBus.publish(new OutboxCommand(
                OutboxTopic.TARIFF_CHANGED,
                tariffUid,
                tariffUid,
                correlationId,
                traceparent,
                lastUpdated,
                null,
                Map.of(
                        "tariffUid", tariffUid,
                        "countryCode", normCountry,
                        "partyId", normParty,
                        "tariffId", tariffId,
                        "currency", normCurrency,
                        "active", true,
                        "lastUpdated", lastUpdated.toString())));

        return canonical;
    }

    public TariffDto getTariff(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String tariffId) {
        verifyOwnership(partner, countryCode, partyId);
        String tariffUid = buildTariffUid(
                countryCode.toUpperCase(Locale.ROOT),
                partyId.toUpperCase(Locale.ROOT),
                tariffId);
        String payloadJson = jdbcClient.sql("""
                SELECT payload_json
                FROM tariffs
                WHERE tariff_uid = :tariffUid AND active = TRUE
                """)
                .param("tariffUid", tariffUid)
                .query(String.class)
                .optional()
                .orElseThrow(() -> OcpiException.notFound(
                        OcpiStatusCode.CLIENT_ERROR,
                        "Unknown tariff " + tariffId));
        return objectMapper.readValue(payloadJson, TariffDto.class);
    }

    @Transactional
    public void deleteTariff(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String tariffId,
            String correlationId,
            String traceparent) {
        verifyOwnership(partner, countryCode, partyId);
        String normCountry = countryCode.toUpperCase(Locale.ROOT);
        String normParty = partyId.toUpperCase(Locale.ROOT);
        String tariffUid = buildTariffUid(normCountry, normParty, tariffId);
        Instant now = clock.instant();

        int updated = jdbcClient.sql("""
                UPDATE tariffs
                SET active = FALSE,
                    last_updated = :now
                WHERE tariff_uid = :tariffUid AND active = TRUE
                """)
                .param("now", Timestamp.from(now))
                .param("tariffUid", tariffUid)
                .update();

        if (updated == 0) {
            throw OcpiException.notFound(OcpiStatusCode.CLIENT_ERROR, "Unknown tariff " + tariffId);
        }

        outboxBus.publish(new OutboxCommand(
                OutboxTopic.TARIFF_CHANGED,
                tariffUid,
                tariffUid,
                correlationId,
                traceparent,
                now,
                null,
                Map.of(
                        "tariffUid", tariffUid,
                        "countryCode", normCountry,
                        "partyId", normParty,
                        "tariffId", tariffId,
                        "active", false,
                        "lastUpdated", now.toString())));
    }

    private void upsertTariffRow(
            String tariffUid,
            String countryCode,
            String partyId,
            String tariffId,
            String currency,
            boolean active,
            String payloadJson,
            Instant lastUpdated) {
        int updated = jdbcClient.sql("""
                UPDATE tariffs
                SET currency = :currency,
                    active = :active,
                    payload_json = :payloadJson,
                    last_updated = :lastUpdated
                WHERE tariff_uid = :tariffUid
                """)
                .param("currency", currency)
                .param("active", active)
                .param("payloadJson", payloadJson)
                .param("lastUpdated", Timestamp.from(lastUpdated))
                .param("tariffUid", tariffUid)
                .update();

        if (updated == 0) {
            jdbcClient.sql("""
                    INSERT INTO tariffs (
                        tariff_uid, country_code, party_id, tariff_id,
                        currency, active, payload_json, last_updated
                    ) VALUES (
                        :tariffUid, :countryCode, :partyId, :tariffId,
                        :currency, :active, :payloadJson, :lastUpdated
                    )
                    """)
                    .param("tariffUid", tariffUid)
                    .param("countryCode", countryCode)
                    .param("partyId", partyId)
                    .param("tariffId", tariffId)
                    .param("currency", currency)
                    .param("active", active)
                    .param("payloadJson", payloadJson)
                    .param("lastUpdated", Timestamp.from(lastUpdated))
                    .update();
        }
    }

    private static void verifyOwnership(PartnerContext partner, String countryCode, String partyId) {
        if (!partner.matchesParty(countryCode, partyId)) {
            throw OcpiException.forbidden("Partner may only manage tariffs for its own party_id");
        }
    }

    private static String buildTariffUid(String countryCode, String partyId, String tariffId) {
        return countryCode + ":" + partyId + ":" + tariffId;
    }
}
