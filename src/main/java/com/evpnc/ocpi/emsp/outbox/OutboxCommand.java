package com.evpnc.ocpi.emsp.outbox;

import java.time.Instant;
import java.util.Objects;

/**
 * Command object passed to {@link RoamingOutboxBus} inside an active database transaction.
 */
public record OutboxCommand(
        OutboxTopic topic,
        String eventKey,
        String subject,
        String correlationId,
        String traceparent,
        Instant occurredAt,
        Instant expiresAt,
        Object payload) {

    public OutboxCommand {
        Objects.requireNonNull(topic, "topic must not be null");
        if (eventKey == null || eventKey.isBlank()) {
            throw new IllegalArgumentException("eventKey must not be blank for topic " + topic.topicName());
        }
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("subject must not be blank");
        }
        Objects.requireNonNull(payload, "payload must not be null");
    }
}
