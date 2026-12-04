package com.evpnc.ocpi.emsp.outbound;

import com.evpnc.ocpi.emsp.modules.authorize.AuthorizeDtos;
import com.evpnc.ocpi.emsp.modules.tokens.TokenDto;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;

/**
 * Outbound OCPI 2.2.1 DTOs for CPO command dispatch and active token push.
 */
public final class OutboundOcpiDtos {

    private OutboundOcpiDtos() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StartSessionRequest(
            @JsonProperty("response_url") String responseUrl,
            TokenDto token,
            @JsonProperty("location_id") String locationId,
            @JsonProperty("evse_uid") String evseUid,
            @JsonProperty("connector_id") String connectorId,
            @JsonProperty("authorization_reference") String authorizationReference) {
    }

    public record StopSessionRequest(
            @JsonProperty("response_url") String responseUrl,
            @JsonProperty("session_id") String sessionId) {
    }

    public record CommandResponseDto(
            String result,
            Integer timeout,
            List<AuthorizeDtos.DisplayTextDto> message) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TokenPatchRequest(
            Boolean valid,
            String whitelist,
            @JsonProperty("last_updated") Instant lastUpdated) {
    }

    public record TokenPushResult(
            String partnerId,
            String tokenUid,
            String method,
            int ocpiStatusCode,
            String statusMessage) {
    }
}
