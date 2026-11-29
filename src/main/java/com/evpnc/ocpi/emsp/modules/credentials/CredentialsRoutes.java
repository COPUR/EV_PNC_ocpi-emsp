package com.evpnc.ocpi.emsp.modules.credentials;

import com.evpnc.ocpi.emsp.security.PartnerAuthFilter;
import com.evpnc.ocpi.emsp.security.PartnerContext;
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
 * OCPI 2.2.1 Credentials module routes via Spring MVC RouterFunctions.
 */
@Configuration
public class CredentialsRoutes {

    private final CredentialsService credentialsService;
    private final OcpiExceptionHandler exceptionHandler;
    private final Clock clock;

    public CredentialsRoutes(
            CredentialsService credentialsService,
            OcpiExceptionHandler exceptionHandler,
            Clock clock) {
        this.credentialsService = Objects.requireNonNull(
                credentialsService, "credentialsService must not be null");
        this.exceptionHandler = Objects.requireNonNull(exceptionHandler, "exceptionHandler must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Bean
    public RouterFunction<ServerResponse> credentialsRouterFunction() {
        return RouterFunctions.route()
                .GET("/ocpi/2.2.1/credentials", this::getCredentials)
                .POST("/ocpi/2.2.1/credentials", this::registerCredentials)
                .PUT("/ocpi/2.2.1/credentials", this::rotateCredentials)
                .DELETE("/ocpi/2.2.1/credentials", this::revokeCredentials)
                .filter(exceptionHandler.errorFilter())
                .build();
    }

    private ServerResponse getCredentials(ServerRequest request) {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        return RouterResponses.ok(request, credentialsService.getCredentials(partner), clock.instant());
    }

    private ServerResponse registerCredentials(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        CredentialsDto body = request.body(CredentialsDto.class);
        CredentialsDto response = credentialsService.register(partner, body);
        return RouterResponses.ok(request, response, clock.instant());
    }

    private ServerResponse rotateCredentials(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        CredentialsDto body = request.body(CredentialsDto.class);
        CredentialsDto response = credentialsService.rotate(partner, body);
        return RouterResponses.ok(request, response, clock.instant());
    }

    private ServerResponse revokeCredentials(ServerRequest request) {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        credentialsService.revoke(partner);
        return RouterResponses.ok(request, Map.of("revoked", true), clock.instant());
    }
}
