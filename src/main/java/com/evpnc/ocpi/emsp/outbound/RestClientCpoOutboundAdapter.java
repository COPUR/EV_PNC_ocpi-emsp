package com.evpnc.ocpi.emsp.outbound;

import com.evpnc.ocpi.emsp.modules.tokens.TokenDto;
import com.evpnc.ocpi.emsp.shared.CorrelationContext;
import com.evpnc.ocpi.emsp.shared.OcpiStatusCode;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Outbound OCPI 2.2.1 adapter backed by Spring {@link RestClient} and per-partner Resilience4j
 * {@link CircuitBreaker} and {@link Retry} instances.
 */
@Component
public class RestClientCpoOutboundAdapter implements CpoOutboundPort {

    private static final Logger log = LoggerFactory.getLogger(RestClientCpoOutboundAdapter.class);
    private static final int HTTP_TOO_MANY_REQUESTS = 429;
    private static final int HTTP_SERVER_ERROR_MIN = 500;
    private static final int OCPI_SERVER_ERROR_MIN = 3000;
    private static final int OCPI_SERVER_ERROR_MAX = 3999;

    private final RestClient restClient;
    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final RetryRegistry retryRegistry;
    private final ObjectMapper objectMapper;

    public RestClientCpoOutboundAdapter(
            @Qualifier(CpoOutboundConfiguration.CPO_REST_CLIENT_BEAN) RestClient restClient,
            @Qualifier(CpoOutboundConfiguration.CPO_CIRCUIT_BREAKER_REGISTRY_BEAN)
            CircuitBreakerRegistry circuitBreakerRegistry,
            @Qualifier(CpoOutboundConfiguration.CPO_RETRY_REGISTRY_BEAN) RetryRegistry retryRegistry,
            ObjectMapper objectMapper) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.circuitBreakerRegistry = Objects.requireNonNull(
                circuitBreakerRegistry, "circuitBreakerRegistry must not be null");
        this.retryRegistry = Objects.requireNonNull(retryRegistry, "retryRegistry must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public OutboundOcpiDtos.CommandResponseDto dispatchStartSession(
            CpoEndpointTarget target,
            OutboundOcpiDtos.StartSessionRequest request,
            String correlationId,
            String traceparent) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(request, "request must not be null");
        URI uri = UriComponentsBuilder.fromUriString(target.baseUrl())
                .pathSegment("commands", "START_SESSION")
                .build()
                .encode()
                .toUri();
        return dispatchCommand(target, "START_SESSION", uri, request, correlationId, traceparent);
    }

    @Override
    public OutboundOcpiDtos.CommandResponseDto dispatchStopSession(
            CpoEndpointTarget target,
            OutboundOcpiDtos.StopSessionRequest request,
            String correlationId,
            String traceparent) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(request, "request must not be null");
        URI uri = UriComponentsBuilder.fromUriString(target.baseUrl())
                .pathSegment("commands", "STOP_SESSION")
                .build()
                .encode()
                .toUri();
        return dispatchCommand(target, "STOP_SESSION", uri, request, correlationId, traceparent);
    }

    @Override
    public OutboundOcpiDtos.TokenPushResult pushTokenPut(
            CpoEndpointTarget target,
            TokenDto token,
            String correlationId,
            String traceparent) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(token, "token must not be null");
        if (token.uid() == null || token.uid().isBlank()) {
            throw new IllegalArgumentException("token.uid must not be blank");
        }
        String normCountry = requireNonBlank(token.countryCode(), "token.countryCode").toUpperCase(Locale.ROOT);
        String normParty = requireNonBlank(token.partyId(), "token.partyId").toUpperCase(Locale.ROOT);
        URI uri = UriComponentsBuilder.fromUriString(target.baseUrl())
                .pathSegment("tokens", normCountry, normParty, token.uid())
                .build()
                .encode()
                .toUri();
        String operation = "TOKEN_PUT";
        return executeWithResilience(target, operation, () -> {
            OcpiEnvelope envelope = exchangeJson(
                    target, HttpMethod.PUT, uri, token, operation, correlationId, traceparent);
            return new OutboundOcpiDtos.TokenPushResult(
                    target.partnerId(),
                    token.uid(),
                    HttpMethod.PUT.name(),
                    envelope.statusCode(),
                    envelope.statusMessage());
        });
    }

    @Override
    public OutboundOcpiDtos.TokenPushResult pushTokenPatch(
            CpoEndpointTarget target,
            String countryCode,
            String partyId,
            String tokenUid,
            OutboundOcpiDtos.TokenPatchRequest patch,
            String correlationId,
            String traceparent) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(patch, "patch must not be null");
        String normCountry = requireNonBlank(countryCode, "countryCode").toUpperCase(Locale.ROOT);
        String normParty = requireNonBlank(partyId, "partyId").toUpperCase(Locale.ROOT);
        String uid = requireNonBlank(tokenUid, "tokenUid");
        URI uri = UriComponentsBuilder.fromUriString(target.baseUrl())
                .pathSegment("tokens", normCountry, normParty, uid)
                .build()
                .encode()
                .toUri();
        String operation = "TOKEN_PATCH";
        return executeWithResilience(target, operation, () -> {
            OcpiEnvelope envelope = exchangeJson(
                    target, HttpMethod.PATCH, uri, patch, operation, correlationId, traceparent);
            return new OutboundOcpiDtos.TokenPushResult(
                    target.partnerId(),
                    uid,
                    HttpMethod.PATCH.name(),
                    envelope.statusCode(),
                    envelope.statusMessage());
        });
    }

    private OutboundOcpiDtos.CommandResponseDto dispatchCommand(
            CpoEndpointTarget target,
            String commandType,
            URI uri,
            Object payload,
            String correlationId,
            String traceparent) {
        String operation = "COMMAND_" + commandType;
        return executeWithResilience(target, operation, () -> {
            OcpiEnvelope envelope = exchangeJson(
                    target, HttpMethod.POST, uri, payload, operation, correlationId, traceparent);
            JsonNode data = envelope.data();
            if (data == null || data.isNull()) {
                throw OutboundCpoException.protocolError(
                        target.partnerId(),
                        operation,
                        envelope.httpStatus(),
                        envelope.statusCode(),
                        "CPO command response missing data payload",
                        false);
            }
            OutboundOcpiDtos.CommandResponseDto response;
            try {
                response = objectMapper.treeToValue(
                        data, OutboundOcpiDtos.CommandResponseDto.class);
            } catch (RuntimeException ex) {
                throw OutboundCpoException.protocolError(
                        target.partnerId(),
                        operation,
                        envelope.httpStatus(),
                        envelope.statusCode(),
                        "Unparseable CPO command response data payload",
                        false);
            }
            if (response == null || response.result() == null || response.result().isBlank()) {
                throw OutboundCpoException.protocolError(
                        target.partnerId(),
                        operation,
                        envelope.httpStatus(),
                        envelope.statusCode(),
                        "CPO command response missing result field",
                        false);
            }
            return response;
        });
    }

    private <T> T executeWithResilience(
            CpoEndpointTarget target,
            String operation,
            Supplier<T> supplier) {
        String instance = instanceName(target.partnerId());
        CircuitBreaker circuitBreaker = circuitBreakerRegistry.circuitBreaker(instance);
        Retry retry = retryRegistry.retry(instance);
        Supplier<T> decorated = Retry.decorateSupplier(
                retry,
                CircuitBreaker.decorateSupplier(circuitBreaker, supplier));
        try {
            return decorated.get();
        } catch (CallNotPermittedException ex) {
            log.warn("Outbound CPO call blocked by open circuit breaker: partner={}, op={}",
                    target.partnerId(), operation);
            throw OutboundCpoException.circuitOpen(target.partnerId(), operation, ex);
        }
    }

    private OcpiEnvelope exchangeJson(
            CpoEndpointTarget target,
            HttpMethod method,
            URI uri,
            Object payload,
            String operation,
            String correlationId,
            String traceparent) {
        String requestJson = objectMapper.writeValueAsString(payload);
        String resolvedCorrelation = resolveNonBlank(correlationId, UUID.randomUUID().toString());
        String resolvedTraceparent = resolveNonBlank(traceparent, defaultTraceparent());
        String requestId = UUID.randomUUID().toString();

        try {
            ResponseEntity<String> response = restClient.method(method)
                    .uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, target.authorizationHeaderValue())
                    .header(CorrelationContext.HEADER_REQUEST_ID, requestId)
                    .header(CorrelationContext.HEADER_CORRELATION_ID, resolvedCorrelation)
                    .header(CorrelationContext.HEADER_TRACEPARENT, resolvedTraceparent)
                    .body(requestJson)
                    .retrieve()
                    .toEntity(String.class);

            int httpStatus = response.getStatusCode().value();
            return parseAndValidateEnvelope(target.partnerId(), operation, httpStatus, response.getBody());
        } catch (RestClientResponseException ex) {
            int httpStatus = ex.getStatusCode().value();
            int ocpiCode = extractOcpiStatusCodeQuietly(ex.getResponseBodyAsString());
            String message = "CPO HTTP " + httpStatus + " during " + operation;
            if (isRetryableHttpStatus(httpStatus)) {
                log.warn("Retryable CPO HTTP failure: partner={}, op={}, status={}",
                        target.partnerId(), operation, httpStatus);
                throw OutboundCpoException.retryableHttp(
                        target.partnerId(), operation, httpStatus, ocpiCode, message, ex);
            }
            throw OutboundCpoException.nonRetryableHttp(
                    target.partnerId(), operation, httpStatus, ocpiCode, message, ex);
        } catch (ResourceAccessException ex) {
            log.warn("CPO transport failure: partner={}, op={}, error={}",
                    target.partnerId(), operation, ex.getClass().getSimpleName());
            throw OutboundCpoException.transportFailure(
                    target.partnerId(), operation, "CPO transport failure during " + operation, ex);
        } catch (RestClientException ex) {
            throw OutboundCpoException.transportFailure(
                    target.partnerId(), operation, "CPO client failure during " + operation, ex);
        }
    }

    private OcpiEnvelope parseAndValidateEnvelope(
            String partnerId,
            String operation,
            int httpStatus,
            String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            throw OutboundCpoException.protocolError(
                    partnerId,
                    operation,
                    httpStatus,
                    0,
                    "Empty OCPI response body from CPO during " + operation,
                    true);
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (RuntimeException ex) {
            throw OutboundCpoException.protocolError(
                    partnerId,
                    operation,
                    httpStatus,
                    0,
                    "Unparseable OCPI response body from CPO during " + operation,
                    false);
        }
        JsonNode statusCodeNode = root.get("status_code");
        if (statusCodeNode == null || !statusCodeNode.isIntegralNumber()) {
            throw OutboundCpoException.protocolError(
                    partnerId,
                    operation,
                    httpStatus,
                    0,
                    "Missing status_code in OCPI response envelope from CPO",
                    false);
        }
        int ocpiStatusCode = statusCodeNode.asInt();
        JsonNode msgNode = root.get("status_message");
        String statusMessage = (msgNode != null && !msgNode.isNull()) ? msgNode.asString() : "";
        if (ocpiStatusCode != OcpiStatusCode.SUCCESS) {
            boolean retryable = ocpiStatusCode >= OCPI_SERVER_ERROR_MIN
                    && ocpiStatusCode <= OCPI_SERVER_ERROR_MAX;
            throw OutboundCpoException.protocolError(
                    partnerId,
                    operation,
                    httpStatus,
                    ocpiStatusCode,
                    "CPO returned OCPI status_code " + ocpiStatusCode
                            + (statusMessage.isBlank() ? "" : ": " + statusMessage),
                    retryable);
        }
        return new OcpiEnvelope(httpStatus, ocpiStatusCode, statusMessage, root.get("data"));
    }

    private int extractOcpiStatusCodeQuietly(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return 0;
        }
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode node = root.get("status_code");
            return (node != null && node.isIntegralNumber()) ? node.asInt() : 0;
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    private static boolean isRetryableHttpStatus(int httpStatus) {
        return httpStatus >= HTTP_SERVER_ERROR_MIN || httpStatus == HTTP_TOO_MANY_REQUESTS;
    }

    public static String instanceName(String partnerId) {
        return "cpo-" + partnerId;
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static String resolveNonBlank(String value, String fallback) {
        return (value != null && !value.isBlank()) ? value.trim() : fallback;
    }

    private static String defaultTraceparent() {
        String hex32 = UUID.randomUUID().toString().replace("-", "");
        String hex16 = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return "00-" + hex32 + "-" + hex16 + "-01";
    }

    private record OcpiEnvelope(
            int httpStatus,
            int statusCode,
            String statusMessage,
            JsonNode data) {
    }
}
