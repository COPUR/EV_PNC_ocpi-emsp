# EV_PNC_ocpi-emsp Backlog

| ID | Story / Task | Status | Notes |
|---|---|---|---|
| ROA-001 | Core walking skeleton: Java 26 + Spring Boot 4.1.2, Flyway V1, OCPI envelope, `PartnerAuthFilter`, Checkstyle & CI gates | Done | Implemented & verified |
| ROA-002 | OCPI `versions` & `credentials` (`TOKEN_A` -> `TOKEN_C` handshake, rotate, revoke) via `RouterFunctions.route()` | Done | Implemented & verified |
| ROA-003 | OCPI `locations` (incl. EVSE status patch) & `tariffs` with `RoamingOutboxBus` CloudEvents | Done | Implemented & verified |
| ROA-004 | OCPI `tokens` (`RC-GATE-001` selective partner visibility, `RC-GATE-004` grant & EMAID revocation) | Done | Implemented & verified |
| ROA-005 | Real-time `authorize` (policy hook + fail-closed `ConsentGatePort` `RC-GATE-002`, minting `paymentId`) | Done | Implemented & verified |
| ROA-006 | OCPI `commands` callbacks, `sessions` (`paymentId` keyed), and idempotent `cdrs` | Done | Implemented & verified |
| ROA-007 | Kafka outbox relay scheduler + Avro serializer integration with `EV_PNC_ocpi-model` (`X-03`) | Next | Pending `ocpi-model` Avro artifacts |
| ROA-008 | Kafka consumers for `ev.consent.grant-changed.v1`, `ev.pnc.contract-changed.v1`, `ev.policy.policy-changed.v1` | Next | Wire to `ConsentGrantSyncService` & `TokenService` |
| ROA-009 | Outbound CPO HTTP client (`RestClient` + Resilience4j) for `START_SESSION`/`STOP_SESSION` & token push | Done | Implemented (`outbound` package + tests) |
| ROA-010 | OCPI 2.3.0 additive compatibility layer & simulator redelivery kit (`X-07`) verification | Planned | Wave 2 |
