package com.evpnc.ocpi.emsp.security;

/**
 * Authenticated OCPI partner identity bound to the current request.
 */
public record PartnerContext(
        String partnerId,
        String tenantId,
        String countryCode,
        String partyId,
        PartnerRole role,
        String businessName,
        String partnerUrl,
        CredentialTokenType tokenType,
        CredentialState state) {

    public boolean matchesParty(String reqCountryCode, String reqPartyId) {
        return countryCode.equalsIgnoreCase(reqCountryCode)
                && partyId.equalsIgnoreCase(reqPartyId);
    }
}
