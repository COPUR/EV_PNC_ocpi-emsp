package com.evpnc.ocpi.emsp.modules.locations;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;

/**
 * OCPI 2.2.1 Location, EVSE, and Connector payloads.
 */
public record LocationDto(
        @JsonProperty("country_code") String countryCode,
        @JsonProperty("party_id") String partyId,
        String id,
        Boolean publish,
        String name,
        String address,
        String city,
        String country,
        CoordinatesDto coordinates,
        List<EvseDto> evses,
        @JsonProperty("last_updated") Instant lastUpdated) {

    public record CoordinatesDto(
            String latitude,
            String longitude) {
    }

    public record EvseDto(
            String uid,
            @JsonProperty("evse_id") String evseId,
            String status,
            List<ConnectorDto> connectors,
            @JsonProperty("last_updated") Instant lastUpdated) {
    }

    public record ConnectorDto(
            String id,
            String standard,
            String format,
            @JsonProperty("power_type") String powerType,
            @JsonProperty("max_voltage") Integer maxVoltage,
            @JsonProperty("max_amperage") Integer maxAmperage,
            @JsonProperty("max_electric_power") Integer maxElectricPower,
            @JsonProperty("tariff_ids") List<String> tariffIds,
            @JsonProperty("last_updated") Instant lastUpdated) {
    }

    public record EvseStatusPatchDto(
            String status,
            @JsonProperty("last_updated") Instant lastUpdated) {
    }
}
