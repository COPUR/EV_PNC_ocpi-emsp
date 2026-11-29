package com.evpnc.ocpi.emsp.outbox;

/**
 * Canonical Kafka topics owned by ocpi-emsp (ADR-0010, topics.csv).
 */
public enum OutboxTopic {

    LOCATION_CHANGED("ev.roaming.location-changed.v1", "public", "locationUid"),
    EVSE_STATUS_CHANGED("ev.roaming.evse-status-changed.v1", "public", "evseUid"),
    TARIFF_CHANGED("ev.roaming.tariff-changed.v1", "public", "tariffUid"),
    TOKEN_CHANGED("ev.roaming.token-changed.v1", "pseudonymous", "tokenUid"),
    SESSION_UPDATED("ev.roaming.session-updated.v1", "pseudonymous", "paymentId"),
    CDR_RECEIVED("ev.roaming.cdr-received.v1", "pseudonymous", "paymentId");

    private final String topicName;
    private final String dataClass;
    private final String partitionKeyName;

    OutboxTopic(String topicName, String dataClass, String partitionKeyName) {
        this.topicName = topicName;
        this.dataClass = dataClass;
        this.partitionKeyName = partitionKeyName;
    }

    public String topicName() {
        return topicName;
    }

    public String dataClass() {
        return dataClass;
    }

    public String partitionKeyName() {
        return partitionKeyName;
    }
}
