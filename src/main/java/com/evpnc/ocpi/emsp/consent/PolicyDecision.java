package com.evpnc.ocpi.emsp.consent;

/**
 * Outcome of the eMSP authorization policy hook.
 */
public record PolicyDecision(
        boolean allowed,
        String ocpiAllowedStatus,
        String reason) {

    public static PolicyDecision allow() {
        return new PolicyDecision(true, "ALLOWED", "Policy check passed");
    }

    public static PolicyDecision deny(String ocpiAllowedStatus, String reason) {
        return new PolicyDecision(false, ocpiAllowedStatus, reason);
    }
}
