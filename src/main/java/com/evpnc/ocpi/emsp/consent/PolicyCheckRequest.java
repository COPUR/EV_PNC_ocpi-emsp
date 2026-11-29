package com.evpnc.ocpi.emsp.consent;

/**
 * Input context for evaluating the authorization policy hook.
 */
public record PolicyCheckRequest(
        String tenantId,
        String driverRef,
        String countryCode,
        String partyId,
        String tokenUid,
        String locationId) {
}
