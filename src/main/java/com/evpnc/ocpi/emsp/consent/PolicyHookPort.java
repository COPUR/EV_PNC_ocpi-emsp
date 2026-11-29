package com.evpnc.ocpi.emsp.consent;

/**
 * Port for driver/roaming policy checks evaluated during real-time authorization.
 */
public interface PolicyHookPort {

    PolicyDecision evaluate(PolicyCheckRequest request);
}
