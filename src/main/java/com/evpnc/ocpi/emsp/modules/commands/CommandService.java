package com.evpnc.ocpi.emsp.modules.commands;

import com.evpnc.ocpi.emsp.security.PartnerContext;
import com.evpnc.ocpi.emsp.shared.OcpiException;
import com.evpnc.ocpi.emsp.shared.OcpiStatusCode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages eMSP command lifecycle and asynchronous OCPI CPO command callbacks.
 */
@Service
public class CommandService {

    private static final Set<String> SUPPORTED_COMMANDS = Set.of(
            "START_SESSION", "STOP_SESSION", "RESERVE_NOW", "UNLOCK_CONNECTOR", "CANCEL_RESERVATION");
    private static final Set<String> VALID_CALLBACK_RESULTS = Set.of(
            "ACCEPTED", "CANCELED_RESERVATION", "EVSE_OCCUPIED", "EVSE_INOPERATIVE",
            "FAILED", "NOT_SUPPORTED", "REJECTED", "TIMEOUT", "UNKNOWN_RESERVATION");

    private final JdbcClient jdbcClient;
    private final Clock clock;

    public CommandService(JdbcClient jdbcClient, Clock clock) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public CommandDtos.CommandRecord initiateCommand(
            String partnerId,
            String commandType,
            String tokenUid,
            String locationId,
            String evseUid,
            String sessionId,
            String authorizationReference) {
        String normalizedType = commandType.toUpperCase(Locale.ROOT);
        if (!SUPPORTED_COMMANDS.contains(normalizedType)) {
            throw OcpiException.badRequest("Unsupported OCPI command type: " + commandType);
        }
        String commandUid = "cmd_" + UUID.randomUUID();
        Instant now = clock.instant();
        jdbcClient.sql("""
                INSERT INTO commands (
                    command_uid, partner_id, command_type, token_uid, location_id,
                    evse_uid, session_id, authorization_reference, status, result_message,
                    created_at, updated_at
                ) VALUES (
                    :commandUid, :partnerId, :commandType, :tokenUid, :locationId,
                    :evseUid, :sessionId, :authorizationReference, :status, NULL,
                    :createdAt, :updatedAt
                )
                """)
                .param("commandUid", commandUid)
                .param("partnerId", partnerId)
                .param("commandType", normalizedType)
                .param("tokenUid", tokenUid)
                .param("locationId", locationId)
                .param("evseUid", evseUid)
                .param("sessionId", sessionId)
                .param("authorizationReference", authorizationReference)
                .param("status", "ACCEPTED")
                .param("createdAt", Timestamp.from(now))
                .param("updatedAt", Timestamp.from(now))
                .update();

        return getByUid(commandUid);
    }

    @Transactional
    public CommandDtos.CommandAckDto handleCallback(
            PartnerContext partner,
            String commandType,
            String commandUid,
            CommandDtos.CommandResultDto callback) {
        if (callback == null || callback.result() == null || callback.result().isBlank()) {
            throw OcpiException.badRequest("Command callback result is required");
        }
        String normalizedType = commandType.toUpperCase(Locale.ROOT);
        if (!SUPPORTED_COMMANDS.contains(normalizedType)) {
            throw OcpiException.badRequest("Unsupported OCPI command type: " + commandType);
        }
        String normalizedResult = callback.result().toUpperCase(Locale.ROOT);
        if (!VALID_CALLBACK_RESULTS.contains(normalizedResult)) {
            throw OcpiException.badRequest("Unsupported OCPI command result: " + callback.result());
        }

        CommandDtos.CommandRecord existing = getByUid(commandUid);
        if (!existing.partnerId().equals(partner.partnerId())) {
            throw OcpiException.forbidden("Partner may only acknowledge its own commands");
        }
        if (!existing.commandType().equals(normalizedType)) {
            throw OcpiException.badRequest(
                    "Command type mismatch: expected " + existing.commandType() + " got " + normalizedType);
        }

        String messageText = (callback.message() != null && !callback.message().isEmpty())
                ? callback.message().getFirst().text()
                : normalizedResult;
        Instant now = clock.instant();

        jdbcClient.sql("""
                UPDATE commands
                SET status = :status,
                    result_message = :resultMessage,
                    updated_at = :now
                WHERE command_uid = :commandUid
                """)
                .param("status", normalizedResult)
                .param("resultMessage", messageText)
                .param("now", Timestamp.from(now))
                .param("commandUid", commandUid)
                .update();

        return new CommandDtos.CommandAckDto(normalizedResult, commandUid, normalizedResult);
    }

    @Transactional
    public CommandDtos.CommandRecord updateCommandStatus(
            String commandUid,
            String status,
            String resultMessage) {
        if (status == null || status.isBlank()) {
            throw OcpiException.badRequest("Command status is required");
        }
        String normalizedStatus = status.trim().toUpperCase(Locale.ROOT);
        String boundedMessage = resultMessage != null && resultMessage.length() > 255
                ? resultMessage.substring(0, 255)
                : resultMessage;
        Instant now = clock.instant();
        int updated = jdbcClient.sql("""
                UPDATE commands
                SET status = :status,
                    result_message = :resultMessage,
                    updated_at = :now
                WHERE command_uid = :commandUid
                """)
                .param("status", normalizedStatus)
                .param("resultMessage", boundedMessage)
                .param("now", Timestamp.from(now))
                .param("commandUid", commandUid)
                .update();
        if (updated == 0) {
            throw OcpiException.notFound(OcpiStatusCode.CLIENT_ERROR, "Unknown command " + commandUid);
        }
        return getByUid(commandUid);
    }

    public CommandDtos.CommandRecord getCommand(PartnerContext partner, String commandUid) {
        CommandDtos.CommandRecord record = getByUid(commandUid);
        if (!record.partnerId().equals(partner.partnerId())) {
            throw OcpiException.forbidden("Partner may only query its own commands");
        }
        return record;
    }

    private CommandDtos.CommandRecord getByUid(String commandUid) {
        return jdbcClient.sql("""
                SELECT command_uid, partner_id, command_type, token_uid, location_id,
                       evse_uid, session_id, authorization_reference, status, result_message,
                       created_at, updated_at
                FROM commands
                WHERE command_uid = :commandUid
                """)
                .param("commandUid", commandUid)
                .query(this::mapRow)
                .optional()
                .orElseThrow(() -> OcpiException.notFound(
                        OcpiStatusCode.CLIENT_ERROR,
                        "Unknown command " + commandUid));
    }

    private CommandDtos.CommandRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new CommandDtos.CommandRecord(
                rs.getString("command_uid"),
                rs.getString("partner_id"),
                rs.getString("command_type"),
                rs.getString("token_uid"),
                rs.getString("location_id"),
                rs.getString("evse_uid"),
                rs.getString("session_id"),
                rs.getString("authorization_reference"),
                rs.getString("status"),
                rs.getString("result_message"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}
