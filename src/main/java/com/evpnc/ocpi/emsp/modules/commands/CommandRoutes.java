package com.evpnc.ocpi.emsp.modules.commands;

import com.evpnc.ocpi.emsp.security.PartnerAuthFilter;
import com.evpnc.ocpi.emsp.security.PartnerContext;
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
 * OCPI 2.2.1 Commands callback routes via Spring MVC RouterFunctions.
 */
@Configuration
public class CommandRoutes {

    private final CommandService commandService;
    private final OcpiExceptionHandler exceptionHandler;
    private final Clock clock;

    public CommandRoutes(
            CommandService commandService,
            OcpiExceptionHandler exceptionHandler,
            Clock clock) {
        this.commandService = Objects.requireNonNull(commandService, "commandService must not be null");
        this.exceptionHandler = Objects.requireNonNull(exceptionHandler, "exceptionHandler must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Bean
    public RouterFunction<ServerResponse> commandRouterFunction() {
        return RouterFunctions.route()
                .POST("/ocpi/2.2.1/commands/{command}/{uid}", this::receiveCallback)
                .GET("/ocpi/2.2.1/commands/{uid}", this::getCommand)
                .filter(exceptionHandler.errorFilter())
                .build();
    }

    private ServerResponse receiveCallback(ServerRequest request) throws Exception {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        CommandDtos.CommandResultDto body = request.body(CommandDtos.CommandResultDto.class);
        CommandDtos.CommandAckDto ack = commandService.handleCallback(
                partner,
                request.pathVariable("command"),
                request.pathVariable("uid"),
                body);
        return RouterResponses.ok(request, ack, clock.instant());
    }

    private ServerResponse getCommand(ServerRequest request) {
        PartnerContext partner = PartnerAuthFilter.requirePartner(request);
        CommandDtos.CommandRecord command = commandService.getCommand(
                partner,
                request.pathVariable("uid"));
        return RouterResponses.ok(request, command, clock.instant());
    }
}
