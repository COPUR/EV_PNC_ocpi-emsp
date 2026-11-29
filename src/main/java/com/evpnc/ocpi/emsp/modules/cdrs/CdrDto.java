package com.evpnc.ocpi.emsp.modules.cdrs;

import com.evpnc.ocpi.emsp.modules.sessions.SessionDto;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * OCPI 2.2.1 Charge Detail Record (CDR) payload.
 */
public record CdrDto(
        @JsonProperty("country_code") String countryCode,
        @JsonProperty("party_id") String partyId,
        String id,
        @JsonProperty("start_date_time") Instant startDateTime,
        @JsonProperty("end_date_time") Instant endDateTime,
        @JsonProperty("session_id") String sessionId,
        @JsonProperty("cdr_token") SessionDto.CdrTokenDto cdrToken,
        @JsonProperty("auth_method") String authMethod,
        @JsonProperty("authorization_reference") String authorizationReference,
        @JsonProperty("cdr_location") CdrLocationDto cdrLocation,
        String currency,
        @JsonProperty("total_cost") SessionDto.PriceDto totalCost,
        @JsonProperty("total_energy") BigDecimal totalEnergy,
        @JsonProperty("total_time") BigDecimal totalTime,
        @JsonProperty("last_updated") Instant lastUpdated) {

    public record CdrLocationDto(
            String id,
            @JsonProperty("evse_uid") String evseUid,
            @JsonProperty("connector_id") String connectorId) {
    }
}
