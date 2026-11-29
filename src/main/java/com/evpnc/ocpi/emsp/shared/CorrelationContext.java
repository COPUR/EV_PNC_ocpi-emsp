package com.evpnc.ocpi.emsp.shared;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * Extracts or generates correlation and trace identifiers for OCPI and CloudEvents propagation.
 */
public final class CorrelationContext {

    public static final String HEADER_REQUEST_ID = "X-Request-ID";
    public static final String HEADER_CORRELATION_ID = "X-Correlation-ID";
    public static final String HEADER_TRACEPARENT = "traceparent";

    private CorrelationContext() {
    }

    public static String correlationId(ServerRequest request) {
        String header = firstNonBlank(
                request.headers().firstHeader(HEADER_CORRELATION_ID),
                request.headers().firstHeader(HEADER_REQUEST_ID));
        return header != null ? header : UUID.randomUUID().toString();
    }

    public static String correlationId(HttpServletRequest request) {
        String header = firstNonBlank(
                request.getHeader(HEADER_CORRELATION_ID),
                request.getHeader(HEADER_REQUEST_ID));
        return header != null ? header : UUID.randomUUID().toString();
    }

    public static String requestId(ServerRequest request) {
        String header = request.headers().firstHeader(HEADER_REQUEST_ID);
        return (header != null && !header.isBlank()) ? header.trim() : UUID.randomUUID().toString();
    }

    public static String traceparent(ServerRequest request) {
        String header = request.headers().firstHeader(HEADER_TRACEPARENT);
        if (header != null && !header.isBlank()) {
            return header.trim();
        }
        String hex32 = UUID.randomUUID().toString().replace("-", "");
        String hex16 = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return "00-" + hex32 + "-" + hex16 + "-01";
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first.trim();
        }
        if (second != null && !second.isBlank()) {
            return second.trim();
        }
        return null;
    }
}
