package com.evpnc.ocpi.emsp.outbound;

import com.evpnc.ocpi.emsp.shared.OcpiEmspProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Configures the virtual-thread-friendly RestClient and Resilience4j registries for outbound CPO calls.
 */
@Configuration
public class CpoOutboundConfiguration {

    public static final String CPO_REST_CLIENT_BEAN = "cpoOutboundRestClient";
    public static final String CPO_CIRCUIT_BREAKER_REGISTRY_BEAN = "cpoCircuitBreakerRegistry";
    public static final String CPO_RETRY_REGISTRY_BEAN = "cpoRetryRegistry";

    @Bean(CPO_CIRCUIT_BREAKER_REGISTRY_BEAN)
    public CircuitBreakerRegistry cpoCircuitBreakerRegistry(OcpiEmspProperties properties) {
        return createCircuitBreakerRegistry(properties.outbound());
    }

    @Bean(CPO_RETRY_REGISTRY_BEAN)
    public RetryRegistry cpoRetryRegistry(OcpiEmspProperties properties) {
        return createRetryRegistry(properties.outbound());
    }

    @Bean(CPO_REST_CLIENT_BEAN)
    public RestClient cpoOutboundRestClient(
            RestClient.Builder restClientBuilder,
            OcpiEmspProperties properties) {
        OcpiEmspProperties.OutboundConfig cfg = properties.outbound();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(cfg.connectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(cfg.readTimeoutMs()));
        return restClientBuilder
                .requestFactory(requestFactory)
                .build();
    }

    public static CircuitBreakerRegistry createCircuitBreakerRegistry(OcpiEmspProperties.OutboundConfig cfg) {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(cfg.circuitBreakerSlidingWindowSize())
                .minimumNumberOfCalls(cfg.circuitBreakerMinimumNumberOfCalls())
                .failureRateThreshold(cfg.circuitBreakerFailureRateThreshold())
                .waitDurationInOpenState(Duration.ofMillis(cfg.circuitBreakerWaitDurationInOpenStateMs()))
                .permittedNumberOfCallsInHalfOpenState(cfg.circuitBreakerPermittedCallsInHalfOpenState())
                .recordException(CpoOutboundConfiguration::isRetryableFailure)
                .ignoreException(ex -> !isRetryableFailure(ex))
                .build();
        return CircuitBreakerRegistry.of(config);
    }

    public static RetryRegistry createRetryRegistry(OcpiEmspProperties.OutboundConfig cfg) {
        RetryConfig config = RetryConfig.custom()
                .maxAttempts(cfg.retryMaxAttempts())
                .waitDuration(Duration.ofMillis(cfg.retryWaitDurationMs()))
                .retryOnException(CpoOutboundConfiguration::isRetryableFailure)
                .build();
        return RetryRegistry.of(config);
    }

    public static boolean isRetryableFailure(Throwable throwable) {
        return throwable instanceof OutboundCpoException ex && ex.isRetryable();
    }
}
