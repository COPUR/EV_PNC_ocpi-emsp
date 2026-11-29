package com.evpnc.ocpi.emsp.modules.versions;

import com.evpnc.ocpi.emsp.shared.OcpiEmspProperties;
import com.evpnc.ocpi.emsp.shared.OcpiExceptionHandler;
import com.evpnc.ocpi.emsp.shared.RouterResponses;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * OCPI 2.2.1 Versions module routes via Spring MVC RouterFunctions.
 */
@Configuration
public class VersionsRoutes {

    private final OcpiEmspProperties properties;
    private final OcpiExceptionHandler exceptionHandler;
    private final Clock clock;

    public VersionsRoutes(
            OcpiEmspProperties properties,
            OcpiExceptionHandler exceptionHandler,
            Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.exceptionHandler = Objects.requireNonNull(exceptionHandler, "exceptionHandler must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Bean
    public RouterFunction<ServerResponse> versionsRouterFunction() {
        return RouterFunctions.route()
                .GET("/ocpi/versions", this::listVersions)
                .GET("/ocpi/2.2.1", this::versionDetails)
                .filter(exceptionHandler.errorFilter())
                .build();
    }

    private ServerResponse listVersions(ServerRequest request) {
        String baseUrl = properties.emsp().baseUrl();
        List<VersionEntry> versions = List.of(
                new VersionEntry("2.2.1", baseUrl + "/ocpi/2.2.1"));
        return RouterResponses.ok(request, versions, clock.instant());
    }

    private ServerResponse versionDetails(ServerRequest request) {
        String baseUrl = properties.emsp().baseUrl();
        List<EndpointEntry> endpoints = List.of(
                new EndpointEntry("credentials", "BOTH", baseUrl + "/ocpi/2.2.1/credentials"),
                new EndpointEntry("locations", "RECEIVER", baseUrl + "/ocpi/2.2.1/locations"),
                new EndpointEntry("tariffs", "RECEIVER", baseUrl + "/ocpi/2.2.1/tariffs"),
                new EndpointEntry("tokens", "SENDER", baseUrl + "/ocpi/2.2.1/tokens"),
                new EndpointEntry("commands", "SENDER", baseUrl + "/ocpi/2.2.1/commands"),
                new EndpointEntry("sessions", "RECEIVER", baseUrl + "/ocpi/2.2.1/sessions"),
                new EndpointEntry("cdrs", "RECEIVER", baseUrl + "/ocpi/2.2.1/cdrs"),
                new EndpointEntry("authorize", "SENDER", baseUrl + "/ocpi/2.2.1/authorize"));
        return RouterResponses.ok(request, new VersionDetails("2.2.1", endpoints), clock.instant());
    }

    public record VersionEntry(String version, String url) {
    }

    public record VersionDetails(String version, List<EndpointEntry> endpoints) {
    }

    public record EndpointEntry(String identifier, String role, String url) {
    }
}
