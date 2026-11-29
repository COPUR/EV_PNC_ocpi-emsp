package com.evpnc.ocpi.emsp.modules.sessions;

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
 * OCPI 2.2.1 Sessions module routes via Spring MVC RouterFunctions.
 */
@Configuration
public class SessionRoutes {

    private final SessionService sessionService;
    private final OcpiExceptionHandler exceptionHandler;
    private final Clock clock;

    public SessionRoutes(
            SessionService sessionService,
            OcpiExceptionHandler exceptionHandler,
            Clock clock) {
        this.sessionService = Objects.requireNonNull(sessionService, "sessionService must not be null");
        this.exceptionHandler = Objects.requireNonNull(exceptionHandler, "exceptionHandler must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Bean
    public RouterFunction<ServerResponse> sessionRouterFunction() {
        return RouterFunctions.route()
                .PUT("/ocpi/2.2.1/sessions/{countryCode}/{partyId}/{sessionId}", this::putSession)
                .PATCH("/ocpi/2.2.1/sessions/{countryCode}/{partyId}/{sessionId}", this::patchSession)
                .GET("/ocpi/2.2.1/sessions/{countryCode}/{partyId}/{sessionId}", this::getSession)
                .filter(exceptionHandler.errorFilter())
                .build();
    }

    private ServerResponse putSession(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        SessionDto body = request.body(SessionDto.class);
        SessionDto saved = sessionService.putSession(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("sessionId"),
                body,
                CorrelationContext.correlationId(request),
                CorrelationContext.traceparent(request));
        return RouterResponses.ok(request, saved, clock.instant());
    }

    private ServerResponse patchSession(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        SessionDto body = request.body(SessionDto.class);
        SessionDto saved = sessionService.patchSession(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("sessionId"),
                body,
                CorrelationContext.correlationId(request),
                CorrelationContext.traceparent(request));
        return RouterResponses.ok(request, saved, clock.instant());
    }

    private ServerResponse getSession(ServerRequest request) {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        SessionDto session = sessionService.getSession(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("sessionId"));
        return RouterResponses.ok(request, session, clock.instant());
    }
}
