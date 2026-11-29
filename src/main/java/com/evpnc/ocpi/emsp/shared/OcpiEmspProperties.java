package com.evpnc.ocpi.emsp.shared;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Externalized configuration properties for the OCPI eMSP server.
 */
@ConfigurationProperties(prefix = "ocpi")
public record OcpiEmspProperties(
        EmspConfig emsp,
        ConsentConfig consent) {

    public OcpiEmspProperties {
        if (emsp == null) {
            emsp = new EmspConfig("TR", "EVP", "EV_PNC eMSP", "https://ocpi.evpnc.example");
        }
        if (consent == null) {
            consent = new ConsentConfig(900L);
        }
    }

    public record EmspConfig(
            String countryCode,
            String partyId,
            String businessName,
            String baseUrl) {
    }

    public record ConsentConfig(long cacheMaxAgeSeconds) {
    }
}
