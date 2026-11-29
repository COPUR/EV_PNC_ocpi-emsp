package com.evpnc.ocpi.emsp.modules.tokens;

import com.evpnc.ocpi.emsp.consent.ConsentCheckRequest;
import com.evpnc.ocpi.emsp.consent.ConsentDecision;
import com.evpnc.ocpi.emsp.consent.ConsentGatePort;
import com.evpnc.ocpi.emsp.consent.ConsentPurpose;
import com.evpnc.ocpi.emsp.outbox.OutboxCommand;
import com.evpnc.ocpi.emsp.outbox.OutboxTopic;
import com.evpnc.ocpi.emsp.outbox.RoamingOutboxBus;
import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.shared.OcpiException;
import com.evpnc.ocpi.emsp.shared.OcpiStatusCode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages eMSP tokens, selective partner visibility (RC-GATE-001),
 * and grant / EMAID revocation propagation (RC-GATE-004).
 */
@Service
public class TokenService {

    private final JdbcClient jdbcClient;
    private final ConsentGatePort consentGate;
    private final RoamingOutboxBus outboxBus;
    private final Clock clock;

    public TokenService(
            JdbcClient jdbcClient,
            ConsentGatePort consentGate,
            RoamingOutboxBus outboxBus,
            Clock clock) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.consentGate = Objects.requireNonNull(consentGate, "consentGate must not be null");
        this.outboxBus = Objects.requireNonNull(outboxBus, "outboxBus must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public TokenDto upsertToken(
            String tenantId,
            String driverRef,
            TokenDto token,
            String correlationId,
            String traceparent) {
        if (token == null || token.uid() == null || token.uid().isBlank()
                || token.contractId() == null || token.contractId().isBlank()) {
            throw OcpiException.badRequest("Token uid and contract_id are required");
        }
        Instant now = token.lastUpdated() != null ? token.lastUpdated() : clock.instant();
        String normCountry = token.countryCode().toUpperCase(Locale.ROOT);
        String normParty = token.partyId().toUpperCase(Locale.ROOT);
        String normType = token.type().toUpperCase(Locale.ROOT);
        String normWhitelist = token.whitelist().toUpperCase(Locale.ROOT);
        boolean valid = token.valid() == null || token.valid();

        int updated = jdbcClient.sql("""
                UPDATE tokens
                SET tenant_id = :tenantId,
                    driver_ref = :driverRef,
                    country_code = :countryCode,
                    party_id = :partyId,
                    token_type = :tokenType,
                    contract_id = :contractId,
                    visual_number = :visualNumber,
                    issuer = :issuer,
                    valid = :valid,
                    whitelist = :whitelist,
                    language = :language,
                    last_updated = :lastUpdated
                WHERE token_uid = :tokenUid
                """)
                .param("tenantId", tenantId)
                .param("driverRef", driverRef)
                .param("countryCode", normCountry)
                .param("partyId", normParty)
                .param("tokenType", normType)
                .param("contractId", token.contractId())
                .param("visualNumber", token.visualNumber())
                .param("issuer", token.issuer())
                .param("valid", valid)
                .param("whitelist", normWhitelist)
                .param("language", token.language())
                .param("lastUpdated", Timestamp.from(now))
                .param("tokenUid", token.uid())
                .update();

        if (updated == 0) {
            jdbcClient.sql("""
                    INSERT INTO tokens (
                        token_uid, tenant_id, driver_ref, country_code, party_id,
                        token_type, contract_id, visual_number, issuer, valid,
                        whitelist, language, revocation_reason, last_updated
                    ) VALUES (
                        :tokenUid, :tenantId, :driverRef, :countryCode, :partyId,
                        :tokenType, :contractId, :visualNumber, :issuer, :valid,
                        :whitelist, :language, NULL, :lastUpdated
                    )
                    """)
                    .param("tokenUid", token.uid())
                    .param("tenantId", tenantId)
                    .param("driverRef", driverRef)
                    .param("countryCode", normCountry)
                    .param("partyId", normParty)
                    .param("tokenType", normType)
                    .param("contractId", token.contractId())
                    .param("visualNumber", token.visualNumber())
                    .param("issuer", token.issuer())
                    .param("valid", valid)
                    .param("whitelist", normWhitelist)
                    .param("language", token.language())
                    .param("lastUpdated", Timestamp.from(now))
                    .update();
        }

        TokenDto canonical = new TokenDto(
                normCountry, normParty, token.uid(), normType, token.contractId(),
                token.visualNumber(), token.issuer(), valid, normWhitelist, token.language(), now);

        outboxBus.publish(new OutboxCommand(
                OutboxTopic.TOKEN_CHANGED,
                token.uid(),
                token.uid(),
                correlationId,
                traceparent,
                now,
                null,
                Map.of(
                        "tokenUid", token.uid(),
                        "tokenType", normType,
                        "contractId", token.contractId(),
                        "valid", valid,
                        "whitelist", normWhitelist,
                        "lastUpdated", now.toString())));
        return canonical;
    }

