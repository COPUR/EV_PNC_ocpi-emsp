package com.evpnc.ocpi.emsp.security;

import java.util.List;
import java.util.Optional;

/**
 * Persistence abstraction for OCPI partner credentials.
 */
public interface PartnerCredentialRepository {

    Optional<PartnerContext> findByAnyTokenHash(List<String> tokenHashes);

    Optional<PartnerContext> findByPartnerId(String partnerId);

    void upsertTokenA(
            String partnerId,
            String tenantId,
            String countryCode,
            String partyId,
            PartnerRole role,
            String businessName,
            String partnerUrl,
            String tokenHash);

    void activateTokenC(
            String partnerId,
            String businessName,
            String partnerUrl,
            String newTokenHash);

    void rotateTokenC(
            String partnerId,
            String businessName,
            String partnerUrl,
            String newTokenHash);

    void revoke(String partnerId);
}
