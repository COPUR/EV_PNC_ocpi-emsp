package com.evpnc.ocpi.emsp.security;

import com.evpnc.ocpi.emsp.shared.OcpiException;
import com.evpnc.ocpi.emsp.shared.OcpiResponse;
import com.evpnc.ocpi.emsp.shared.OcpiStatusCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.function.ServerRequest;
import tools.jackson.databind.ObjectMapper;

/**
 * Enforces OCPI {@code Authorization: Token <base64-or-raw>} partner authentication
 * and TOKEN_A vs TOKEN_C scope boundaries across all {@code /ocpi/**} routes.
 */
@Component
public class PartnerAuthFilter extends OncePerRequestFilter {

    public static final String ATTR_PARTNER_CONTEXT = PartnerAuthFilter.class.getName() + ".PARTNER_CONTEXT";
    private static final String TOKEN_PREFIX = "Token ";

    private final PartnerCredentialRepository credentialRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public PartnerAuthFilter(
            PartnerCredentialRepository credentialRepository,
            ObjectMapper objectMapper,
            Clock clock) {
        this.credentialRepository = Objects.requireNonNull(
                credentialRepository, "credentialRepository must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith("/ocpi/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !startsWithTokenScheme(authHeader)) {
            writeError(response, HttpStatus.UNAUTHORIZED, OcpiStatusCode.CREDENTIALS_ERROR,
                    "Missing or invalid Authorization: Token header");
            return;
        }

        String rawOrBase64 = authHeader.substring(TOKEN_PREFIX.length()).trim();
        List<String> candidateHashes = TokenHasher.candidateHashes(rawOrBase64);
        Optional<PartnerContext> found = credentialRepository.findByAnyTokenHash(candidateHashes);
        if (found.isEmpty()) {
            writeError(response, HttpStatus.UNAUTHORIZED, OcpiStatusCode.CREDENTIALS_ERROR,
                    "Invalid OCPI credentials token");
            return;
        }

        PartnerContext partner = found.get();
        if (partner.state() == CredentialState.REVOKED) {
            writeError(response, HttpStatus.UNAUTHORIZED, OcpiStatusCode.CREDENTIALS_ERROR,
                    "OCPI credentials have been revoked");
            return;
        }

        if (partner.tokenType() == CredentialTokenType.TOKEN_A && !isTokenAAllowedEndpoint(request)) {
            writeError(response, HttpStatus.FORBIDDEN, OcpiStatusCode.CREDENTIALS_ERROR,
                    "TOKEN_A may only access versions and initial credentials registration");
            return;
        }

        request.setAttribute(ATTR_PARTNER_CONTEXT, partner);
        filterChain.doFilter(request, response);
    }

    public static PartnerContext requirePartner(ServerRequest request) {
        Object attr = request.servletRequest().getAttribute(ATTR_PARTNER_CONTEXT);
        if (attr instanceof PartnerContext partner) {
            return partner;
        }
        throw OcpiException.unauthorized("Authenticated OCPI partner context is missing");
    }

    private static boolean startsWithTokenScheme(String authHeader) {
        return authHeader.length() > TOKEN_PREFIX.length()
                && authHeader.regionMatches(true, 0, TOKEN_PREFIX, 0, TOKEN_PREFIX.length());
    }

    private static boolean isTokenAAllowedEndpoint(HttpServletRequest request) {
        String path = request.getRequestURI();
        String method = request.getMethod();
        if (HttpMethod.GET.matches(method)) {
            return "/ocpi/versions".equals(path) || "/ocpi/2.2.1".equals(path);
        }
        if (HttpMethod.POST.matches(method)) {
            return "/ocpi/2.2.1/credentials".equals(path);
        }
        return false;
    }

    private void writeError(
            HttpServletResponse response,
            HttpStatus status,
            int ocpiStatusCode,
            String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        OcpiResponse<Void> body = OcpiResponse.error(ocpiStatusCode, message, clock.instant());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
