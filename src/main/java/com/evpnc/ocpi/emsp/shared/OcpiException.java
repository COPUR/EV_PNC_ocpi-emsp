package com.evpnc.ocpi.emsp.shared;

import org.springframework.http.HttpStatus;

/**
 * Domain and OCPI protocol exception carrying HTTP status and OCPI status code.
 */
public class OcpiException extends RuntimeException {

    private final HttpStatus httpStatus;
    private final int ocpiStatusCode;

    public OcpiException(HttpStatus httpStatus, int ocpiStatusCode, String message) {
        super(message);
        this.httpStatus = httpStatus;
        this.ocpiStatusCode = ocpiStatusCode;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public int getOcpiStatusCode() {
        return ocpiStatusCode;
    }

    public static OcpiException badRequest(String message) {
        return new OcpiException(HttpStatus.BAD_REQUEST, OcpiStatusCode.INVALID_PARAMETERS, message);
    }

    public static OcpiException unauthorized(String message) {
        return new OcpiException(HttpStatus.UNAUTHORIZED, OcpiStatusCode.CREDENTIALS_ERROR, message);
    }

    public static OcpiException forbidden(String message) {
        return new OcpiException(HttpStatus.FORBIDDEN, OcpiStatusCode.CREDENTIALS_ERROR, message);
    }

    public static OcpiException notFound(int ocpiStatusCode, String message) {
        return new OcpiException(HttpStatus.NOT_FOUND, ocpiStatusCode, message);
    }

    public static OcpiException conflict(String message) {
        return new OcpiException(HttpStatus.CONFLICT, OcpiStatusCode.CLIENT_ERROR, message);
    }
}
