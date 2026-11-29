package com.evpnc.ocpi.emsp.outbox;

import java.util.List;

/**
 * Transactional Outbox port emitting canonical EV_PNC roaming domain events (ADR-0011).
 */
public interface RoamingOutboxBus {

    OutboxRecord publish(OutboxCommand command);

    List<OutboxRecord> findByTopic(OutboxTopic topic);

    List<OutboxRecord> findByTopicAndKey(OutboxTopic topic, String eventKey);

    List<OutboxRecord> findPending();

    int markPublished(String eventId);
}
