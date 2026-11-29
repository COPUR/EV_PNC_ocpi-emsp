package com.evpnc.ocpi.emsp.shared;

import java.net.URI;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Utility builders for standard OCPI functional ServerResponse replies.
 */
public final class RouterResponses {

    private RouterResponses() {
    }

    public static <T> ServerResponse ok(ServerRequest request, T data, Instant timestamp) {
        return withCorrelationHeaders(ServerResponse.ok(), request)
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcpiResponse.ok(data, timestamp));
    }

    public static <T> ServerResponse created(ServerRequest request, URI location, T data, Instant timestamp) {
        return withCorrelationHeaders(ServerResponse.created(location), request)
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcpiResponse.ok(data, timestamp));
    }

    public static <T> ServerResponse status(
            HttpStatus status,
            ServerRequest request,
            T data,
            String message,
            Instant timestamp) {
        return withCorrelationHeaders(ServerResponse.status(status), request)
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcpiResponse.ok(data, message, timestamp));
    }

    private static ServerResponse.BodyBuilder withCorrelationHeaders(
            ServerResponse.BodyBuilder builder,
            ServerRequest request) {
        return builder
                .header(CorrelationContext.HEADER_REQUEST_ID, CorrelationContext.requestId(request))
                .header(CorrelationContext.HEADER_CORRELATION_ID, CorrelationContext.correlationId(request));
    }
}
