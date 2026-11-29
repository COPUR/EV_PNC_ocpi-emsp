package com.evpnc.ocpi.emsp.outbox;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC-backed transactional outbox bus storing CloudEvents payloads and headers atomically
 * with the caller's database transaction.
 */
@Component
public class JdbcRoamingOutboxBus implements RoamingOutboxBus {

    private static final String CE_SOURCE = "urn:evpnc:ocpi-emsp";
    private static final String STATUS_PENDING = "PENDING";
    private static final String STATUS_PUBLISHED = "PUBLISHED";
    private static final Set<String> FORBIDDEN_PII_KEYS = Set.of(
            "vin", "plate", "licenseplate", "tckn", "nationalid", "taxnumber",
            "phone", "phonenumber", "email", "emailaddress", "name", "fullname",
            "address", "cardnumber", "pan", "iban");

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public JdbcRoamingOutboxBus(JdbcClient jdbcClient, ObjectMapper objectMapper, Clock clock) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public OutboxRecord publish(OutboxCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Instant now = clock.instant();
        Instant ceTime = command.occurredAt() != null ? command.occurredAt() : now;
        String eventId = UUID.randomUUID().toString();
        String correlationId = (command.correlationId() != null && !command.correlationId().isBlank())
                ? command.correlationId()
                : command.eventKey();
        String traceparent = (command.traceparent() != null && !command.traceparent().isBlank())
                ? command.traceparent()
                : defaultTraceparent();

        String payloadJson = objectMapper.writeValueAsString(command.payload());
        assertNoForbiddenPiiFields(payloadJson);

        CloudEventHeaders ceHeaders = new CloudEventHeaders(
                eventId,
                command.topic().topicName(),
                CE_SOURCE,
                ceTime,
                command.subject(),
                traceparent,
                correlationId,
                command.topic().dataClass(),
                command.expiresAt());
        Map<String, String> headerMap = ceHeaders.toHeaderMap();
        String headersJson = objectMapper.writeValueAsString(headerMap);

        jdbcClient.sql("""
                INSERT INTO outbox_events (
                    event_id, topic, event_key, ce_type, ce_source, ce_time, ce_subject,
                    traceparent, correlation_id, data_class, expires_at,
                    payload_json, headers_json, status, created_at, published_at
                ) VALUES (
                    :eventId, :topic, :eventKey, :ceType, :ceSource, :ceTime, :ceSubject,
                    :traceparent, :correlationId, :dataClass, :expiresAt,
                    :payloadJson, :headersJson, :status, :createdAt, :publishedAt
                )
                """)
                .param("eventId", eventId)
                .param("topic", command.topic().topicName())
                .param("eventKey", command.eventKey())
                .param("ceType", ceHeaders.ceType())
                .param("ceSource", ceHeaders.ceSource())
                .param("ceTime", Timestamp.from(ceHeaders.ceTime()))
                .param("ceSubject", ceHeaders.ceSubject())
                .param("traceparent", ceHeaders.traceparent())
                .param("correlationId", ceHeaders.correlationId())
                .param("dataClass", ceHeaders.dataClass())
                .param("expiresAt", command.expiresAt() != null ? Timestamp.from(command.expiresAt()) : null)
                .param("payloadJson", payloadJson)
                .param("headersJson", headersJson)
                .param("status", STATUS_PENDING)
                .param("createdAt", Timestamp.from(now))
                .param("publishedAt", null)
                .update();

        return new OutboxRecord(
                eventId,
                command.topic().topicName(),
                command.eventKey(),
                ceHeaders.ceType(),
                ceHeaders.ceSource(),
                ceHeaders.ceTime(),
                ceHeaders.ceSubject(),
                ceHeaders.traceparent(),
                ceHeaders.correlationId(),
                ceHeaders.dataClass(),
                command.expiresAt(),
                payloadJson,
                headerMap,
                STATUS_PENDING,
                now,
                null);
    }

    @Override
    public List<OutboxRecord> findByTopic(OutboxTopic topic) {
        return jdbcClient.sql("""
                SELECT event_id, topic, event_key, ce_type, ce_source, ce_time, ce_subject,
                       traceparent, correlation_id, data_class, expires_at,
                       payload_json, headers_json, status, created_at, published_at
                FROM outbox_events
                WHERE topic = :topic
                ORDER BY created_at ASC, event_id ASC
                """)
                .param("topic", topic.topicName())
                .query(this::mapRow)
                .list();
    }

    @Override
    public List<OutboxRecord> findByTopicAndKey(OutboxTopic topic, String eventKey) {
        return jdbcClient.sql("""
                SELECT event_id, topic, event_key, ce_type, ce_source, ce_time, ce_subject,
                       traceparent, correlation_id, data_class, expires_at,
                       payload_json, headers_json, status, created_at, published_at
                FROM outbox_events
                WHERE topic = :topic AND event_key = :eventKey
                ORDER BY created_at ASC, event_id ASC
                """)
                .param("topic", topic.topicName())
                .param("eventKey", eventKey)
                .query(this::mapRow)
                .list();
    }

    @Override
    public List<OutboxRecord> findPending() {
        return jdbcClient.sql("""
                SELECT event_id, topic, event_key, ce_type, ce_source, ce_time, ce_subject,
                       traceparent, correlation_id, data_class, expires_at,
                       payload_json, headers_json, status, created_at, published_at
                FROM outbox_events
                WHERE status = :status
                ORDER BY created_at ASC, event_id ASC
                """)
                .param("status", STATUS_PENDING)
                .query(this::mapRow)
                .list();
    }

    @Override
    @Transactional
    public int markPublished(String eventId) {
        return jdbcClient.sql("""
                UPDATE outbox_events
                SET status = :published, published_at = :now
                WHERE event_id = :eventId AND status = :pending
                """)
                .param("published", STATUS_PUBLISHED)
                .param("now", Timestamp.from(clock.instant()))
                .param("eventId", eventId)
                .param("pending", STATUS_PENDING)
                .update();
    }

    private OutboxRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        String headersJson = rs.getString("headers_json");
        Map<String, String> headers = objectMapper.readValue(headersJson, new TypeReference<>() { });
        return new OutboxRecord(
                rs.getString("event_id"),
                rs.getString("topic"),
                rs.getString("event_key"),
                rs.getString("ce_type"),
                rs.getString("ce_source"),
                toInstant(rs.getTimestamp("ce_time")),
                rs.getString("ce_subject"),
                rs.getString("traceparent"),
                rs.getString("correlation_id"),
                rs.getString("data_class"),
                toInstant(rs.getTimestamp("expires_at")),
                rs.getString("payload_json"),
                headers,
                rs.getString("status"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("published_at")));
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private void assertNoForbiddenPiiFields(String payloadJson) {
        JsonNode root = objectMapper.readTree(payloadJson);
        checkNode(root);
    }

    private void checkNode(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            for (String field : node.propertyNames()) {
                String normalized = field.toLowerCase(Locale.ROOT).replace("_", "");
                if (FORBIDDEN_PII_KEYS.contains(normalized)) {
                    throw new IllegalArgumentException(
                            "ADR-0013 violation: forbidden personal data field '" + field + "' in outbox payload");
                }
                checkNode(node.get(field));
            }
        } else if (node.isArray()) {
            for (JsonNode item : node) {
                checkNode(item);
            }
        }
    }

    private static String defaultTraceparent() {
        String hex32 = UUID.randomUUID().toString().replace("-", "");
        String hex16 = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return "00-" + hex32 + "-" + hex16 + "-01";
    }
}
