package com.evpnc.ocpi.emsp.shared;

import java.time.Clock;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.ServerResponse;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Translates OCPI and unexpected exceptions into standard OCPI envelopes without leaking stack traces.
 */
@RestControllerAdvice
public class OcpiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(OcpiExceptionHandler.class);

    private final Clock clock;

    public OcpiExceptionHandler(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @ExceptionHandler(OcpiException.class)
    public ResponseEntity<OcpiResponse<Void>> handleOcpiException(OcpiException ex) {
        return ResponseEntity.status(ex.getHttpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcpiResponse.error(ex.getOcpiStatusCode(), ex.getMessage(), clock.instant()));
    }

    @ExceptionHandler({
            IllegalArgumentException.class,
            HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class
    })
    public ResponseEntity<OcpiResponse<Void>> handleBadRequest(Exception ex) {
        String message = ex instanceof HttpMessageNotReadableException
                ? "Malformed or unreadable OCPI JSON payload"
                : safeMessage(ex.getMessage(), "Invalid OCPI request parameters");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcpiResponse.error(OcpiStatusCode.INVALID_PARAMETERS, message, clock.instant()));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<OcpiResponse<Void>> handleNotFound(NoResourceFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcpiResponse.error(
                        OcpiStatusCode.CLIENT_ERROR,
                        "OCPI endpoint not found",
                        clock.instant()));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<OcpiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcpiResponse.error(
                        OcpiStatusCode.CLIENT_ERROR,
                        "HTTP method not supported",
                        clock.instant()));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<OcpiResponse<Void>> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcpiResponse.error(
                        OcpiStatusCode.INVALID_PARAMETERS,
                        "Unsupported media type",
                        clock.instant()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<OcpiResponse<Void>> handleUnexpected(Exception ex) {
        log.error("Unhandled exception at OCPI boundary: {}", ex.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcpiResponse.error(
                        OcpiStatusCode.SERVER_ERROR,
                        "Internal server error",
                        clock.instant()));
    }

    /**
     * Filter applied to RouterFunction routes so exceptions thrown from functional handlers
     * produce the exact same sanitized OCPI error envelope as RestControllerAdvice.
     */
    public HandlerFilterFunction<ServerResponse, ServerResponse> errorFilter() {
        return (request, next) -> {
            try {
                return next.handle(request);
            } catch (OcpiException ex) {
                return toServerResponse(handleOcpiException(ex));
            } catch (IllegalArgumentException | HttpMessageNotReadableException
                     | MissingServletRequestParameterException ex) {
                return toServerResponse(handleBadRequest(ex));
            } catch (HttpMediaTypeNotSupportedException ex) {
                return toServerResponse(handleUnsupportedMediaType(ex));
            } catch (Exception ex) {
                return toServerResponse(handleUnexpected(ex));
            }
        };
    }

    private ServerResponse toServerResponse(ResponseEntity<OcpiResponse<Void>> entity) {
        return ServerResponse.status(entity.getStatusCode())
                .contentType(MediaType.APPLICATION_JSON)
                .body(entity.getBody());
    }

    private static String safeMessage(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return raw;
    }
}
