package com.evpnc.ocpi.emsp.modules.commands;

import com.evpnc.ocpi.emsp.modules.authorize.AuthorizeDtos;
import java.time.Instant;
import java.util.List;

/**
 * OCPI 2.2.1 Commands module DTOs.
 */
public final class CommandDtos {

    private CommandDtos() {
    }

    public record CommandResultDto(
            String result,
            List<AuthorizeDtos.DisplayTextDto> message) {
    }

    public record CommandAckDto(
            String result,
            String commandUid,
            String status) {
    }

    public record CommandRecord(
            String commandUid,
            String partnerId,
            String commandType,
            String tokenUid,
            String locationId,
            String evseUid,
            String sessionId,
            String authorizationReference,
            String status,
            String resultMessage,
            Instant createdAt,
            Instant updatedAt) {
    }
}
