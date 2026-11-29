package com.evpnc.ocpi.emsp.modules.authorize;

import com.evpnc.ocpi.emsp.modules.tokens.TokenDto;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * OCPI 2.2.1 real-time authorization request and response DTOs.
 */
public final class AuthorizeDtos {

    private AuthorizeDtos() {
    }

    public record LocationReferencesDto(
            @JsonProperty("location_id") String locationId,
            @JsonProperty("evse_uids") List<String> evseUids,
            @JsonProperty("token_uid") String tokenUid,
            String type) {
    }

    public record DisplayTextDto(
            String language,
            String text) {
    }

    public record AuthorizationInfoDto(
            String allowed,
            TokenDto token,
            LocationReferencesDto location,
            @JsonProperty("authorization_reference") String authorizationReference,
            DisplayTextDto info) {
    }
}
