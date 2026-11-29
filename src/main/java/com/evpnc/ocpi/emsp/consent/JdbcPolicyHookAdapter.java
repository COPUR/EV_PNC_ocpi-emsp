package com.evpnc.ocpi.emsp.consent;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * JDBC-backed policy hook evaluating driver block flags, spending caps, and country allowlists.
 */
@Component
public class JdbcPolicyHookAdapter implements PolicyHookPort {

    private final JdbcClient jdbcClient;

    public JdbcPolicyHookAdapter(JdbcClient jdbcClient) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
    }

    @Override
    public PolicyDecision evaluate(PolicyCheckRequest request) {
        Optional<PolicyRow> found = jdbcClient.sql("""
                SELECT blocked, max_session_minor_units, allowed_countries
                FROM driver_policies
                WHERE driver_ref = :driverRef AND tenant_id = :tenantId
                """)
                .param("driverRef", request.driverRef())
                .param("tenantId", request.tenantId())
                .query(this::mapRow)
                .optional();

        if (found.isEmpty()) {
            return PolicyDecision.allow();
        }

        PolicyRow policy = found.get();
        if (policy.blocked()) {
            return PolicyDecision.deny("BLOCKED", "Driver policy is blocked");
        }
        if (policy.maxSessionMinorUnits() <= 0) {
            return PolicyDecision.deny("NO_CREDIT", "Driver credit limit exhausted");
        }
        if (policy.allowedCountries() != null && !policy.allowedCountries().isBlank()) {
            Set<String> allowed = Arrays.stream(policy.allowedCountries().split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(s -> s.toUpperCase(Locale.ROOT))
                    .collect(Collectors.toSet());
            String country = request.countryCode() == null
                    ? ""
                    : request.countryCode().toUpperCase(Locale.ROOT);
            if (!allowed.isEmpty() && !allowed.contains(country)) {
                return PolicyDecision.deny(
                        "NOT_ALLOWED",
                        "Roaming not allowed in country " + country);
            }
        }
        return PolicyDecision.allow();
    }

    private PolicyRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new PolicyRow(
                rs.getBoolean("blocked"),
                rs.getLong("max_session_minor_units"),
                rs.getString("allowed_countries"));
    }

    private record PolicyRow(
            boolean blocked,
            long maxSessionMinorUnits,
            String allowedCountries) {
    }
}
