package com.evpnc.ocpi.emsp.modules.tokens;

import com.evpnc.ocpi.emsp.consent.ConsentPurpose;
import com.evpnc.ocpi.emsp.shared.OcpiException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Synchronizes consent grants and driver policies into the local read models and triggers
 * RC-GATE-004 token revocation propagation when a grant is withdrawn.
 */
@Service
public class ConsentGrantSyncService {

    private final JdbcClient jdbcClient;
    private final TokenService tokenService;
    private final Clock clock;

    public ConsentGrantSyncService(
            JdbcClient jdbcClient,
            TokenService tokenService,
            Clock clock) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public void upsertGrant(
            String grantId,
            String tenantId,
            String driverRef,
            String partnerId,
            ConsentPurpose purpose,
            String status,
            boolean safeguardValid,
            long version,
            Instant expiresAt,
            Instant syncedAt) {
        Instant effectiveSyncedAt = syncedAt != null ? syncedAt : clock.instant();
        int updated = jdbcClient.sql("""
                UPDATE consent_grants
                SET tenant_id = :tenantId,
                    driver_ref = :driverRef,
                    partner_id = :partnerId,
                    purpose_code = :purposeCode,
                    status = :status,
                    safeguard_valid = :safeguardValid,
                    version = :version,
                    expires_at = :expiresAt,
                    synced_at = :syncedAt
                WHERE grant_id = :grantId AND version <= :version
                """)
                .param("tenantId", tenantId)
                .param("driverRef", driverRef)
                .param("partnerId", partnerId)
                .param("purposeCode", purpose.name())
                .param("status", status)
                .param("safeguardValid", safeguardValid)
                .param("version", version)
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("syncedAt", Timestamp.from(effectiveSyncedAt))
                .param("grantId", grantId)
                .update();

        if (updated == 0) {
            Integer exists = jdbcClient.sql("SELECT COUNT(*) FROM consent_grants WHERE grant_id = :grantId")
                    .param("grantId", grantId)
                    .query(Integer.class)
                    .single();
            if (exists == 0) {
                jdbcClient.sql("""
                        INSERT INTO consent_grants (
                            grant_id, tenant_id, driver_ref, partner_id, purpose_code,
                            status, safeguard_valid, version, expires_at, synced_at, revocation_reason
                        ) VALUES (
                            :grantId, :tenantId, :driverRef, :partnerId, :purposeCode,
                            :status, :safeguardValid, :version, :expiresAt, :syncedAt, NULL
                        )
                        """)
                        .param("grantId", grantId)
                        .param("tenantId", tenantId)
                        .param("driverRef", driverRef)
                        .param("partnerId", partnerId)
                        .param("purposeCode", purpose.name())
                        .param("status", status)
                        .param("safeguardValid", safeguardValid)
                        .param("version", version)
                        .param("expiresAt", Timestamp.from(expiresAt))
                        .param("syncedAt", Timestamp.from(effectiveSyncedAt))
                        .update();
            }
        }
    }

    @Transactional
    public int revokeGrant(String grantId, String reason, String correlationId, String traceparent) {
        GrantMeta meta = jdbcClient.sql("""
                SELECT tenant_id, driver_ref, partner_id
                FROM consent_grants
                WHERE grant_id = :grantId
                """)
                .param("grantId", grantId)
                .query((rs, rowNum) -> new GrantMeta(
                        rs.getString("tenant_id"),
                        rs.getString("driver_ref"),
                        rs.getString("partner_id")))
                .optional()
                .orElseThrow(() -> OcpiException.badRequest("Unknown consent grant " + grantId));

        Instant now = clock.instant();
        jdbcClient.sql("""
                UPDATE consent_grants
                SET status = 'REVOKED',
                    revocation_reason = :reason,
                    synced_at = :now
                WHERE grant_id = :grantId
                """)
                .param("reason", reason)
                .param("now", Timestamp.from(now))
                .param("grantId", grantId)
                .update();

        Integer activeRemaining = jdbcClient.sql("""
                SELECT COUNT(*)
                FROM consent_grants
                WHERE tenant_id = :tenantId
                  AND driver_ref = :driverRef
                  AND status = 'ACTIVE'
                  AND safeguard_valid = TRUE
                  AND expires_at > :now
                """)
                .param("tenantId", meta.tenantId())
                .param("driverRef", meta.driverRef())
                .param("now", Timestamp.from(now))
                .query(Integer.class)
                .single();

        return tokenService.propagateGrantRevocation(
                meta.tenantId(),
                meta.driverRef(),
                meta.partnerId(),
                grantId,
                reason,
                activeRemaining == 0,
                correlationId,
                traceparent);
    }

    @Transactional
    public void upsertDriverPolicy(
            String driverRef,
            String tenantId,
            boolean blocked,
            long maxSessionMinorUnits,
            String currency,
            String allowedCountries) {
        Instant now = clock.instant();
        int updated = jdbcClient.sql("""
                UPDATE driver_policies
                SET tenant_id = :tenantId,
                    blocked = :blocked,
                    max_session_minor_units = :maxSessionMinorUnits,
                    currency = :currency,
                    allowed_countries = :allowedCountries,
                    updated_at = :now
                WHERE driver_ref = :driverRef
                """)
                .param("tenantId", tenantId)
                .param("blocked", blocked)
                .param("maxSessionMinorUnits", maxSessionMinorUnits)
                .param("currency", currency)
                .param("allowedCountries", allowedCountries)
                .param("now", Timestamp.from(now))
                .param("driverRef", driverRef)
                .update();

        if (updated == 0) {
            jdbcClient.sql("""
                    INSERT INTO driver_policies (
                        driver_ref, tenant_id, blocked, max_session_minor_units,
                        currency, allowed_countries, updated_at
                    ) VALUES (
                        :driverRef, :tenantId, :blocked, :maxSessionMinorUnits,
                        :currency, :allowedCountries, :now
                    )
                    """)
                    .param("driverRef", driverRef)
                    .param("tenantId", tenantId)
                    .param("blocked", blocked)
                    .param("maxSessionMinorUnits", maxSessionMinorUnits)
                    .param("currency", currency)
                    .param("allowedCountries", allowedCountries)
                    .param("now", Timestamp.from(now))
                    .update();
        }
    }

    private record GrantMeta(String tenantId, String driverRef, String partnerId) {
    }
}
