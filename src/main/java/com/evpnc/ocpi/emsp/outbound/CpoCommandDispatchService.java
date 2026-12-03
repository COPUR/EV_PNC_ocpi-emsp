package com.evpnc.ocpi.emsp.outbound;

import com.evpnc.ocpi.emsp.modules.commands.CommandDtos;
import com.evpnc.ocpi.emsp.modules.commands.CommandService;
import com.evpnc.ocpi.emsp.modules.tokens.TokenService;
import com.evpnc.ocpi.emsp.security.CredentialState;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.security.PartnerCredentialRepository;
import com.evpnc.ocpi.emsp.shared.OcpiEmspProperties;
import com.evpnc.ocpi.emsp.shared.OcpiException;
import java.util.Locale;
import java.util.Objects;
import org.springframework.stereotype.Service;

/**
 * Orchestrates outbound OCPI 2.2.1 START_SESSION and STOP_SESSION command dispatch to CPO receivers,
 * recording command lifecycle state locally for asynchronous callback correlation.
 */
@Service
public class CpoCommandDispatchService {

    private final CommandService commandService;
    private final PartnerCredentialRepository credentialRepository;
    private final TokenService tokenService;
    private final CpoOutboundPort cpoOutboundPort;
    private final OcpiEmspProperties properties;

    public CpoCommandDispatchService(
            CommandService commandService,
            PartnerCredentialRepository credentialRepository,
            TokenService tokenService,
            CpoOutboundPort cpoOutboundPort,
            OcpiEmspProperties properties) {
        this.commandService = Objects.requireNonNull(commandService, "commandService must not be null");
        this.credentialRepository = Objects.requireNonNull(
                credentialRepository, "credentialRepository must not be null");
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService must not be null");
        this.cpoOutboundPort = Objects.requireNonNull(cpoOutboundPort, "cpoOutboundPort must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    public CommandDispatchResult dispatchStartSession(
            CpoEndpointTarget target,
            String tokenUid,
            String locationId,
            String evseUid,
            String connectorId,
            String authorizationReference,
            String correlationId,
            String traceparent) {
        Objects.requireNonNull(target, "target must not be null");
        PartnerContext partner = requireActivePartner(target.partnerId());
        if (tokenUid == null || tokenUid.isBlank()) {
            throw OcpiException.badRequest("tokenUid is required for START_SESSION");
        }
        if (locationId == null || locationId.isBlank()) {
            throw OcpiException.badRequest("locationId is required for START_SESSION");
        }
        TokenService.TokenRecord token = tokenService.findByUidAndTenant(tokenUid, partner.tenantId())
                .orElseThrow(() -> OcpiException.badRequest("Unknown token for tenant: " + tokenUid));
        if (!token.valid()) {
            throw OcpiException.badRequest("Cannot dispatch START_SESSION for invalid token: " + tokenUid);
        }

        CommandDtos.CommandRecord initiated = commandService.initiateCommand(
                partner.partnerId(),
                "START_SESSION",
                token.tokenUid(),
                locationId,
                evseUid,
                null,
                authorizationReference);
        String responseUrl = buildResponseUrl("START_SESSION", initiated.commandUid());
        OutboundOcpiDtos.StartSessionRequest request = new OutboundOcpiDtos.StartSessionRequest(
                responseUrl,
                token.toDto(),
                locationId,
                evseUid,
                connectorId,
                authorizationReference);

        try {
            OutboundOcpiDtos.CommandResponseDto response = cpoOutboundPort.dispatchStartSession(
                    target, request, correlationId, traceparent);
            CommandDtos.CommandRecord updated = commandService.updateCommandStatus(
                    initiated.commandUid(),
                    response.result().toUpperCase(Locale.ROOT),
                    extractResponseMessage(response));
            return new CommandDispatchResult(updated, response);
        } catch (OutboundCpoException ex) {
            commandService.updateCommandStatus(initiated.commandUid(), "FAILED", ex.getMessage());
            throw ex;
        }
    }

    public CommandDispatchResult dispatchStopSession(
            CpoEndpointTarget target,
            String sessionId,
            String authorizationReference,
            String correlationId,
            String traceparent) {
        Objects.requireNonNull(target, "target must not be null");
        PartnerContext partner = requireActivePartner(target.partnerId());
        if (sessionId == null || sessionId.isBlank()) {
            throw OcpiException.badRequest("sessionId is required for STOP_SESSION");
        }

        CommandDtos.CommandRecord initiated = commandService.initiateCommand(
                partner.partnerId(),
                "STOP_SESSION",
                null,
                null,
                null,
                sessionId,
                authorizationReference);
        String responseUrl = buildResponseUrl("STOP_SESSION", initiated.commandUid());
        OutboundOcpiDtos.StopSessionRequest request = new OutboundOcpiDtos.StopSessionRequest(
                responseUrl, sessionId);

        try {
            OutboundOcpiDtos.CommandResponseDto response = cpoOutboundPort.dispatchStopSession(
                    target, request, correlationId, traceparent);
            CommandDtos.CommandRecord updated = commandService.updateCommandStatus(
                    initiated.commandUid(),
                    response.result().toUpperCase(Locale.ROOT),
                    extractResponseMessage(response));
            return new CommandDispatchResult(updated, response);
        } catch (OutboundCpoException ex) {
            commandService.updateCommandStatus(initiated.commandUid(), "FAILED", ex.getMessage());
            throw ex;
        }
    }

    private PartnerContext requireActivePartner(String partnerId) {
        PartnerContext partner = credentialRepository.findByPartnerId(partnerId)
                .orElseThrow(() -> OcpiException.forbidden("Unknown partner: " + partnerId));
        if (partner.state() != CredentialState.ACTIVE) {
            throw OcpiException.forbidden("Partner is not active for outbound command dispatch: " + partnerId);
        }
        return partner;
    }

    private String buildResponseUrl(String commandType, String commandUid) {
        String baseUrl = properties.emsp().baseUrl();
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        return baseUrl + "/ocpi/2.2.1/commands/" + commandType + "/" + commandUid;
    }

    private static String extractResponseMessage(OutboundOcpiDtos.CommandResponseDto response) {
        if (response.message() != null && !response.message().isEmpty()) {
            String firstText = response.message().getFirst().text();
            if (firstText != null && !firstText.isBlank()) {
                return firstText;
            }
        }
        return response.result();
    }

    public record CommandDispatchResult(
            CommandDtos.CommandRecord command,
            OutboundOcpiDtos.CommandResponseDto cpoResponse) {
    }
}
