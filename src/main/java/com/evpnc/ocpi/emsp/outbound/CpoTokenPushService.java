package com.evpnc.ocpi.emsp.outbound;

import com.evpnc.ocpi.emsp.consent.ConsentCheckRequest;
import com.evpnc.ocpi.emsp.consent.ConsentDecision;
import com.evpnc.ocpi.emsp.consent.ConsentGatePort;
import com.evpnc.ocpi.emsp.consent.ConsentPurpose;
import com.evpnc.ocpi.emsp.modules.tokens.TokenDto;
import com.evpnc.ocpi.emsp.modules.tokens.TokenService;
import com.evpnc.ocpi.emsp.security.CredentialState;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.security.PartnerCredentialRepository;
import com.evpnc.ocpi.emsp.shared.OcpiException;
import com.evpnc.ocpi.emsp.shared.OcpiStatusCode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Orchestrates active OCPI 2.2.1 token push (PUT) and revocation propagation (PATCH) to CPOs
 * while enforcing RC-GATE-001 selective partner consent and the non-pushable EMAID invariant.
 */
@Service
public class CpoTokenPushService {

    private static final Logger log = LoggerFactory.getLogger(CpoTokenPushService.class);

    private final PartnerCredentialRepository credentialRepository;
    private final TokenService tokenService;
    private final ConsentGatePort consentGate;
    private final CpoOutboundPort cpoOutboundPort;
    private final Clock clock;