    /**
     * Returns push-eligible tokens selectively filtered by RC-GATE-001 consent for the partner.
     * EMAID tokens are never pushed (ADR/README: real-time token authorization only).
     */
    public TokenPage listTokensForPartner(
            PartnerContext partner,
            Instant dateFrom,
            Instant dateTo,
            int offset,
            int limit) {
        List<TokenRecord> candidates = jdbcClient.sql("""
                SELECT token_uid, tenant_id, driver_ref, country_code, party_id,
                       token_type, contract_id, visual_number, issuer, valid,
                       whitelist, language, revocation_reason, last_updated
                FROM tokens
                WHERE tenant_id = :tenantId
                  AND token_type <> 'EMAID'
                  AND whitelist <> 'NEVER'
                ORDER BY last_updated ASC, token_uid ASC
                """)
                .param("tenantId", partner.tenantId())
                .query(this::mapRow)
                .list();

        List<TokenDto> visible = candidates.stream()
                .filter(t -> dateFrom == null || !t.lastUpdated().isBefore(dateFrom))
                .filter(t -> dateTo == null || !t.lastUpdated().isAfter(dateTo))
                .filter(t -> isVisibleToPartner(t, partner))
                .map(TokenRecord::toDto)
                .toList();

        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.max(1, Math.min(limit, 100));
        int toIndex = Math.min(visible.size(), safeOffset + safeLimit);
        List<TokenDto> pageItems = safeOffset >= visible.size()
                ? List.of()
                : visible.subList(safeOffset, toIndex);
        return new TokenPage(pageItems, visible.size(), safeLimit);
    }

    public TokenDto getTokenForPartner(PartnerContext partner, String tokenUid) {
        TokenRecord record = jdbcClient.sql("""
                SELECT token_uid, tenant_id, driver_ref, country_code, party_id,
                       token_type, contract_id, visual_number, issuer, valid,
                       whitelist, language, revocation_reason, last_updated
                FROM tokens
                WHERE token_uid = :tokenUid AND tenant_id = :tenantId
                """)
                .param("tokenUid", tokenUid)
                .param("tenantId", partner.tenantId())
                .query(this::mapRow)
                .optional()
                .orElseThrow(() -> OcpiException.notFound(
                        OcpiStatusCode.UNKNOWN_TOKEN,
                        "Unknown token " + tokenUid));

        if ("EMAID".equals(record.tokenType()) || !isVisibleToPartner(record, partner)) {
            throw OcpiException.notFound(OcpiStatusCode.UNKNOWN_TOKEN, "Unknown token " + tokenUid);
        }
        return record.toDto();
    }

    public Optional<TokenRecord> findByUidAndTenant(String tokenUid, String tenantId) {
        return jdbcClient.sql("""
                SELECT token_uid, tenant_id, driver_ref, country_code, party_id,
                       token_type, contract_id, visual_number, issuer, valid,
                       whitelist, language, revocation_reason, last_updated
                FROM tokens
                WHERE token_uid = :tokenUid AND tenant_id = :tenantId
                """)
                .param("tokenUid", tokenUid)
                .param("tenantId", tenantId)
                .query(this::mapRow)
                .optional();
    }

    /**
     * RC-GATE-004: Revokes all tokens bound to a revoked EMAID contract and emits
     * {@code ev.roaming.token-changed.v1} for CPO/hub invalidation.
     */
    @Transactional
    public int revokeByEmaid(String emaid, String reason, String correlationId, String traceparent) {
        if (emaid == null || emaid.isBlank()) {
            throw OcpiException.badRequest("EMAID is required for contract revocation");
        }
        Instant now = clock.instant();
        List<TokenRecord> affected = jdbcClient.sql("""
                SELECT token_uid, tenant_id, driver_ref, country_code, party_id,
                       token_type, contract_id, visual_number, issuer, valid,
                       whitelist, language, revocation_reason, last_updated
                FROM tokens
                WHERE contract_id = :emaid
                """)
                .param("emaid", emaid)
                .query(this::mapRow)
                .list();

        for (TokenRecord token : affected) {
            jdbcClient.sql("""
                    UPDATE tokens
                    SET valid = FALSE,
                        whitelist = 'NEVER',
                        revocation_reason = :reason,
                        last_updated = :now
                    WHERE token_uid = :tokenUid
                    """)
                    .param("reason", reason)
                    .param("now", Timestamp.from(now))
                    .param("tokenUid", token.tokenUid())
                    .update();

            outboxBus.publish(new OutboxCommand(
                    OutboxTopic.TOKEN_CHANGED,
                    token.tokenUid(),
                    token.tokenUid(),
                    correlationId,
                    traceparent,
                    now,
                    null,
                    Map.of(
                            "tokenUid", token.tokenUid(),
                            "tokenType", token.tokenType(),
                            "contractId", token.contractId(),
                            "valid", false,
                            "whitelist", "NEVER",
                            "revocationReason", reason,
                            "lastUpdated", now.toString())));
        }
        return affected.size();
    }

