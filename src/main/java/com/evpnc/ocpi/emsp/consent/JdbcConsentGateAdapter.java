package com.evpnc.ocpi.emsp.consent;

import com.evpnc.ocpi.emsp.shared.OcpiEmspProperties;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Fail-closed Consent Gate adapter backed by the local event-fed {@code consent_grants} read model.
 * Any missing, revoked, expired, unsafeguarded, stale, or erroneous state returns DENY.
 */
@Component
public class JdbcConsentGateAdapter implements ConsentGatePort {

    private static final Logger log = LoggerFactory.getLogger(JdbcConsentGateAdapter.class);

    private final JdbcClient jdbcClient;
    private final OcpiEmspProperties properties;
    private final Clock clock;

    public JdbcConsentGateAdapter(
            JdbcClient jdbcClient,
            OcpiEmspProperties properties,
            Clock clock) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public ConsentDecision evaluate(ConsentCheckRequest request) {
        if (request == null
                || isBlank(request.tenantId())
                || isBlank(request.driverRef())
                || isBlank(request.partnerId())
                || request.purpose() == null) {
            return ConsentDecision.deny("INVALID_CONSENT_REQUEST", "Missing consent gate context");
        }

        try {
            List<GrantRow> rows = jdbcClient.sql("""
                    SELECT grant_id, status, safeguard_valid, expires_at, synced_at
                    FROM consent_grants
                    WHERE tenant_id = :tenantId
                      AND driver_ref = :driverRef
                      AND partner_id = :partnerId
                      AND purpose_code = :purposeCode
                    ORDER BY version DESC
                    """)
                    .param("tenantId", request.tenantId())
                    .param("driverRef", request.driverRef())
                    .param("partnerId", request.partnerId())
                    .param("purposeCode", request.purpose().name())
                    .query(this::mapRow)
                    .list();

            if (rows.isEmpty()) {
                return ConsentDecision.deny(
                        "NO_ACTIVE_GRANT",
                        "No roaming consent grant found for partner and purpose");
            }

            GrantRow grant = rows.getFirst();
            Instant now = clock.instant();
            if (!"ACTIVE".equals(grant.status())) {
                return ConsentDecision.deny("GRANT_REVOKED", "Roaming consent grant is not active");
            }
            if (!grant.safeguardValid()) {
                return ConsentDecision.deny("NO_VALID_SAFEGUARD", "KVKK cross-border safeguard is not valid");
            }
            if (!grant.expiresAt().isAfter(now)) {
                return ConsentDecision.deny("GRANT_EXPIRED", "Roaming consent grant has expired");
            }
            long maxAge = properties.consent().cacheMaxAgeSeconds();
            if (grant.syncedAt().plusSeconds(maxAge).isBefore(now)) {
                return ConsentDecision.deny(
                        "STALE_CACHE_FAIL_CLOSED",
                        "Local consent read model exceeded TTL bound");
            }
            return ConsentDecision.permit(grant.grantId());
        } catch (Exception ex) {
            log.warn("Consent gate evaluation failed closed due to {}", ex.getClass().getSimpleName());
            return ConsentDecision.deny(
                    "PDP_UNAVAILABLE_FAIL_CLOSED",
                    "Consent gate unavailable; failing closed");
        }
    }

    private GrantRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new GrantRow(
                rs.getString("grant_id"),
                rs.getString("status"),
                rs.getBoolean("safeguard_valid"),
                rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("synced_at").toInstant());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record GrantRow(
            String grantId,
            String status,
            boolean safeguardValid,
            Instant expiresAt,
            Instant syncedAt) {
    }
}
