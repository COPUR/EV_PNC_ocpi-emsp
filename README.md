# EV_PNC_ocpi-emsp

OCPI 2.2.1 eMSP server for the **EV_PNC** platform (`ROA` Squad, Apache-2.0).

Built on **Java 26 + Spring Boot 4.1.2** (Gradle `9.8.2`, zero Kotlin per `ADR-0012 rev 0.4`) with Spring MVC `RouterFunction<ServerResponse>`, virtual threads (`ADR-0012`), Flyway-managed PostgreSQL schema (`V1__init_ocpi_emsp_schema.sql`), and a JDBC Transactional Outbox (`RoamingOutboxBus`, `ADR-0010` / `ADR-0011`).

## Architecture & Modules (`com.evpnc.ocpi.emsp`)

- **Security & Envelope (`shared`, `security`):**
  - `OcpiResponse<T>` standard OCPI 2.2.1 envelope (`data`, `status_code`, `status_message`, `timestamp`).
  - `OcpiExceptionHandler` (`@RestControllerAdvice` + functional `errorFilter()`) translating all errors into sanitized OCPI JSON without stack traces.
  - `PartnerAuthFilter` enforcing `Authorization: Token <base64-or-raw>` with SHA-256 credential hashing, `TOKEN_A` scope restriction, `TOKEN_C` steady-state authentication, and party ownership checks.
- **Transactional Outbox (`outbox`):**
  - `RoamingOutboxBus` (`JdbcRoamingOutboxBus`) atomically writes domain facts and CloudEvents headers (`ce_id`, `ce_type`, `ce_source`, `ce_time`, `ce_subject`, `traceparent`, `correlationid`, `dataclass`, optional `expires`) inside the business transaction, enforcing `ADR-0013` PII exclusion:
    - `ev.roaming.location-changed.v1` (key: `locationUid`)
    - `ev.roaming.evse-status-changed.v1` (key: `evseUid`)
    - `ev.roaming.tariff-changed.v1` (key: `tariffUid`)
    - `ev.roaming.token-changed.v1` (key: `tokenUid`)
    - `ev.roaming.session-updated.v1` (key: `paymentId`)
    - `ev.roaming.cdr-received.v1` (key: `paymentId`)
- **Consent & Policy Ports (`consent`):**
  - `ConsentGatePort` (`JdbcConsentGateAdapter`): **fail-closed** (`RC-GATE-001`, `RC-GATE-002`, `RC-GATE-003`) evaluation over the local `consent_grants` read model (missing, revoked, expired, unsafeguarded, stale > TTL, or unavailable yields `DENY`).
  - `PolicyHookPort` (`JdbcPolicyHookAdapter`): driver block, credit limit, and country allowlist checks.
- **Outbound CPO Client (`outbound`):**
  - `CpoOutboundPort` (`RestClientCpoOutboundAdapter`): virtual-thread-friendly Spring `RestClient` (`JdkClientHttpRequestFactory`) wrapped with per-partner Resilience4j `CircuitBreaker` and `Retry` (`ocpi.outbound.*`) for OCPI 2.2.1 `POST /commands/{START_SESSION,STOP_SESSION}` and `PUT`/`PATCH /tokens/{country_code}/{party_id}/{token_uid}`.
  - `CpoCommandDispatchService` & `CpoTokenPushService`: orchestrate outbound command lifecycle correlation (`response_url`) and active token push / revocation propagation while enforcing `RC-GATE-001` consent and the non-pushable `EMAID` rule.
- **OCPI 2.2.1 Modules (all routed via `RouterFunctions.route()`):**
  - `versions` (`GET /ocpi/versions`, `GET /ocpi/2.2.1`)
  - `credentials` (`GET/POST/PUT/DELETE /ocpi/2.2.1/credentials` for `TOKEN_A` -> `TOKEN_C` handshake, rotation, and revocation)
  - `locations` (`PUT/PATCH/GET /ocpi/2.2.1/locations/{countryCode}/{partyId}/{locationId}`, `PATCH/GET .../locations/.../{evseUid}`)
  - `tariffs` (`PUT/GET/DELETE /ocpi/2.2.1/tariffs/{countryCode}/{partyId}/{tariffId}`)
  - `tokens` (`GET /ocpi/2.2.1/tokens` with `RC-GATE-001` selective partner visibility & non-pushable EMAID rule, plus `RC-GATE-004` grant & EMAID revocation propagation)
  - `authorize` (`POST /ocpi/2.2.1/tokens/{tokenUid}/authorize` and `POST /ocpi/2.2.1/authorize`, minting `paymentId` only on `PERMIT`)
  - `commands` (`POST /ocpi/2.2.1/commands/{command}/{uid}` async CPO callback, `GET /ocpi/2.2.1/commands/{uid}`)
  - `sessions` (`PUT/PATCH/GET /ocpi/2.2.1/sessions/{countryCode}/{partyId}/{sessionId}`)
  - `cdrs` (`POST /ocpi/2.2.1/cdrs` idempotent ingestion keyed by `(country_code, party_id, cdr_id)`, `GET /ocpi/2.2.1/cdrs/{countryCode}/{partyId}/{cdrId}`)

## Build & Verification

```bash
./gradlew clean check --no-daemon
```

- Uses PostgreSQL in production (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`) and H2 `MODE=PostgreSQL` for local/CI verification with Flyway migrations.
- Checkstyle (`config/checkstyle/checkstyle.xml`) runs with `maxWarnings = 0`.
- Apache-2.0 licensed (`LICENSE`).