    public CpoTokenPushService(
            PartnerCredentialRepository credentialRepository,
            TokenService tokenService,
            ConsentGatePort consentGate,
            CpoOutboundPort cpoOutboundPort,
            Clock clock) {
        this.credentialRepository = Objects.requireNonNull(
                credentialRepository, "credentialRepository must not be null");
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService must not be null");
        this.consentGate = Objects.requireNonNull(consentGate, "consentGate must not be null");
        this.cpoOutboundPort = Objects.requireNonNull(cpoOutboundPort, "cpoOutboundPort must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Pushes a single eligible token to the CPO receiver via OCPI PUT, enforcing
     * non-pushable EMAID and fail-closed RC-GATE-001 consent checks.
     */
    public TokenPushOutcome pushTokenToPartner(
            CpoEndpointTarget target,
            String tokenUid,
            String correlationId,
            String traceparent) {
        Objects.requireNonNull(target, "target must not be null");
        PartnerContext partner = requireActivePartner(target.partnerId());
        TokenService.TokenRecord token = tokenService.findByUidAndTenant(tokenUid, partner.tenantId())
                .orElseThrow(() -> OcpiException.notFound(
                        OcpiStatusCode.UNKNOWN_TOKEN, "Unknown token " + tokenUid));

        if ("EMAID".equalsIgnoreCase(token.tokenType())) {
            return TokenPushOutcome.skipped(
                    PushStatus.SKIPPED_EMAID,
                    partner.partnerId(),
                    token.tokenUid(),
                    "EMAID tokens are never pushed to CPOs");
        }
        if (!token.valid() || "NEVER".equalsIgnoreCase(token.whitelist())) {
            return TokenPushOutcome.skipped(
                    PushStatus.SKIPPED_NON_PUSHABLE,
                    partner.partnerId(),
                    token.tokenUid(),
                    "Token is invalid or whitelist=NEVER; use revocation PATCH instead");
        }

        ConsentDecision decision = evaluateConsentFailClosed(partner, token);
        if (!decision.permitted()) {
            return TokenPushOutcome.skipped(
                    PushStatus.DENIED_CONSENT,
                    partner.partnerId(),
                    token.tokenUid(),
                    "RC-GATE-001 consent denied (" + decision.reasonCode() + ")");
        }

        OutboundOcpiDtos.TokenPushResult result = cpoOutboundPort.pushTokenPut(
                target, token.toDto(), correlationId, traceparent);
        return TokenPushOutcome.pushed(result);
    }

    /**
     * Pushes a token invalidation PATCH (valid=false, whitelist=NEVER) to the CPO receiver
     * for RC-GATE-004 grant or contract revocation propagation.
     */
    public TokenPushOutcome pushTokenRevocation(
            CpoEndpointTarget target,
            String tokenUid,
            String correlationId,
            String traceparent) {
        Objects.requireNonNull(target, "target must not be null");
        PartnerContext partner = requireActivePartner(target.partnerId());
        TokenService.TokenRecord token = tokenService.findByUidAndTenant(tokenUid, partner.tenantId())
                .orElseThrow(() -> OcpiException.notFound(
                        OcpiStatusCode.UNKNOWN_TOKEN, "Unknown token " + tokenUid));

        if ("EMAID".equalsIgnoreCase(token.tokenType())) {
            return TokenPushOutcome.skipped(
                    PushStatus.SKIPPED_EMAID,
                    partner.partnerId(),
                    token.tokenUid(),
                    "EMAID tokens are never pushed to CPOs");
        }

        OutboundOcpiDtos.TokenPatchRequest patch = new OutboundOcpiDtos.TokenPatchRequest(
                false, "NEVER", clock.instant());
        OutboundOcpiDtos.TokenPushResult result = cpoOutboundPort.pushTokenPatch(
                target,
                token.countryCode(),
                token.partyId(),
                token.tokenUid(),
                patch,
                correlationId,
                traceparent);
        return TokenPushOutcome.pushed(result);
    }

    /**
     * Pushes all active, consent-permitted non-EMAID tokens for the partner via OCPI PUT.
     */
    public List<OutboundOcpiDtos.TokenPushResult> pushEligibleTokensForPartner(
            CpoEndpointTarget target,
            String correlationId,
            String traceparent) {
        Objects.requireNonNull(target, "target must not be null");
        PartnerContext partner = requireActivePartner(target.partnerId());
        List<OutboundOcpiDtos.TokenPushResult> results = new ArrayList<>();
        int offset = 0;
        int pageSize = 100;
        while (true) {
            TokenService.TokenPage page = tokenService.listTokensForPartner(
                    partner, null, null, offset, pageSize);
            for (TokenDto token : page.items()) {
                if (Boolean.TRUE.equals(token.valid())) {
                    results.add(cpoOutboundPort.pushTokenPut(target, token, correlationId, traceparent));
                }
            }
            offset += page.items().size();
            if (page.items().isEmpty() || offset >= page.totalCount()) {
                break;
            }
        }
        return List.copyOf(results);
    }

    private PartnerContext requireActivePartner(String partnerId) {
        PartnerContext partner = credentialRepository.findByPartnerId(partnerId)
                .orElseThrow(() -> OcpiException.forbidden("Unknown partner: " + partnerId));
        if (partner.state() != CredentialState.ACTIVE) {
            throw OcpiException.forbidden("Partner is not active for token push: " + partnerId);
        }
        return partner;
    }

    private ConsentDecision evaluateConsentFailClosed(
            PartnerContext partner,
            TokenService.TokenRecord token) {
        try {
            ConsentDecision decision = consentGate.evaluate(new ConsentCheckRequest(
                    token.tenantId(),
                    token.driverRef(),
                    partner.partnerId(),
                    ConsentPurpose.ROAMING_TOKEN_SYNC));
            return decision != null
                    ? decision
                    : ConsentDecision.deny("PDP_UNAVAILABLE_FAIL_CLOSED", "Consent gate returned null");
        } catch (Exception ex) {
            log.warn("Consent gate threw {} during token push; failing closed", ex.getClass().getSimpleName());
            return ConsentDecision.deny("PDP_UNAVAILABLE_FAIL_CLOSED", "Consent gate unavailable; failing closed");
        }
    }

    public enum PushStatus {
        PUSHED,
        SKIPPED_EMAID,
        SKIPPED_NON_PUSHABLE,
        DENIED_CONSENT
    }

    public record TokenPushOutcome(
            PushStatus status,
            String partnerId,
            String tokenUid,
            String reason,
            OutboundOcpiDtos.TokenPushResult pushResult) {

        public boolean wasPushed() {
            return status == PushStatus.PUSHED;
        }

        public static TokenPushOutcome pushed(OutboundOcpiDtos.TokenPushResult result) {
            return new TokenPushOutcome(
                    PushStatus.PUSHED,
                    result.partnerId(),
                    result.tokenUid(),
                    result.statusMessage(),
                    result);
        }

        public static TokenPushOutcome skipped(
                PushStatus status,
                String partnerId,
                String tokenUid,
                String reason) {
            return new TokenPushOutcome(status, partnerId, tokenUid, reason, null);
        }
    }
}
