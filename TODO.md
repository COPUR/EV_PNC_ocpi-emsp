# TODO

- [ ] Integrate `EV_PNC_ocpi-model` Avro schemas and Apicurio Registry serializer (`X-03`) once published.
- [ ] Add Kafka outbox relay worker polling `outbox_events` (`status = PENDING`) and marking `PUBLISHED` (`X-02` / `X-05`).
- [ ] Wire Kafka consumer listeners (with `(consumer, ce_id)` idempotency & DLT) for:
  - `ev.consent.grant-changed.v1` -> `ConsentGrantSyncService`
  - `ev.pnc.contract-changed.v1` -> `TokenService.revokeByEmaid`
  - `ev.policy.policy-changed.v1` -> `ConsentGrantSyncService.upsertDriverPolicy`
- [x] Add outbound `RestClient` + Resilience4j adapter for CPO command dispatch and active token push.
- [ ] Run `EV_PNC_simulator` redelivery & failure kit (`X-07`) and virtual-thread pinning check (`X-10`).
