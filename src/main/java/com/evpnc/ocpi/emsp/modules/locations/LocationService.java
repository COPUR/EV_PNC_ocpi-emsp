package com.evpnc.ocpi.emsp.modules.locations;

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
 * Manages CPO-pushed OCPI Locations and EVSE status updates and emits roaming outbox events.
 */
@Service
public class LocationService {

    private final JdbcClient jdbcClient;
    private final RoamingOutboxBus outboxBus;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public LocationService(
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
    public LocationDto putLocation(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String locationId,
            LocationDto incoming,
            String correlationId,
            String traceparent) {
        verifyOwnership(partner, countryCode, partyId);
        if (incoming == null || incoming.name() == null || incoming.coordinates() == null
                || incoming.country() == null) {
            throw OcpiException.badRequest("Location name, country, and coordinates are required");
        }

        String normCountry = countryCode.toUpperCase(Locale.ROOT);
        String normParty = partyId.toUpperCase(Locale.ROOT);
        String locationUid = buildLocationUid(normCountry, normParty, locationId);
        Instant lastUpdated = incoming.lastUpdated() != null ? incoming.lastUpdated() : clock.instant();
        boolean publish = incoming.publish() == null || incoming.publish();
        List<LocationDto.EvseDto> evses = incoming.evses() == null ? List.of() : incoming.evses();

        LocationDto canonical = new LocationDto(
                normCountry,
                normParty,
                locationId,
                publish,
                incoming.name(),
                incoming.address(),
                incoming.city(),
                incoming.country(),
                incoming.coordinates(),
                evses,
                lastUpdated);

        String payloadJson = objectMapper.writeValueAsString(canonical);
        upsertLocationRow(locationUid, normCountry, normParty, locationId, canonical, payloadJson, lastUpdated);

        for (LocationDto.EvseDto evse : evses) {
            if (evse.uid() == null || evse.uid().isBlank() || evse.status() == null || evse.status().isBlank()) {
                throw OcpiException.badRequest("EVSE uid and status are required");
            }
            Instant evseUpdated = evse.lastUpdated() != null ? evse.lastUpdated() : lastUpdated;
            String evseJson = objectMapper.writeValueAsString(evse);
            upsertEvseRow(evse.uid(), locationUid, evse.evseId(), evse.status(), evseJson, evseUpdated);
        }

        outboxBus.publish(new OutboxCommand(
                OutboxTopic.LOCATION_CHANGED,
                locationUid,
                locationUid,
                correlationId,
                traceparent,
                lastUpdated,
                null,
                Map.of(
                        "locationUid", locationUid,
                        "countryCode", normCountry,
                        "partyId", normParty,
                        "locationId", locationId,
                        "publish", publish,
                        "evseCount", evses.size(),
                        "lastUpdated", lastUpdated.toString())));

        return canonical;
    }

    @Transactional
    public LocationDto patchLocation(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String locationId,
            LocationDto patch,
            String correlationId,
            String traceparent) {
        verifyOwnership(partner, countryCode, partyId);
        LocationDto existing = getLocation(partner, countryCode, partyId, locationId);
        if (patch == null) {
            throw OcpiException.badRequest("Location patch payload is required");
        }
        LocationDto merged = new LocationDto(
                existing.countryCode(),
                existing.partyId(),
                existing.id(),
                patch.publish() != null ? patch.publish() : existing.publish(),
                patch.name() != null ? patch.name() : existing.name(),
                patch.address() != null ? patch.address() : existing.address(),
                patch.city() != null ? patch.city() : existing.city(),
                patch.country() != null ? patch.country() : existing.country(),
                patch.coordinates() != null ? patch.coordinates() : existing.coordinates(),
                patch.evses() != null ? patch.evses() : existing.evses(),
                patch.lastUpdated() != null ? patch.lastUpdated() : clock.instant());
        return putLocation(partner, countryCode, partyId, locationId, merged, correlationId, traceparent);
    }

    @Transactional
    public LocationDto.EvseDto patchEvseStatus(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String locationId,
            String evseUid,
            LocationDto.EvseStatusPatchDto patch,
            String correlationId,
            String traceparent) {
        verifyOwnership(partner, countryCode, partyId);
        if (patch == null || patch.status() == null || patch.status().isBlank()) {
            throw OcpiException.badRequest("EVSE status is required");
        }
        String normCountry = countryCode.toUpperCase(Locale.ROOT);
        String normParty = partyId.toUpperCase(Locale.ROOT);
        String locationUid = buildLocationUid(normCountry, normParty, locationId);

        String evseJson = jdbcClient.sql("""
                SELECT payload_json
                FROM evses
                WHERE evse_uid = :evseUid AND location_uid = :locationUid
                """)
                .param("evseUid", evseUid)
                .param("locationUid", locationUid)
                .query(String.class)
                .optional()
                .orElseThrow(() -> OcpiException.notFound(
                        OcpiStatusCode.UNKNOWN_LOCATION,
                        "Unknown EVSE " + evseUid + " at location " + locationId));

        LocationDto.EvseDto existing = objectMapper.readValue(evseJson, LocationDto.EvseDto.class);
        Instant updatedAt = patch.lastUpdated() != null ? patch.lastUpdated() : clock.instant();
        String newStatus = patch.status().toUpperCase(Locale.ROOT);
        LocationDto.EvseDto updated = new LocationDto.EvseDto(
                existing.uid(),
                existing.evseId(),
                newStatus,
                existing.connectors(),
                updatedAt);

        jdbcClient.sql("""
                UPDATE evses
                SET status = :status,
                    payload_json = :payloadJson,
                    last_updated = :lastUpdated
                WHERE evse_uid = :evseUid AND location_uid = :locationUid
                """)
                .param("status", newStatus)
                .param("payloadJson", objectMapper.writeValueAsString(updated))
                .param("lastUpdated", Timestamp.from(updatedAt))
                .param("evseUid", evseUid)
                .param("locationUid", locationUid)
                .update();

        outboxBus.publish(new OutboxCommand(
                OutboxTopic.EVSE_STATUS_CHANGED,
                evseUid,
                evseUid,
                correlationId,
                traceparent,
                updatedAt,
                null,
                Map.of(
                        "evseUid", evseUid,
                        "locationUid", locationUid,
                        "status", newStatus,
                        "lastUpdated", updatedAt.toString())));

        return updated;
    }

    public LocationDto getLocation(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String locationId) {
        verifyOwnership(partner, countryCode, partyId);
        String locationUid = buildLocationUid(
                countryCode.toUpperCase(Locale.ROOT),
                partyId.toUpperCase(Locale.ROOT),
                locationId);
        String payloadJson = jdbcClient.sql("""
                SELECT payload_json
                FROM locations
                WHERE location_uid = :locationUid
                """)
                .param("locationUid", locationUid)
                .query(String.class)
                .optional()
                .orElseThrow(() -> OcpiException.notFound(
                        OcpiStatusCode.UNKNOWN_LOCATION,
                        "Unknown location " + locationId));
        return objectMapper.readValue(payloadJson, LocationDto.class);
    }

    public LocationDto.EvseDto getEvse(
            PartnerContext partner,
            String countryCode,
            String partyId,
            String locationId,
            String evseUid) {
        verifyOwnership(partner, countryCode, partyId);
        String locationUid = buildLocationUid(
                countryCode.toUpperCase(Locale.ROOT),
                partyId.toUpperCase(Locale.ROOT),
                locationId);
        String payloadJson = jdbcClient.sql("""
                SELECT payload_json
                FROM evses
                WHERE evse_uid = :evseUid AND location_uid = :locationUid
                """)
                .param("evseUid", evseUid)
                .param("locationUid", locationUid)
                .query(String.class)
                .optional()
                .orElseThrow(() -> OcpiException.notFound(
                        OcpiStatusCode.UNKNOWN_LOCATION,
                        "Unknown EVSE " + evseUid));
        return objectMapper.readValue(payloadJson, LocationDto.EvseDto.class);
    }

    private void upsertLocationRow(
            String locationUid,
            String countryCode,
            String partyId,
            String locationId,
            LocationDto dto,
            String payloadJson,
            Instant lastUpdated) {
        int updated = jdbcClient.sql("""
                UPDATE locations
                SET name = :name,
                    address = :address,
                    city = :city,
                    country = :country,
                    latitude = :latitude,
                    longitude = :longitude,
                    publish = :publish,
                    payload_json = :payloadJson,
                    last_updated = :lastUpdated
                WHERE location_uid = :locationUid
                """)
                .param("name", dto.name())
                .param("address", dto.address())
                .param("city", dto.city())
                .param("country", dto.country())
                .param("latitude", dto.coordinates().latitude())
                .param("longitude", dto.coordinates().longitude())
                .param("publish", Boolean.TRUE.equals(dto.publish()))
                .param("payloadJson", payloadJson)
                .param("lastUpdated", Timestamp.from(lastUpdated))
                .param("locationUid", locationUid)
                .update();

        if (updated == 0) {
            jdbcClient.sql("""
                    INSERT INTO locations (
                        location_uid, country_code, party_id, location_id, name, address,
                        city, country, latitude, longitude, publish, payload_json, last_updated
                    ) VALUES (
                        :locationUid, :countryCode, :partyId, :locationId, :name, :address,
                        :city, :country, :latitude, :longitude, :publish, :payloadJson, :lastUpdated
                    )
                    """)
                    .param("locationUid", locationUid)
                    .param("countryCode", countryCode)
                    .param("partyId", partyId)
                    .param("locationId", locationId)
                    .param("name", dto.name())
                    .param("address", dto.address())
                    .param("city", dto.city())
                    .param("country", dto.country())
                    .param("latitude", dto.coordinates().latitude())
                    .param("longitude", dto.coordinates().longitude())
                    .param("publish", Boolean.TRUE.equals(dto.publish()))
                    .param("payloadJson", payloadJson)
                    .param("lastUpdated", Timestamp.from(lastUpdated))
                    .update();
        }
    }

    private void upsertEvseRow(
            String evseUid,
            String locationUid,
            String evseId,
            String status,
            String payloadJson,
            Instant lastUpdated) {
        String normalizedStatus = status.toUpperCase(Locale.ROOT);
        int updated = jdbcClient.sql("""
                UPDATE evses
                SET location_uid = :locationUid,
                    evse_id = :evseId,
                    status = :status,
                    payload_json = :payloadJson,
                    last_updated = :lastUpdated
                WHERE evse_uid = :evseUid
                """)
                .param("locationUid", locationUid)
                .param("evseId", evseId)
                .param("status", normalizedStatus)
                .param("payloadJson", payloadJson)
                .param("lastUpdated", Timestamp.from(lastUpdated))
                .param("evseUid", evseUid)
                .update();

        if (updated == 0) {
            jdbcClient.sql("""
                    INSERT INTO evses (
                        evse_uid, location_uid, evse_id, status, payload_json, last_updated
                    ) VALUES (
                        :evseUid, :locationUid, :evseId, :status, :payloadJson, :lastUpdated
                    )
                    """)
                    .param("evseUid", evseUid)
                    .param("locationUid", locationUid)
                    .param("evseId", evseId)
                    .param("status", normalizedStatus)
                    .param("payloadJson", payloadJson)
                    .param("lastUpdated", Timestamp.from(lastUpdated))
                    .update();
        }
    }

    private static void verifyOwnership(PartnerContext partner, String countryCode, String partyId) {
        if (!partner.matchesParty(countryCode, partyId)) {
            throw OcpiException.forbidden("Partner may only manage locations for its own party_id");
        }
    }

    private static String buildLocationUid(String countryCode, String partyId, String locationId) {
        return countryCode + ":" + partyId + ":" + locationId;
    }
}
