package com.evpnc.ocpi.emsp.support;

import com.evpnc.ocpi.emsp.modules.credentials.CredentialsService;
import com.evpnc.ocpi.emsp.security.PartnerRole;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

/**
 * Shared test fixture helpers for partner provisioning and OCPI header formatting.
 */
public final class OcpiTestFixtures {

    private OcpiTestFixtures() {
    }

    public static String uniqueId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    public static String uniquePartyId() {
        String raw = UUID.randomUUID().toString().replace("-", "").toUpperCase();
        return raw.substring(0, 3);
    }

    public static String tokenHeader(String token) {
        return "Token " + token;
    }

    public static String base64TokenHeader(String token) {
        String encoded = Base64.getEncoder().encodeToString(token.getBytes(StandardCharsets.UTF_8));
        return "Token " + encoded;
    }

    public static String provisionPartnerTokenA(
            CredentialsService credentialsService,
            String partnerId,
            String tenantId,
            String countryCode,
            String partyId) {
        return credentialsService.provisionTokenA(
                partnerId,
                tenantId,
                countryCode,
                partyId,
                PartnerRole.CPO,
                "Test CPO " + partyId,
                "https://cpo-" + partyId.toLowerCase() + ".example/ocpi/versions");
    }
}
