package com.evpnc.ocpi.emsp.shared;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

/**
 * Standard OCPI 2.2.1 response envelope.
 *
 * @param <T> payload type
 */
public record OcpiResponse<T>(
        T data,
        @JsonProperty("status_code") int statusCode,
        @JsonProperty("status_message") String statusMessage,
        Instant timestamp) {

    public static <T> OcpiResponse<T> ok(T data, Instant timestamp) {
        return new OcpiResponse<>(data, OcpiStatusCode.SUCCESS, "Success", timestamp);
    }

    public static <T> OcpiResponse<T> ok(T data, String message, Instant timestamp) {
        return new OcpiResponse<>(data, OcpiStatusCode.SUCCESS, message, timestamp);
    }

    public static <T> OcpiResponse<T> error(int statusCode, String message, Instant timestamp) {
        return new OcpiResponse<>(null, statusCode, message, timestamp);
    }
}
