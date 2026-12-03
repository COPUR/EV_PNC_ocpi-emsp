package com.evpnc.ocpi.emsp.outbound;

import com.evpnc.ocpi.emsp.modules.tokens.TokenDto;

/**
 * Outbound port for dispatching OCPI 2.2.1 commands and pushing tokens to CPO receivers.
 */
public interface CpoOutboundPort {

    OutboundOcpiDtos.CommandResponseDto dispatchStartSession(
            CpoEndpointTarget target,
            OutboundOcpiDtos.StartSessionRequest request,
            String correlationId,
            String traceparent);

    OutboundOcpiDtos.CommandResponseDto dispatchStopSession(
            CpoEndpointTarget target,
            OutboundOcpiDtos.StopSessionRequest request,
            String correlationId,
            String traceparent);

    OutboundOcpiDtos.TokenPushResult pushTokenPut(
            CpoEndpointTarget target,
            TokenDto token,
            String correlationId,
            String traceparent);

    OutboundOcpiDtos.TokenPushResult pushTokenPatch(
            CpoEndpointTarget target,
            String countryCode,
            String partyId,
            String tokenUid,
            OutboundOcpiDtos.TokenPatchRequest patch,
            String correlationId,
            String traceparent);
}
