package com.evpnc.ocpi.emsp.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.evpnc.ocpi.emsp.modules.tokens.TokenDto;
import com.evpnc.ocpi.emsp.shared.CorrelationContext;
import com.evpnc.ocpi.emsp.shared.OcpiEmspProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class RestClientCpoOutboundAdapterTest {

    private static final String TEST_CPO_TOKEN = "test-cpo-token";
    private static final String EXPECTED_AUTH_HEADER = "Token "
            + Base64.getEncoder().encodeToString(TEST_CPO_TOKEN.getBytes(StandardCharsets.UTF_8));
    private static final String TRACEPARENT = "00-55555555555555555555555555555555-5555555555555555-01";

    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Test
    void dispatchesStartAndStopSessionWithOcpiAuthAndCorrelationHeaders() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientCpoOutboundAdapter adapter = newAdapter(builder.build(), fastConfig(3, 5, 5));

        CpoEndpointTarget target = CpoEndpointTarget.of(
                "cpo-alpha", "https://cpo.example/ocpi/2.2.1/", TEST_CPO_TOKEN);
        TokenDto token = new TokenDto(
                "TR", "EVP", "rfid-001", "RFID", "TREVP00001",
                "TR-RFID-1", "EV_PNC", true, "ALLOWED", "tr",
                Instant.parse("2026-12-03T10:00:00Z"));
        OutboundOcpiDtos.StartSessionRequest startReq = new OutboundOcpiDtos.StartSessionRequest(
                "https://ocpi.evpnc.example/ocpi/2.2.1/commands/START_SESSION/cmd_1",
                token,
                "loc-10",
                "evse-10",
                "1",
                "pay_001");

        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/START_SESSION"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, EXPECTED_AUTH_HEADER))
                .andExpect(header(CorrelationContext.HEADER_CORRELATION_ID, "corr-cmd-1"))
                .andExpect(header(CorrelationContext.HEADER_TRACEPARENT, TRACEPARENT))
                .andExpect(request -> assertThat(
                        request.getHeaders().getFirst(CorrelationContext.HEADER_REQUEST_ID)).isNotBlank())
                .andExpect(jsonPath("$.response_url").value(startReq.responseUrl()))
                .andExpect(jsonPath("$.location_id").value("loc-10"))
                .andExpect(jsonPath("$.evse_uid").value("evse-10"))
                .andExpect(jsonPath("$.authorization_reference").value("pay_001"))
                .andExpect(jsonPath("$.token.uid").value("rfid-001"))
                .andRespond(withSuccess("""
                        {
                          "data": {"result": "ACCEPTED", "timeout": 30},
                          "status_code": 1000,
                          "status_message": "Success",
                          "timestamp": "2026-12-03T10:00:01Z"
                        }
                        """, MediaType.APPLICATION_JSON));

        OutboundOcpiDtos.CommandResponseDto startResp = adapter.dispatchStartSession(
                target, startReq, "corr-cmd-1", TRACEPARENT);
        assertThat(startResp.result()).isEqualTo("ACCEPTED");
        assertThat(startResp.timeout()).isEqualTo(30);
        server.verify();
        server.reset();

        OutboundOcpiDtos.StopSessionRequest stopReq = new OutboundOcpiDtos.StopSessionRequest(
                "https://ocpi.evpnc.example/ocpi/2.2.1/commands/STOP_SESSION/cmd_2",
                "ses-99");
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, EXPECTED_AUTH_HEADER))
                .andExpect(request -> assertThat(
                        request.getHeaders().getFirst(CorrelationContext.HEADER_CORRELATION_ID)).isNotBlank())
                .andExpect(request -> assertThat(
                        request.getHeaders().getFirst(CorrelationContext.HEADER_TRACEPARENT)).startsWith("00-"))
                .andExpect(jsonPath("$.session_id").value("ses-99"))
                .andRespond(withSuccess("""
                        {
                          "data": {"result": "ACCEPTED", "timeout": 15},
                          "status_code": 1000,
                          "status_message": "Success",
                          "timestamp": "2026-12-03T10:05:00Z"
                        }
                        """, MediaType.APPLICATION_JSON));

        OutboundOcpiDtos.CommandResponseDto stopResp = adapter.dispatchStopSession(
                target, stopReq, " ", null);
        assertThat(stopResp.result()).isEqualTo("ACCEPTED");
        server.verify();
    }

    @Test
    void pushesActiveTokenPutAndRevocationPatch() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientCpoOutboundAdapter adapter = newAdapter(builder.build(), fastConfig(3, 5, 5));

        CpoEndpointTarget target = CpoEndpointTarget.of(
                "cpo-tok", "https://cpo.example/ocpi/2.2.1", TEST_CPO_TOKEN);
        Instant now = Instant.parse("2026-12-03T10:10:00Z");
        TokenDto token = new TokenDto(
                "TR", "EVP", "rfid-77", "RFID", "TREVP00077",
                "TR-77", "EV_PNC", true, "ALLOWED", "tr", now);

        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/tokens/TR/EVP/rfid-77"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(header(HttpHeaders.AUTHORIZATION, EXPECTED_AUTH_HEADER))
                .andExpect(jsonPath("$.uid").value("rfid-77"))
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.whitelist").value("ALLOWED"))
                .andRespond(withSuccess("""
                        {
                          "status_code": 1000,
                          "status_message": "Token stored",
                          "timestamp": "2026-12-03T10:10:01Z"
                        }
                        """, MediaType.APPLICATION_JSON));

        OutboundOcpiDtos.TokenPushResult putResult = adapter.pushTokenPut(
                target, token, "corr-put", TRACEPARENT);
        assertThat(putResult.method()).isEqualTo("PUT");
        assertThat(putResult.ocpiStatusCode()).isEqualTo(1000);
        assertThat(putResult.tokenUid()).isEqualTo("rfid-77");
        server.verify();
        server.reset();

        OutboundOcpiDtos.TokenPatchRequest patch = new OutboundOcpiDtos.TokenPatchRequest(
                false, "NEVER", now.plusSeconds(60));
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/tokens/TR/EVP/rfid-77"))
                .andExpect(method(HttpMethod.PATCH))
                .andExpect(header(HttpHeaders.AUTHORIZATION, EXPECTED_AUTH_HEADER))
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.whitelist").value("NEVER"))
                .andRespond(withSuccess("""
                        {
                          "status_code": 1000,
                          "status_message": "Token patched",
                          "timestamp": "2026-12-03T10:11:01Z"
                        }
                        """, MediaType.APPLICATION_JSON));

        OutboundOcpiDtos.TokenPushResult patchResult = adapter.pushTokenPatch(
                target, "tr", "evp", "rfid-77", patch, "corr-patch", TRACEPARENT);
        assertThat(patchResult.method()).isEqualTo("PATCH");
        assertThat(patchResult.ocpiStatusCode()).isEqualTo(1000);
        server.verify();
    }

    @Test
    void retriesTransient5xx429AndTransportErrorsWithoutTrippingCircuitBreaker() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OcpiEmspProperties.OutboundConfig cfg = fastConfig(3, 5, 5);
        CircuitBreakerRegistry cbRegistry = CpoOutboundConfiguration.createCircuitBreakerRegistry(cfg);
        RetryRegistry retryRegistry = CpoOutboundConfiguration.createRetryRegistry(cfg);
        RestClientCpoOutboundAdapter adapter = new RestClientCpoOutboundAdapter(
                builder.build(), cbRegistry, retryRegistry, objectMapper);

        CpoEndpointTarget target = CpoEndpointTarget.of(
                "cpo-flaky", "https://cpo.example/ocpi/2.2.1", TEST_CPO_TOKEN);
        OutboundOcpiDtos.StopSessionRequest stopReq = new OutboundOcpiDtos.StopSessionRequest(
                "https://ocpi.evpnc.example/ocpi/2.2.1/commands/STOP_SESSION/cmd_retry",
                "ses-retry");

        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "data": {"result": "ACCEPTED", "timeout": 10},
                          "status_code": 1000,
                          "status_message": "Success",
                          "timestamp": "2026-12-03T10:15:00Z"
                        }
                        """, MediaType.APPLICATION_JSON));

        OutboundOcpiDtos.CommandResponseDto response = adapter.dispatchStopSession(
                target, stopReq, "corr-retry", TRACEPARENT);
        assertThat(response.result()).isEqualTo("ACCEPTED");
        assertThat(cbRegistry.circuitBreaker(RestClientCpoOutboundAdapter.instanceName("cpo-flaky")).getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);
        server.verify();
        server.reset();

        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(request -> {
                    throw new IOException("Connection reset");
                });
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("""
                        {
                          "data": {"result": "ACCEPTED", "timeout": 10},
                          "status_code": 1000,
                          "status_message": "Recovered",
                          "timestamp": "2026-12-03T10:16:00Z"
                        }
                        """, MediaType.APPLICATION_JSON));

        OutboundOcpiDtos.CommandResponseDto recovered = adapter.dispatchStopSession(
                target, stopReq, "corr-io", TRACEPARENT);
        assertThat(recovered.result()).isEqualTo("ACCEPTED");
        server.verify();
    }

    @Test
    void doesNotRetryOrTripCircuitOn4xxClientError() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OcpiEmspProperties.OutboundConfig cfg = fastConfig(3, 2, 2);
        CircuitBreakerRegistry cbRegistry = CpoOutboundConfiguration.createCircuitBreakerRegistry(cfg);
        RetryRegistry retryRegistry = CpoOutboundConfiguration.createRetryRegistry(cfg);
        RestClientCpoOutboundAdapter adapter = new RestClientCpoOutboundAdapter(
                builder.build(), cbRegistry, retryRegistry, objectMapper);

        CpoEndpointTarget target = CpoEndpointTarget.of(
                "cpo-4xx", "https://cpo.example/ocpi/2.2.1", TEST_CPO_TOKEN);
        OutboundOcpiDtos.StopSessionRequest stopReq = new OutboundOcpiDtos.StopSessionRequest(
                "https://ocpi.evpnc.example/ocpi/2.2.1/commands/STOP_SESSION/cmd_400",
                "ses-bad");

        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {"status_code":2001,"status_message":"Invalid parameters"}
                                """));

        assertThatThrownBy(() -> adapter.dispatchStopSession(target, stopReq, "corr-400", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .satisfies(ex -> {
                    OutboundCpoException cpoEx = (OutboundCpoException) ex;
                    assertThat(cpoEx.getPartnerId()).isEqualTo("cpo-4xx");
                    assertThat(cpoEx.getOperation()).isEqualTo("COMMAND_STOP_SESSION");
                    assertThat(cpoEx.getHttpStatus()).isEqualTo(400);
                    assertThat(cpoEx.getOcpiStatusCode()).isEqualTo(2001);
                    assertThat(cpoEx.isRetryable()).isFalse();
                    assertThat(cpoEx.isCircuitOpen()).isFalse();
                });

        CircuitBreaker cb = cbRegistry.circuitBreaker(RestClientCpoOutboundAdapter.instanceName("cpo-4xx"));
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(cb.getMetrics().getNumberOfFailedCalls()).isZero();
        server.verify();
        server.reset();

        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("not-json"));

        assertThatThrownBy(() -> adapter.dispatchStopSession(target, stopReq, "corr-401", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .satisfies(ex -> {
                    OutboundCpoException cpoEx = (OutboundCpoException) ex;
                    assertThat(cpoEx.getHttpStatus()).isEqualTo(401);
                    assertThat(cpoEx.getOcpiStatusCode()).isZero();
                    assertThat(cpoEx.isRetryable()).isFalse();
                });
        server.verify();
    }

    @Test
    void handlesOcpiProtocolErrorsAndRetriesOnlyServerErrors() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClientCpoOutboundAdapter adapter = newAdapter(builder.build(), fastConfig(2, 5, 5));

        CpoEndpointTarget target = CpoEndpointTarget.of(
                "cpo-proto", "https://cpo.example/ocpi/2.2.1", TEST_CPO_TOKEN);
        OutboundOcpiDtos.StopSessionRequest stopReq = new OutboundOcpiDtos.StopSessionRequest(
                "https://ocpi.evpnc.example/ocpi/2.2.1/commands/STOP_SESSION/cmd_proto",
                "ses-proto");

        // OCPI 3000 server error is retried and recovers
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("""
                        {"status_code":3000,"status_message":"Temporary server error"}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("""
                        {"data":{"result":"ACCEPTED"},"status_code":1000}
                        """, MediaType.APPLICATION_JSON));
        assertThat(adapter.dispatchStopSession(target, stopReq, "c1", TRACEPARENT).result()).isEqualTo("ACCEPTED");
        server.verify();
        server.reset();

        // OCPI 2001 client error is non-retryable
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("""
                        {"status_code":2001,"status_message":""}
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> adapter.dispatchStopSession(target, stopReq, "c2", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .satisfies(ex -> {
                    OutboundCpoException cpoEx = (OutboundCpoException) ex;
                    assertThat(cpoEx.getOcpiStatusCode()).isEqualTo(2001);
                    assertThat(cpoEx.isRetryable()).isFalse();
                });
        server.verify();
        server.reset();

        // Empty body is retryable protocol error (fails after 2 attempts)
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> adapter.dispatchStopSession(target, stopReq, "c3", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .satisfies(ex -> assertThat(((OutboundCpoException) ex).isRetryable()).isTrue());
        server.verify();
        server.reset();

        // Unparseable JSON body is non-retryable
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("{broken", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> adapter.dispatchStopSession(target, stopReq, "c4", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .hasMessageContaining("Unparseable");
        server.verify();
        server.reset();

        // Missing status_code is non-retryable
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("{\"data\":{}}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> adapter.dispatchStopSession(target, stopReq, "c5", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .hasMessageContaining("Missing status_code");
        server.verify();
        server.reset();

        // Missing data payload on command response
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("{\"status_code\":1000}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> adapter.dispatchStopSession(target, stopReq, "c6", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .hasMessageContaining("missing data payload");
        server.verify();
        server.reset();

        // Missing result field on command response
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("{\"status_code\":1000,\"data\":{\"timeout\":10}}",
                        MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> adapter.dispatchStopSession(target, stopReq, "c7", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .hasMessageContaining("missing result field");
        server.verify();
        server.reset();

        // Unparseable data payload on command response
        server.expect(requestTo("https://cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("{\"status_code\":1000,\"data\":\"not-an-object\"}",
                        MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> adapter.dispatchStopSession(target, stopReq, "c8", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .hasMessageContaining("Unparseable CPO command response");
        server.verify();
    }

    @Test
    void wrapsGenericRestClientExceptionAsRetryableTransportFailure() {
        RestClient failingClient = RestClient.builder()
                .requestFactory((uri, httpMethod) -> {
                    throw new RestClientException("Simulated client error");
                })
                .build();
        RestClientCpoOutboundAdapter adapter = newAdapter(failingClient, fastConfig(1, 5, 5));
        CpoEndpointTarget target = CpoEndpointTarget.of(
                "cpo-rce", "https://cpo.example/ocpi/2.2.1", TEST_CPO_TOKEN);
        OutboundOcpiDtos.StopSessionRequest stopReq = new OutboundOcpiDtos.StopSessionRequest(
                "https://ocpi.evpnc.example/ocpi/2.2.1/commands/STOP_SESSION/cmd_rce", "ses-rce");

        assertThatThrownBy(() -> adapter.dispatchStopSession(target, stopReq, "c-rce", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .satisfies(ex -> {
                    OutboundCpoException cpoEx = (OutboundCpoException) ex;
                    assertThat(cpoEx.isRetryable()).isTrue();
                    assertThat(cpoEx.getHttpStatus()).isZero();
                });
    }

    @Test
    void opensCircuitBreakerPerPartnerAndIsolatesOtherPartners() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OcpiEmspProperties.OutboundConfig cfg = fastConfig(1, 2, 2);
        CircuitBreakerRegistry cbRegistry = CpoOutboundConfiguration.createCircuitBreakerRegistry(cfg);
        RetryRegistry retryRegistry = CpoOutboundConfiguration.createRetryRegistry(cfg);
        RestClientCpoOutboundAdapter adapter = new RestClientCpoOutboundAdapter(
                builder.build(), cbRegistry, retryRegistry, objectMapper);

        CpoEndpointTarget failingTarget = CpoEndpointTarget.of(
                "partner-down", "https://down-cpo.example/ocpi/2.2.1", TEST_CPO_TOKEN);
        CpoEndpointTarget healthyTarget = CpoEndpointTarget.of(
                "partner-healthy", "https://healthy-cpo.example/ocpi/2.2.1", TEST_CPO_TOKEN);
        OutboundOcpiDtos.StopSessionRequest stopReq = new OutboundOcpiDtos.StopSessionRequest(
                "https://ocpi.evpnc.example/ocpi/2.2.1/commands/STOP_SESSION/cmd_cb",
                "ses-cb");

        // Two 503 responses trip partner-down's circuit breaker (minCalls=2, window=2, threshold=50%)
        server.expect(requestTo("https://down-cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo("https://down-cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo("https://healthy-cpo.example/ocpi/2.2.1/commands/STOP_SESSION"))
                .andRespond(withSuccess("""
                        {
                          "data": {"result": "ACCEPTED", "timeout": 10},
                          "status_code": 1000,
                          "status_message": "Success",
                          "timestamp": "2026-12-03T10:20:00Z"
                        }
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.dispatchStopSession(failingTarget, stopReq, "corr-1", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class);
        assertThatThrownBy(() -> adapter.dispatchStopSession(failingTarget, stopReq, "corr-2", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class);

        assertThat(cbRegistry.circuitBreaker(RestClientCpoOutboundAdapter.instanceName("partner-down")).getState())
                .isEqualTo(CircuitBreaker.State.OPEN);

        // Third call to partner-down must short-circuit without making an HTTP call
        assertThatThrownBy(() -> adapter.dispatchStopSession(failingTarget, stopReq, "corr-3", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .satisfies(ex -> assertThat(((OutboundCpoException) ex).isCircuitOpen()).isTrue());

        // Healthy partner remains isolated and succeeds
        OutboundOcpiDtos.CommandResponseDto healthyResp = adapter.dispatchStopSession(
                healthyTarget, stopReq, "corr-4", TRACEPARENT);
        assertThat(healthyResp.result()).isEqualTo("ACCEPTED");
        server.verify();
    }

    @Test
    void validatesEndpointTargetTokenArgumentsAndPropertiesDefaults() {
        CpoEndpointTarget encodedTarget = CpoEndpointTarget.of(
                "cpo-sec", "https://cpo.example/ocpi/2.2.1/", "cpo-tok-val");
        assertThat(encodedTarget.baseUrl()).isEqualTo("https://cpo.example/ocpi/2.2.1");
        assertThat(encodedTarget.toString()).contains("REDACTED");
        assertThat(encodedTarget.toString()).doesNotContain("cpo-tok-val");

        CpoEndpointTarget rawTarget = new CpoEndpointTarget(
                "cpo-raw", "https://cpo.example/ocpi/2.2.1", "raw-tok", false);
        assertThat(rawTarget.authorizationHeaderValue()).isEqualTo("Token raw-tok");

        assertThatThrownBy(() -> CpoEndpointTarget.of(" ", "https://cpo.example", "tok"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CpoEndpointTarget.of("p", " ", "tok"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CpoEndpointTarget.of("p", "///", "tok"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CpoEndpointTarget.of("p", "https://cpo.example", " "))
                .isInstanceOf(IllegalArgumentException.class);

        RestClientCpoOutboundAdapter adapter = newAdapter(RestClient.builder().build(), fastConfig(1, 2, 2));
        TokenDto blankUidToken = new TokenDto(
                "TR", "EVP", " ", "RFID", "C1", null, "EV_PNC", true, "ALLOWED", "tr", Instant.now());
        assertThatThrownBy(() -> adapter.pushTokenPut(encodedTarget, blankUidToken, "c", TRACEPARENT))
                .isInstanceOf(IllegalArgumentException.class);
        OutboundOcpiDtos.TokenPatchRequest patch = new OutboundOcpiDtos.TokenPatchRequest(
                false, "NEVER", Instant.now());
        assertThatThrownBy(() -> adapter.pushTokenPatch(encodedTarget, " ", "EVP", "u1", patch, "c", TRACEPARENT))
                .isInstanceOf(IllegalArgumentException.class);

        OcpiEmspProperties defaulted = new OcpiEmspProperties(null, null, null);
        assertThat(defaulted.outbound().connectTimeoutMs()).isEqualTo(3000L);
        OcpiEmspProperties.OutboundConfig normalized = new OcpiEmspProperties.OutboundConfig(
                0L, 0L, 0, 0L, 0, 0, 150.0f, 0L, 0);
        assertThat(normalized).isEqualTo(OcpiEmspProperties.OutboundConfig.defaults());
        assertThat(CpoOutboundConfiguration.isRetryableFailure(new IllegalStateException("other"))).isFalse();
    }

    private RestClientCpoOutboundAdapter newAdapter(
            RestClient restClient,
            OcpiEmspProperties.OutboundConfig cfg) {
        return new RestClientCpoOutboundAdapter(
                restClient,
                CpoOutboundConfiguration.createCircuitBreakerRegistry(cfg),
                CpoOutboundConfiguration.createRetryRegistry(cfg),
                objectMapper);
    }

    private static OcpiEmspProperties.OutboundConfig fastConfig(
            int retryMaxAttempts,
            int slidingWindowSize,
            int minCalls) {
        return new OcpiEmspProperties.OutboundConfig(
                1000L, 1000L, retryMaxAttempts, 10L, slidingWindowSize, minCalls, 50.0f, 30000L, 2);
    }
}
