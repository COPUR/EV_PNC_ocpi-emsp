package com.evpnc.ocpi.emsp.modules.credentials;

import com.evpnc.ocpi.emsp.security.CredentialTokenType;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.security.PartnerCredentialRepository;
import com.evpnc.ocpi.emsp.security.PartnerRole;
import com.evpnc.ocpi.emsp.security.TokenHasher;
import com.evpnc.ocpi.emsp.shared.OcpiEmspProperties;
import com.evpnc.ocpi.emsp.shared.OcpiException;
import com.evpnc.ocpi.emsp.shared.OcpiStatusCode;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Handles OCPI 2.2.1 credentials registration (TOKEN_A -> TOKEN_C), rotation, and revocation.
 */
@Service
public class CredentialsService {

    private final PartnerCredentialRepository credentialRepository;
    private final OcpiEmspProperties properties;

    public CredentialsService(
            PartnerCredentialRepository credentialRepository,
            OcpiEmspProperties properties) {
        this.credentialRepository = Objects.requireNonNull(
                credentialRepository, "credentialRepository must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    /**
     * Provisions a partner with an initial TOKEN_A for onboarding handshake.
     */
    @Transactional
    public String provisionTokenA(
            String partnerId,
            String tenantId,
            String countryCode,
            String partyId,
            PartnerRole role,
            String businessName,
            String partnerUrl) {
        String rawTokenA = TokenHasher.generateToken();
        credentialRepository.upsertTokenA(
                partnerId,
                tenantId,
                countryCode,
                partyId,
                role,
                businessName,
                partnerUrl,
                TokenHasher.sha256Hex(rawTokenA));
        return rawTokenA;
    }

    public CredentialsDto getCredentials(PartnerContext partner) {
        return buildEmspCredentials("REDACTED");
    }

    @Transactional
    public CredentialsDto register(PartnerContext partner, CredentialsDto incoming) {
        if (partner.tokenType() != CredentialTokenType.TOKEN_A) {
            throw new OcpiException(
                    HttpStatus.METHOD_NOT_ALLOWED,
                    OcpiStatusCode.CREDENTIALS_ERROR,
                    "Partner already registered; use PUT /credentials to rotate TOKEN_C");
        }
        validateIncoming(incoming);
        String newTokenC = TokenHasher.generateToken();
        String businessName = extractBusinessName(incoming, partner.businessName());
        credentialRepository.activateTokenC(
                partner.partnerId(),
                businessName,
                incoming.url(),
                TokenHasher.sha256Hex(newTokenC));
        return buildEmspCredentials(newTokenC);
    }

    @Transactional
    public CredentialsDto rotate(PartnerContext partner, CredentialsDto incoming) {
        if (partner.tokenType() != CredentialTokenType.TOKEN_C) {
            throw OcpiException.forbidden("Complete initial POST /credentials before rotating TOKEN_C");
        }
        validateIncoming(incoming);
        String rotatedTokenC = TokenHasher.generateToken();
        String businessName = extractBusinessName(incoming, partner.businessName());
        credentialRepository.rotateTokenC(
                partner.partnerId(),
                businessName,
                incoming.url(),
                TokenHasher.sha256Hex(rotatedTokenC));
        return buildEmspCredentials(rotatedTokenC);
    }

    @Transactional
    public void revoke(PartnerContext partner) {
        credentialRepository.revoke(partner.partnerId());
    }

    private void validateIncoming(CredentialsDto incoming) {
        if (incoming == null || incoming.url() == null || incoming.url().isBlank()) {
            throw OcpiException.badRequest("Credentials url is required");
        }
        if (incoming.token() == null || incoming.token().isBlank()) {
            throw OcpiException.badRequest("Partner credentials token is required");
        }
        if (incoming.roles() == null || incoming.roles().isEmpty()) {
            throw OcpiException.badRequest("At least one credentials role is required");
        }
    }

    private String extractBusinessName(CredentialsDto incoming, String fallback) {
        CredentialsDto.CredentialsRoleDto first = incoming.roles().getFirst();
        if (first.businessDetails() != null
                && first.businessDetails().name() != null
                && !first.businessDetails().name().isBlank()) {
            return first.businessDetails().name();
        }
        return fallback;
    }

    private CredentialsDto buildEmspCredentials(String tokenValue) {
        OcpiEmspProperties.EmspConfig emsp = properties.emsp();
        return new CredentialsDto(
                tokenValue,
                emsp.baseUrl() + "/ocpi/versions",
                List.of(new CredentialsDto.CredentialsRoleDto(
                        "EMSP",
                        new CredentialsDto.BusinessDetailsDto(emsp.businessName(), emsp.baseUrl()),
                        emsp.partyId(),
                        emsp.countryCode())));
    }
}
