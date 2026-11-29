package com.evpnc.ocpi.emsp.modules.tokens;

import com.evpnc.ocpi.emsp.security.PartnerAuthFilter;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.shared.CorrelationContext;
import com.evpnc.ocpi.emsp.shared.OcpiException;
import com.evpnc.ocpi.emsp.shared.OcpiExceptionHandler;
import com.evpnc.ocpi.emsp.shared.OcpiResponse;
import com.evpnc.ocpi.emsp.shared.RouterResponses;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * OCPI 2.2.1 Tokens module routes via Spring MVC RouterFunctions.
 */
@Configuration
public class TokenRoutes {

    private final TokenService tokenService;
    private final OcpiExceptionHandler exceptionHandler;
    private final Clock clock;

    public TokenRoutes(
            TokenService tokenService,
            OcpiExceptionHandler exceptionHandler,
            Clock clock) {
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService must not be null");
        this.exceptionHandler = Objects.requireNonNull(exceptionHandler, "exceptionHandler must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Bean
    public RouterFunction<ServerResponse> tokenRouterFunction() {
        return RouterFunctions.route()
                .GET("/ocpi/2.2.1/tokens", this::listTokens)
                .GET("/ocpi/2.2.1/tokens/{countryCode}/{partyId}/{tokenUid}", this::getToken)
                .filter(exceptionHandler.errorFilter())
                .build();
    }

    private ServerResponse listTokens(ServerRequest request) {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        Instant dateFrom = parseOptionalInstant(request.param("date_from").orElse(null), "date_from");
        Instant dateTo = parseOptionalInstant(request.param("date_to").orElse(null), "date_to");
        int offset = parseOptionalInt(request.param("offset").orElse(null), 0, "offset");
        int limit = parseOptionalInt(request.param("limit").orElse(null), 50, "limit");

        TokenService.TokenPage page = tokenService.listTokensForPartner(
                partner, dateFrom, dateTo, offset, limit);
        return ServerResponse.ok()
                .header(CorrelationContext.HEADER_REQUEST_ID, CorrelationContext.requestId(request))
                .header(CorrelationContext.HEADER_CORRELATION_ID, CorrelationContext.correlationId(request))
                .header("X-Total-Count", String.valueOf(page.totalCount()))
                .header("X-Limit", String.valueOf(page.limit()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcpiResponse.ok(page.items(), clock.instant()));
    }

    private ServerResponse getToken(ServerRequest request) {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        TokenDto token = tokenService.getTokenForPartner(partner, request.pathVariable("tokenUid"));
        return RouterResponses.ok(request, token, clock.instant());
    }

    private static Instant parseOptionalInstant(String value, String paramName) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ex) {
            throw OcpiException.badRequest("Invalid ISO-8601 instant for parameter " + paramName);
        }
    }

    private static int parseOptionalInt(String value, int defaultVal, String paramName) {
        if (value == null || value.isBlank()) {
            return defaultVal;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            throw OcpiException.badRequest("Invalid integer for parameter " + paramName);
        }
    }
}
