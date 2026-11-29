package com.evpnc.ocpi.emsp.security;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * JDBC implementation of {@link PartnerCredentialRepository}.
 */
@Repository
public class JdbcPartnerCredentialRepository implements PartnerCredentialRepository {

    private final JdbcClient jdbcClient;
    private final Clock clock;

    public JdbcPartnerCredentialRepository(JdbcClient jdbcClient, Clock clock) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public Optional<PartnerContext> findByAnyTokenHash(List<String> tokenHashes) {
        if (tokenHashes == null || tokenHashes.isEmpty()) {
            return Optional.empty();
        }
        return jdbcClient.sql("""
                SELECT partner_id, tenant_id, country_code, party_id, role,
                       business_name, partner_url, token_type, status
                FROM partner_credentials
                WHERE token_hash IN (:hashes)
                """)
                .param("hashes", tokenHashes)
                .query(this::mapRow)
                .optional();
    }

    @Override
    public Optional<PartnerContext> findByPartnerId(String partnerId) {
        return jdbcClient.sql("""
                SELECT partner_id, tenant_id, country_code, party_id, role,
                       business_name, partner_url, token_type, status
                FROM partner_credentials
                WHERE partner_id = :partnerId
                """)
                .param("partnerId", partnerId)
                .query(this::mapRow)
                .optional();
    }

    @Override
    @Transactional
    public void upsertTokenA(
            String partnerId,
            String tenantId,
            String countryCode,
            String partyId,
            PartnerRole role,
            String businessName,
            String partnerUrl,
            String tokenHash) {
        Instant now = clock.instant();
        int updated = jdbcClient.sql("""
                UPDATE partner_credentials
                SET tenant_id = :tenantId,
                    country_code = :countryCode,
                    party_id = :partyId,
                    role = :role,
                    business_name = :businessName,
                    partner_url = :partnerUrl,
                    token_hash = :tokenHash,
                    token_type = :tokenType,
                    status = :status,
                    updated_at = :now
                WHERE partner_id = :partnerId
                """)
                .param("partnerId", partnerId)
                .param("tenantId", tenantId)
                .param("countryCode", countryCode)
                .param("partyId", partyId)
                .param("role", role.name())
                .param("businessName", businessName)
                .param("partnerUrl", partnerUrl)
                .param("tokenHash", tokenHash)
                .param("tokenType", CredentialTokenType.TOKEN_A.name())
                .param("status", CredentialState.PENDING.name())
                .param("now", Timestamp.from(now))
                .update();

        if (updated == 0) {
            jdbcClient.sql("""
                    INSERT INTO partner_credentials (
                        partner_id, tenant_id, country_code, party_id, role,
                        business_name, partner_url, token_hash, token_type, status,
                        created_at, updated_at
                    ) VALUES (
                        :partnerId, :tenantId, :countryCode, :partyId, :role,
                        :businessName, :partnerUrl, :tokenHash, :tokenType, :status,
                        :createdAt, :updatedAt
                    )
                    """)
                    .param("partnerId", partnerId)
                    .param("tenantId", tenantId)
                    .param("countryCode", countryCode)
                    .param("partyId", partyId)
                    .param("role", role.name())
                    .param("businessName", businessName)
                    .param("partnerUrl", partnerUrl)
                    .param("tokenHash", tokenHash)
                    .param("tokenType", CredentialTokenType.TOKEN_A.name())
                    .param("status", CredentialState.PENDING.name())
                    .param("createdAt", Timestamp.from(now))
                    .param("updatedAt", Timestamp.from(now))
                    .update();
        }
    }

    @Override
    @Transactional
    public void activateTokenC(
            String partnerId,
            String businessName,
            String partnerUrl,
            String newTokenHash) {
        updateTokenC(partnerId, businessName, partnerUrl, newTokenHash);
    }

    @Override
    @Transactional
    public void rotateTokenC(
            String partnerId,
            String businessName,
            String partnerUrl,
            String newTokenHash) {
        updateTokenC(partnerId, businessName, partnerUrl, newTokenHash);
    }

    @Override
    @Transactional
    public void revoke(String partnerId) {
        jdbcClient.sql("""
                UPDATE partner_credentials
                SET status = :status,
                    token_hash = :revokedHash,
                    updated_at = :now
                WHERE partner_id = :partnerId
                """)
                .param("status", CredentialState.REVOKED.name())
                .param("revokedHash", TokenHasher.sha256Hex("revoked-" + partnerId + "-" + clock.instant()))
                .param("now", Timestamp.from(clock.instant()))
                .param("partnerId", partnerId)
                .update();
    }

    private void updateTokenC(
            String partnerId,
            String businessName,
            String partnerUrl,
            String newTokenHash) {
        jdbcClient.sql("""
                UPDATE partner_credentials
                SET business_name = :businessName,
                    partner_url = :partnerUrl,
                    token_hash = :tokenHash,
                    token_type = :tokenType,
                    status = :status,
                    updated_at = :now
                WHERE partner_id = :partnerId
                """)
                .param("partnerId", partnerId)
                .param("businessName", businessName)
                .param("partnerUrl", partnerUrl)
                .param("tokenHash", newTokenHash)
                .param("tokenType", CredentialTokenType.TOKEN_C.name())
                .param("status", CredentialState.ACTIVE.name())
                .param("now", Timestamp.from(clock.instant()))
                .update();
    }

    private PartnerContext mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new PartnerContext(
                rs.getString("partner_id"),
                rs.getString("tenant_id"),
                rs.getString("country_code"),
                rs.getString("party_id"),
                PartnerRole.valueOf(rs.getString("role")),
                rs.getString("business_name"),
                rs.getString("partner_url"),
                CredentialTokenType.valueOf(rs.getString("token_type")),
                CredentialState.valueOf(rs.getString("status")));
    }
}
