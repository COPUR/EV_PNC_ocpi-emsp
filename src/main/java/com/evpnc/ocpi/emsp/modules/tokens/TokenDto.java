package com.evpnc.ocpi.emsp.modules.tokens;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

/**
 * OCPI 2.2.1 Token payload.
 */
public record TokenDto(
        @JsonProperty("country_code") String countryCode,
        @JsonProperty("party_id") String partyId,
        String uid,
        String type,
        @JsonProperty("contract_id") String contractId,
        @JsonProperty("visual_number") String visualNumber,
        String issuer,
        Boolean valid,
        String whitelist,
        String language,
        @JsonProperty("last_updated") Instant lastUpdated) {
}