    /**
     * Emits token change events when a driver's roaming consent grant is revoked (RC-GATE-004).
     */
    @Transactional
    public int propagateGrantRevocation(
            String tenantId,
            String driverRef,
            String partnerId,
            String grantId,
            String reason,
            boolean noRemainingActiveGrants,
            String correlationId,
            String traceparent) {
        Instant now = clock.instant();
        List<TokenRecord> driverTokens = jdbcClient.sql("""
                SELECT token_uid, tenant_id, driver_ref, country_code, party_id,
                       token_type, contract_id, visual_number, issuer, valid,
                       whitelist, language, revocation_reason, last_updated
                FROM tokens
                WHERE tenant_id = :tenantId AND driver_ref = :driverRef
                """)
                .param("tenantId", tenantId)
                .param("driverRef", driverRef)
                .query(this::mapRow)
                .list();

        for (TokenRecord token : driverTokens) {
            boolean tokenValid = noRemainingActiveGrants ? false : token.valid();
            String tokenWhitelist = noRemainingActiveGrants ? "NEVER" : token.whitelist();
            if (noRemainingActiveGrants) {
                jdbcClient.sql("""
                        UPDATE tokens
                        SET valid = FALSE,
                            whitelist = 'NEVER',
                            revocation_reason = :reason,
                            last_updated = :now
                        WHERE token_uid = :tokenUid
                        """)
                        .param("reason", reason)
                        .param("now", Timestamp.from(now))
                        .param("tokenUid", token.tokenUid())
                        .update();
            }

            outboxBus.publish(new OutboxCommand(
                    OutboxTopic.TOKEN_CHANGED,
                    token.tokenUid(),
                    token.tokenUid(),
                    correlationId,
                    traceparent,
                    now,
                    null,
                    Map.of(
                            "tokenUid", token.tokenUid(),
                            "tokenType", token.tokenType(),
                            "contractId", token.contractId(),
                            "revokedPartnerId", partnerId,
                            "revokedGrantId", grantId,
                            "valid", tokenValid,
                            "whitelist", tokenWhitelist,
                            "revocationReason", reason,
                            "lastUpdated", now.toString())));
        }
        return driverTokens.size();
    }

    private boolean isVisibleToPartner(TokenRecord token, PartnerContext partner) {
        ConsentDecision decision = consentGate.evaluate(new ConsentCheckRequest(
                token.tenantId(),
                token.driverRef(),
                partner.partnerId(),
                ConsentPurpose.ROAMING_TOKEN_SYNC));
        return decision.permitted();
    }

    private TokenRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new TokenRecord(
                rs.getString("token_uid"),
                rs.getString("tenant_id"),
                rs.getString("driver_ref"),
                rs.getString("country_code"),
                rs.getString("party_id"),
                rs.getString("token_type"),
                rs.getString("contract_id"),
                rs.getString("visual_number"),
                rs.getString("issuer"),
                rs.getBoolean("valid"),
                rs.getString("whitelist"),
                rs.getString("language"),
                rs.getString("revocation_reason"),
                rs.getTimestamp("last_updated").toInstant());
    }

    public record TokenPage(List<TokenDto> items, int totalCount, int limit) {
    }

    public record TokenRecord(
            String tokenUid,
            String tenantId,
            String driverRef,
            String countryCode,
            String partyId,
            String tokenType,
            String contractId,
            String visualNumber,
            String issuer,
            boolean valid,
            String whitelist,
            String language,
            String revocationReason,
            Instant lastUpdated) {

        public TokenDto toDto() {
            return new TokenDto(
                    countryCode, partyId, tokenUid, tokenType, contractId,
                    visualNumber, issuer, valid, whitelist, language, lastUpdated);
        }
    }
}
