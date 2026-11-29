package com.evpnc.ocpi.emsp.modules.sessions;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * OCPI 2.2.1 Session payload and shared price/token sub-structures.
 */
public record SessionDto(
        @JsonProperty("country_code") String countryCode,
        @JsonProperty("party_id") String partyId,
        String id,
        @JsonProperty("start_date_time") Instant startDateTime,
        @JsonProperty("end_date_time") Instant endDateTime,
        BigDecimal kwh,
        @JsonProperty("cdr_token") CdrTokenDto cdrToken,
        @JsonProperty("auth_method") String authMethod,
        @JsonProperty("authorization_reference") String authorizationReference,
        @JsonProperty("location_id") String locationId,
        @JsonProperty("evse_uid") String evseUid,
        @JsonProperty("connector_id") String connectorId,
        String currency,
        @JsonProperty("total_cost") PriceDto totalCost,
        String status,
        @JsonProperty("last_updated") Instant lastUpdated) {

    public record CdrTokenDto(
            @JsonProperty("country_code") String countryCode,
            @JsonProperty("party_id") String partyId,
            String uid,
            String type,
            @JsonProperty("contract_id") String contractId) {
    }

    public record PriceDto(
            @JsonProperty("excl_vat") BigDecimal exclVat,
            @JsonProperty("incl_vat") BigDecimal inclVat) {
    }
}
