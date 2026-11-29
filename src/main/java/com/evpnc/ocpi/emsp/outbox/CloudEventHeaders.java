package com.evpnc.ocpi.emsp.outbox;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * CloudEvents Kafka header envelope per ADR-0010.
 */
public record CloudEventHeaders(
        String ceId,
        String ceType,
        String ceSource,
        Instant ceTime,
        String ceSubject,
        String traceparent,
        String correlationId,
        String dataClass,
        Instant expires) {

    public Map<String, String> toHeaderMap() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("ce_id", ceId);
        headers.put("ce_type", ceType);
        headers.put("ce_source", ceSource);
        headers.put("ce_time", ceTime.toString());
        headers.put("ce_subject", ceSubject);
        headers.put("traceparent", traceparent);
        headers.put("correlationid", correlationId);
        headers.put("dataclass", dataClass);
        if (expires != null) {
            headers.put("expires", expires.toString());
        }
        return Map.copyOf(headers);
    }
}
