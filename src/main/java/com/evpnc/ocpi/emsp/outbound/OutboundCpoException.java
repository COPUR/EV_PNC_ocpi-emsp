package com.evpnc.ocpi.emsp.outbound;

/**
 * Exception raised when an outbound OCPI call to a CPO partner fails or is blocked by circuit breaker.
 */
public class OutboundCpoException extends RuntimeException {

    private final String partnerId;
    private final String operation;
    private final int httpStatus;
    private final int ocpiStatusCode;
    private final boolean retryable;
    private final boolean circuitOpen;

    public OutboundCpoException(
            String partnerId,
            String operation,
            int httpStatus,
            int ocpiStatusCode,
            boolean retryable,
            boolean circuitOpen,
            String message,
            Throwable cause) {
        super(message, cause);
        this.partnerId = partnerId;
        this.operation = operation;
        this.httpStatus = httpStatus;
        this.ocpiStatusCode = ocpiStatusCode;
        this.retryable = retryable;
        this.circuitOpen = circuitOpen;
    }

    public String getPartnerId() {
        return partnerId;
    }

    public String getOperation() {
        return operation;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public int getOcpiStatusCode() {
        return ocpiStatusCode;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public boolean isCircuitOpen() {
        return circuitOpen;
    }

    public static OutboundCpoException retryableHttp(
            String partnerId,
            String operation,
            int httpStatus,
            int ocpiStatusCode,
            String message,
            Throwable cause) {
        return new OutboundCpoException(
                partnerId, operation, httpStatus, ocpiStatusCode, true, false, message, cause);
    }

    public static OutboundCpoException nonRetryableHttp(
            String partnerId,
            String operation,
            int httpStatus,
            int ocpiStatusCode,
            String message,
            Throwable cause) {
        return new OutboundCpoException(
                partnerId, operation, httpStatus, ocpiStatusCode, false, false, message, cause);
    }

    public static OutboundCpoException transportFailure(
            String partnerId,
            String operation,
            String message,
            Throwable cause) {
        return new OutboundCpoException(
                partnerId, operation, 0, 0, true, false, message, cause);
    }

    public static OutboundCpoException protocolError(
            String partnerId,
            String operation,
            int httpStatus,
            int ocpiStatusCode,
            String message,
            boolean retryable) {
        return new OutboundCpoException(
                partnerId, operation, httpStatus, ocpiStatusCode, retryable, false, message, null);
    }

    public static OutboundCpoException circuitOpen(
            String partnerId,
            String operation,
            Throwable cause) {
        return new OutboundCpoException(
                partnerId,
                operation,
                0,
                0,
                false,
                true,
                "Circuit breaker is OPEN for partner " + partnerId + " during " + operation,
                cause);
    }
}
