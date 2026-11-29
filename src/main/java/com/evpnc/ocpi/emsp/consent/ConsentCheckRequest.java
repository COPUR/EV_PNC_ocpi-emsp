package com.evpnc.ocpi.emsp.consent;

/**
 * Input context for evaluating the fail-closed Consent Gate (RC-GATE-001, RC-GATE-002).
 */
public record ConsentCheckRequest(
        String tenantId,
        String driverRef,
        String partnerId,
        ConsentPurpose purpose) {
}
