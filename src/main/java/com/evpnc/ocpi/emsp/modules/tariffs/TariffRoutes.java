package com.evpnc.ocpi.emsp.modules.tariffs;

import com.evpnc.ocpi.emsp.security.PartnerAuthFilter;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.shared.CorrelationContext;
import com.evpnc.ocpi.emsp.shared.OcpiExceptionHandler;
import com.evpnc.ocpi.emsp.shared.RouterResponses;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * OCPI 2.2.1 Tariffs module routes via Spring MVC RouterFunctions.
 */
@Configuration
public class TariffRoutes {

    private final TariffService tariffService;
    private final OcpiExceptionHandler exceptionHandler;
    private final Clock clock;

    public TariffRoutes(
            TariffService tariffService,
            OcpiExceptionHandler exceptionHandler,
            Clock clock) {
        this.tariffService = Objects.requireNonNull(tariffService, "tariffService must not be null");
        this.exceptionHandler = Objects.requireNonNull(exceptionHandler, "exceptionHandler must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Bean
    public RouterFunction<ServerResponse> tariffRouterFunction() {
        return RouterFunctions.route()
                .PUT("/ocpi/2.2.1/tariffs/{countryCode}/{partyId}/{tariffId}", this::putTariff)
                .GET("/ocpi/2.2.1/tariffs/{countryCode}/{partyId}/{tariffId}", this::getTariff)
                .DELETE("/ocpi/2.2.1/tariffs/{countryCode}/{partyId}/{tariffId}", this::deleteTariff)
                .filter(exceptionHandler.errorFilter())
                .build();
    }

    private ServerResponse putTariff(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        TariffDto body = request.body(TariffDto.class);
        TariffDto saved = tariffService.putTariff(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("tariffId"),
                body,
                CorrelationContext.correlationId(request),
                CorrelationContext.traceparent(request));
        return RouterResponses.ok(request, saved, clock.instant());
    }

    private ServerResponse getTariff(ServerRequest request) {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        TariffDto tariff = tariffService.getTariff(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("tariffId"));
        return RouterResponses.ok(request, tariff, clock.instant());
    }

    private ServerResponse deleteTariff(ServerRequest request) {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        tariffService.deleteTariff(
                partner,
                request.pathVariable("countryCode"),
                request.pathVariable("partyId"),
                request.pathVariable("tariffId"),
                CorrelationContext.correlationId(request),
                CorrelationContext.traceparent(request));
        return RouterResponses.ok(request, Map.of("deleted", true), clock.instant());
    }
}
