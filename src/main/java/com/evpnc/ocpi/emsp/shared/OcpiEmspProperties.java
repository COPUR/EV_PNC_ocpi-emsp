package com.evpnc.ocpi.emsp.shared;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Externalized configuration properties for the OCPI eMSP server.
 */
@ConfigurationProperties(prefix = "ocpi")
public record OcpiEmspProperties(
        EmspConfig emsp,
        ConsentConfig consent,
        OutboundConfig outbound) {

    public OcpiEmspProperties {
        if (emsp == null) {
            emsp = new EmspConfig("TR", "EVP", "EV_PNC eMSP", "https://ocpi.evpnc.example");
        }
        if (consent == null) {
            consent = new ConsentConfig(900L);
        }
        if (outbound == null) {
            outbound = OutboundConfig.defaults();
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

    public record OutboundConfig(
            long connectTimeoutMs,
            long readTimeoutMs,
            int retryMaxAttempts,
            long retryWaitDurationMs,
            int circuitBreakerSlidingWindowSize,
            int circuitBreakerMinimumNumberOfCalls,
            float circuitBreakerFailureRateThreshold,
            long circuitBreakerWaitDurationInOpenStateMs,
            int circuitBreakerPermittedCallsInHalfOpenState) {

        public OutboundConfig {
            if (connectTimeoutMs <= 0L) {
                connectTimeoutMs = 3000L;
            }
            if (readTimeoutMs <= 0L) {
                readTimeoutMs = 5000L;
            }
            if (retryMaxAttempts <= 0) {
                retryMaxAttempts = 3;
            }
            if (retryWaitDurationMs <= 0L) {
                retryWaitDurationMs = 200L;
            }
            if (circuitBreakerSlidingWindowSize <= 0) {
                circuitBreakerSlidingWindowSize = 10;
            }
            if (circuitBreakerMinimumNumberOfCalls <= 0) {
                circuitBreakerMinimumNumberOfCalls = 5;
            }
            if (circuitBreakerFailureRateThreshold <= 0.0f || circuitBreakerFailureRateThreshold > 100.0f) {
                circuitBreakerFailureRateThreshold = 50.0f;
            }
            if (circuitBreakerWaitDurationInOpenStateMs <= 0L) {
                circuitBreakerWaitDurationInOpenStateMs = 30000L;
            }
            if (circuitBreakerPermittedCallsInHalfOpenState <= 0) {
                circuitBreakerPermittedCallsInHalfOpenState = 3;
            }
        }

        public static OutboundConfig defaults() {
            return new OutboundConfig(3000L, 5000L, 3, 200L, 10, 5, 50.0f, 30000L, 3);
        }
    }
}
