package com.evpnc.ocpi.emsp.consent;

/**
 * Result of evaluating the fail-closed Consent Gate.
 */
public record ConsentDecision(
        boolean permitted,
        boolean failClosed,
        String reasonCode,
        String reasonDetail,
        String grantId) {

    public static ConsentDecision permit(String grantId) {
        return new ConsentDecision(
                true,
                false,
                "GRANT_AND_SAFEGUARD_VALID",
                "Active roaming consent grant and KVKK safeguard verified",
                grantId);
    }

    public static ConsentDecision deny(String reasonCode, String reasonDetail) {
        return new ConsentDecision(false, true, reasonCode, reasonDetail, null);
    }
}
