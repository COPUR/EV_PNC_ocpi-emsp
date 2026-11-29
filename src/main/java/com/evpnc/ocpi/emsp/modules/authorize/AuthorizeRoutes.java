package com.evpnc.ocpi.emsp.modules.authorize;

import com.evpnc.ocpi.emsp.security.PartnerAuthFilter;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.shared.OcpiException;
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
 * OCPI 2.2.1 real-time Authorize routes via Spring MVC RouterFunctions.
 */
@Configuration
public class AuthorizeRoutes {

    private final AuthorizeService authorizeService;
    private final OcpiExceptionHandler exceptionHandler;
    private final Clock clock;

    public AuthorizeRoutes(
            AuthorizeService authorizeService,
            OcpiExceptionHandler exceptionHandler,
            Clock clock) {
        this.authorizeService = Objects.requireNonNull(authorizeService, "authorizeService must not be null");
        this.exceptionHandler = Objects.requireNonNull(exceptionHandler, "exceptionHandler must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Bean
    public RouterFunction<ServerResponse> authorizeRouterFunction() {
        return RouterFunctions.route()
                .POST("/ocpi/2.2.1/tokens/{tokenUid}/authorize", this::authorizeByPathToken)
                .POST("/ocpi/2.2.1/authorize", this::authorizeDirect)
                .filter(exceptionHandler.errorFilter())
                .build();
    }

    private ServerResponse authorizeByPathToken(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        String tokenUid = request.pathVariable("tokenUid");
        AuthorizeDtos.LocationReferencesDto locationRef = request.body(AuthorizeDtos.LocationReferencesDto.class);
        AuthorizeDtos.AuthorizationInfoDto result = authorizeService.authorize(partner, tokenUid, locationRef);
        return RouterResponses.ok(request, result, clock.instant());
    }

    private ServerResponse authorizeDirect(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        AuthorizeDtos.LocationReferencesDto body = request.body(AuthorizeDtos.LocationReferencesDto.class);
        String tokenUid = body != null && body.tokenUid() != null && !body.tokenUid().isBlank()
                ? body.tokenUid()
                : request.param("token_uid").orElseThrow(
                        () -> OcpiException.badRequest("token_uid is required"));
        AuthorizeDtos.AuthorizationInfoDto result = authorizeService.authorize(partner, tokenUid, body);
        return RouterResponses.ok(request, result, clock.instant());
    }
}
