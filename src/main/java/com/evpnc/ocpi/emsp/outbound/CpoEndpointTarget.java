package com.evpnc.ocpi.emsp.outbound;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Target CPO endpoint coordinates and outbound credential token for OCPI 2.2.1 calls.
 */
public record CpoEndpointTarget(
        String partnerId,
        String baseUrl,
        String outboundToken,
        boolean base64EncodeToken) {

    public CpoEndpointTarget {
        if (partnerId == null || partnerId.isBlank()) {
            throw new IllegalArgumentException("partnerId must not be blank");
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("baseUrl must not be blank");
        }
        if (outboundToken == null || outboundToken.isBlank()) {
            throw new IllegalArgumentException("outboundToken must not be blank");
        }
        partnerId = partnerId.trim();
        baseUrl = stripTrailingSlashes(baseUrl.trim());
        outboundToken = outboundToken.trim();
    }

    /**
     * Creates a target using OCPI 2.2.1 standard Base64-encoded Token authorization.
     */
    public static CpoEndpointTarget of(String partnerId, String baseUrl, String outboundToken) {
        return new CpoEndpointTarget(partnerId, baseUrl, outboundToken, true);
    }

    public String authorizationHeaderValue() {
        String encoded = base64EncodeToken
                ? Base64.getEncoder().encodeToString(outboundToken.getBytes(StandardCharsets.UTF_8))
                : outboundToken;
        return "Token " + encoded;
    }

    @Override
    public String toString() {
        return "CpoEndpointTarget[partnerId=" + partnerId
                + ", baseUrl=" + baseUrl
                + ", outboundToken=REDACTED"
                + ", base64EncodeToken=" + base64EncodeToken + "]";
    }

    private static String stripTrailingSlashes(String url) {
        int end = url.length();
        while (end > 0 && url.charAt(end - 1) == '/') {
            end--;
        }
        if (end == 0) {
            throw new IllegalArgumentException("baseUrl must contain a valid base path");
        }
        return url.substring(0, end);
    }
}
