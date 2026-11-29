package com.evpnc.ocpi.emsp.modules.cdrs;

import com.evpnc.ocpi.emsp.security.PartnerAuthFilter;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.shared.CorrelationContext;
import com.evpnc.ocpi.emsp.shared.OcpiExceptionHandler;
import com.evpnc.ocpi.emsp.shared.OcpiResponse;
import com.evpnc.ocpi.emsp.shared.RouterResponses;
import java.time.Clock;
import java.util.Objects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * OCPI 2.2.1 CDRs module routes via Spring MVC RouterFunctions.
 */
@Configuration
public class CdrRoutes {

    private final CdrService cdrService;
    private final OcpiExceptionHandler exceptionHandler;
    private final Clock clock;

    public CdrRoutes(
            CdrService cdrService,
            OcpiExceptionHandler exceptionHandler,
            Clock clock) {
        this.cdrService = Objects.requireNonNull(cdrService, "cdrService must not be null");
        this.exceptionHandler = Objects.requireNonNull(exceptionHandler, "exceptionHandler must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Bean
    public RouterFunction<ServerResponse> cdrRouterFunction() {
        return RouterFunctions.route()
                .POST("/ocpi/2.2.1/cdrs", this::postCdr)
                .GET("/ocpi/2.2.1/cdrs/{countryCode}/{partyId}/{cdrId}", this::getCdr)
                .filter(exceptionHandler.errorFilter())
                .build();
    }

    private ServerResponse postCdr(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        CdrDto body = request.body(CdrDto.class);
        CdrService.IngestResult result = cdrService.ingestCdr(
                partner,
                body,
                CorrelationContext.correlationId(request),
                CorrelationContext.traceparent(request));
        if (result.created()) {
            return RouterResponses.created(request, result.location(), result.cdr(), clock.instant());
        }
        return ServerResponse.ok()
                .header("Location", result.location().toString())
                .header(CorrelationContext.HEADER_REQUEST_ID, CorrelationContext.requestId(request))
                .header(CorrelationContext.HEADER_CORRELATION_ID, CorrelationContext.correlationId(request))
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcpiResponse.ok(result.cdr(), "Duplicate CDR ignored idempotently", clock.instant()));
    }

    private ServerResponse getCdr(ServerRequest request) {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        CdrDto cdr = cdrService.getCdr(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("cdrId"));
        return RouterResponses.ok(request, cdr, clock.instant());
    }
}
