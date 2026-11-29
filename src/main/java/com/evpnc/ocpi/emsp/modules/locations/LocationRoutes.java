package com.evpnc.ocpi.emsp.modules.locations;

import com.evpnc.ocpi.emsp.security.PartnerAuthFilter;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.shared.CorrelationContext;
import com.evpnc.ocpi.emsp.shared.OcpiExceptionHandler;
import com.evpnc.ocpi.emsp.shared.RouterResponses;
import java.time.Clock;
import java.util.Objects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * OCPI 2.2.1 Locations module routes via Spring MVC RouterFunctions.
 */
@Configuration
public class LocationRoutes {

    private final LocationService locationService;
    private final OcpiExceptionHandler exceptionHandler;
    private final Clock clock;

    public LocationRoutes(
            LocationService locationService,
            OcpiExceptionHandler exceptionHandler,
            Clock clock) {
        this.locationService = Objects.requireNonNull(locationService, "locationService must not be null");
        this.exceptionHandler = Objects.requireNonNull(exceptionHandler, "exceptionHandler must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Bean
    public RouterFunction<ServerResponse> locationRouterFunction() {
        return RouterFunctions.route()
                .PUT("/ocpi/2.2.1/locations/{countryCode}/{partyId}/{locationId}", this::putLocation)
                .PATCH("/ocpi/2.2.1/locations/{countryCode}/{partyId}/{locationId}", this::patchLocation)
                .PATCH("/ocpi/2.2.1/locations/{countryCode}/{partyId}/{locationId}/{evseUid}", this::patchEvse)
                .GET("/ocpi/2.2.1/locations/{countryCode}/{partyId}/{locationId}", this::getLocation)
                .GET("/ocpi/2.2.1/locations/{countryCode}/{partyId}/{locationId}/{evseUid}", this::getEvse)
                .filter(exceptionHandler.errorFilter())
                .build();
    }

    private ServerResponse putLocation(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        LocationDto body = request.body(LocationDto.class);
        LocationDto saved = locationService.putLocation(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("locationId"),
                body,
                CorrelationContext.correlationId(request),
                CorrelationContext.traceparent(request));
        return RouterResponses.ok(request, saved, clock.instant());
    }

    private ServerResponse patchLocation(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        LocationDto body = request.body(LocationDto.class);
        LocationDto saved = locationService.patchLocation(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("locationId"),
                body,
                CorrelationContext.correlationId(request),
                CorrelationContext.traceparent(request));
        return RouterResponses.ok(request, saved, clock.instant());
    }

    private ServerResponse patchEvse(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        LocationDto.EvseStatusPatchDto body = request.body(LocationDto.EvseStatusPatchDto.class);
        LocationDto.EvseDto saved = locationService.patchEvseStatus(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("locationId"),
                request.pathVariable("evseUid"),
                body,
                CorrelationContext.correlationId(request),
                CorrelationContext.traceparent(request));
        return RouterResponses.ok(request, saved, clock.instant());
    }

    private ServerResponse getLocation(ServerRequest request) {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        LocationDto location = locationService.getLocation(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("locationId"));
        return RouterResponses.ok(request, location, clock.instant());
    }

    private ServerResponse getEvse(ServerRequest request) {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        LocationDto.EvseDto evse = locationService.getEvse(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("locationId"),
                request.pathVariable("evseUid"));
        return RouterResponses.ok(request, evse, clock.instant());
    }
}
