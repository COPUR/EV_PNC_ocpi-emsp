package com.evpnc.ocpi.emsp.modules.authorize;

import com.evpnc.ocpi.emsp.consent.ConsentCheckRequest;
import com.evpnc.ocpi.emsp.consent.ConsentDecision;
import com.evpnc.ocpi.emsp.consent.ConsentGatePort;
import com.evpnc.ocpi.emsp.consent.ConsentPurpose;
import com.evpnc.ocpi.emsp.consent.PolicyCheckRequest;
import com.evpnc.ocpi.emsp.consent.PolicyDecision;
import com.evpnc.ocpi.emsp.consent.PolicyHookPort;
import com.evpnc.ocpi.emsp.modules.tokens.TokenService;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.shared.OcpiException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Real-time OCPI token authorization combining token validity, policy hook,
 * and the fail-closed Consent Gate (RC-GATE-002), minting {@code paymentId} on PERMIT.
 */
@Service
public class AuthorizeService {

    private static final Logger log = LoggerFactory.getLogger(AuthorizeService.class);

    private final TokenService tokenService;
    private final PolicyHookPort policyHook;
    private final ConsentGatePort consentGate;

    public AuthorizeService(
            TokenService tokenService,
            PolicyHookPort policyHook,
            ConsentGatePort consentGate) {
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService must not be null");
        this.policyHook = Objects.requireNonNull(policyHook, "policyHook must not be null");
        this.consentGate = Objects.requireNonNull(consentGate, "consentGate must not be null");
    }

    public AuthorizeDtos.AuthorizationInfoDto authorize(
            PartnerContext partner,
            String tokenUid,
            AuthorizeDtos.LocationReferencesDto locationRef) {
        if (tokenUid == null || tokenUid.isBlank()) {
            throw OcpiException.badRequest("Token uid is required for authorization");
        }

        Optional<TokenService.TokenRecord> found = tokenService.findByUidAndTenant(tokenUid, partner.tenantId());
        if (found.isEmpty()) {
            return deny("NOT_ALLOWED", null, locationRef, "Token not found for tenant");
        }

        TokenService.TokenRecord token = found.get();
        if (!token.valid() || "NEVER".equalsIgnoreCase(token.whitelist())) {
            return deny("BLOCKED", token, locationRef, "Token is invalid or revoked");
        }

        PolicyDecision policyDecision = evaluatePolicyFailClosed(
                partner,
                token,
                locationRef != null ? locationRef.locationId() : null);
        if (!policyDecision.allowed()) {
            return deny(policyDecision.ocpiAllowedStatus(), token, locationRef, policyDecision.reason());
        }

        ConsentDecision consentDecision = evaluateConsentFailClosed(partner, token);
        if (!consentDecision.permitted()) {
            return deny(
                    "NOT_ALLOWED",
                    token,
                    locationRef,
                    "Consent gate denied (" + consentDecision.reasonCode() + ")");
        }

        String paymentId = "pay_" + UUID.randomUUID();
        return new AuthorizeDtos.AuthorizationInfoDto(
                "ALLOWED",
                token.toDto(),
                locationRef,
                paymentId,
                new AuthorizeDtos.DisplayTextDto("en", "Authorized"));
    }

    private PolicyDecision evaluatePolicyFailClosed(
            PartnerContext partner,
            TokenService.TokenRecord token,
            String locationId) {
        try {
            PolicyDecision decision = policyHook.evaluate(new PolicyCheckRequest(
                    token.tenantId(),
                    token.driverRef(),
                    partner.countryCode(),
                    partner.partyId(),
                    token.tokenUid(),
                    locationId));
            return decision != null
                    ? decision
                    : PolicyDecision.deny("NOT_ALLOWED", "Policy hook returned null; failing closed");
        } catch (Exception ex) {
            log.warn("Policy hook failed closed due to {}", ex.getClass().getSimpleName());
            return PolicyDecision.deny("NOT_ALLOWED", "Policy check unavailable; failing closed");
        }
    }

    private ConsentDecision evaluateConsentFailClosed(
            PartnerContext partner,
            TokenService.TokenRecord token) {
        try {
            ConsentDecision decision = consentGate.evaluate(new ConsentCheckRequest(
                    token.tenantId(),
                    token.driverRef(),
                    partner.partnerId(),
                    ConsentPurpose.ROAMING_AUTHORIZATION));
            return decision != null
                    ? decision
                    : ConsentDecision.deny("PDP_UNAVAILABLE_FAIL_CLOSED", "Consent gate returned null");
        } catch (Exception ex) {
            log.warn("Consent gate threw {} during authorize; failing closed", ex.getClass().getSimpleName());
            return ConsentDecision.deny("PDP_UNAVAILABLE_FAIL_CLOSED", "Consent gate unavailable; failing closed");
        }
    }

    private static AuthorizeDtos.AuthorizationInfoDto deny(
            String allowedStatus,
            TokenService.TokenRecord token,
            AuthorizeDtos.LocationReferencesDto locationRef,
            String message) {
        return new AuthorizeDtos.AuthorizationInfoDto(
                allowedStatus,
                token != null ? token.toDto() : null,
                locationRef,
                null,
                new AuthorizeDtos.DisplayTextDto("en", message));
    }
}
