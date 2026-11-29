package com.evpnc.ocpi.emsp.modules.credentials;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * OCPI 2.2.1 Credentials exchange payload.
 */
public record CredentialsDto(
        String token,
        String url,
        List<CredentialsRoleDto> roles) {

    public record CredentialsRoleDto(
            String role,
            @JsonProperty("business_details") BusinessDetailsDto businessDetails,
            @JsonProperty("party_id") String partyId,
            @JsonProperty("country_code") String countryCode) {
    }

    public record BusinessDetailsDto(
            String name,
            String website) {
    }
}
