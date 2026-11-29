package com.evpnc.ocpi.emsp.outbox;

import java.time.Instant;
import java.util.Map;

/**
 * Persisted transactional outbox row representing a single domain event.
 */
public record OutboxRecord(
        String eventId,
        String topic,
        String eventKey,
        String ceType,
        String ceSource,
        Instant ceTime,
        String ceSubject,
        String traceparent,
        String correlationId,
        String dataClass,
        Instant expiresAt,
        String payloadJson,
        Map<String, String> headers,
        String status,
        Instant createdAt,
        Instant publishedAt) {
}
