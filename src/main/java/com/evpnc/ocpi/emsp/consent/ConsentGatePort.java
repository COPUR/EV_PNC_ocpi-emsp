package com.evpnc.ocpi.emsp.consent;

/**
 * Port for the fail-closed Roaming Consent Gate (RC-GATE-001, RC-GATE-002, RC-GATE-003).
 */
public interface ConsentGatePort {

    ConsentDecision evaluate(ConsentCheckRequest request);
}
