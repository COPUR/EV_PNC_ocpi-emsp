# EV_PNC_ocpi-emsp

OCPI 2.2.1 eMSP server and single-writer roaming event producer for the **EV_PNC** platform (`ROA` Squad, Apache-2.0).

## 1. Point of View and value pitch

- **Point of view:** `EV_PNC_ocpi-emsp` is the platform's direct bilateral OCPI 2.2.1 edge — a conformist protocol host and fail-closed privacy/policy gatekeeper that isolates internal services from CPO-side OCPI 2.2.1 quirks while translating sessions, locations, tariffs, tokens, and CDRs into the canonical `EV_PNC_ocpi-model` language.
- **Business value:** Delivers corridor coverage across Turkish CPOs that are not on roaming hubs (`ADR-0005`, `K1`), enforces fail-closed KVKK driver consent (`RC-GATE-001..004`) before any token or authorization leaves the platform, and ensures single-writer CDR integrity so payments and invoicing never double-bill.
- **Product value:** Exposes a full OCPI 2.2.1 eMSP surface (`versions`, `credentials`, `locations`, `tariffs`, `tokens`, `authorize`, `commands`, `sessions`, `cdrs`) backed by Flyway PostgreSQL persistence and a JDBC transactional outbox (`RoamingOutboxBus`) publishing the six canonical `ev.roaming.*` facts.

## 2. Exposed services and contracts

The table below reflects the repository manifest state. CI fails if it drifts once manifest automation (`PLT-71` / `PLT-75`) is enabled after the `PLT-76` two-repo pilot.

| Service | Interface (REST / event / MCP) | Version | Exposure (public / partner / internal) | Spec (Swagger / OpenAPI / AsyncAPI / MCP) | ASP catalog |
|---|---|---|---|---|---|
| `ocpi-emsp-server` OCPI 2.2.1 eMSP | REST (`/ocpi/versions`, `/ocpi/2.2.1/{credentials,locations,tariffs,tokens,authorize,commands,sessions,cdrs}`) | `2.2.1` | partner | pending — OpenAPI `3.1.0` profile spec not yet checked in | gated on `PLT-76` pilot |
| `ocpi-emsp-server` roaming events | Kafka events (`ev.roaming.{location-changed,evse-status-changed,tariff-changed,token-changed,session-updated,cdr-received}.v1`) | `v1` | internal | pending — AsyncAPI `3.0.0` / Avro schema in `EV_PNC_ocpi-model` (`X-03`) | gated on `PLT-76` pilot |

## 3. ASP registration (Api-Souq-Plus)

- **Manifest:** none yet — manifest filename (`api-manifest.yaml` / `.api-manifest.yaml`) and schema are governed by `PLT-70` and the `PLT-76` two-repo pilot.
- **Last registered:** not yet registered — ASP catalog integration and automated README badge updates are gated on the `PLT-76` pilot (`EV_PnC_Consent_contracts` + one runtime service); bulk pushes across 81 repositories are prohibited.
- **How it stays current:** Once `PLT-76` lands, a GitHub App scoped exclusively to `COPUR/Api-Souq-Plus` (no cross-repo write PATs) will open or update a per-service shard PR on every push to `main` and every release tag. Re-import is idempotent (unchanged SHA/specs produce no diff), OpenAPI `3.x` is normalized to `3.1`, and this badge/version line will be updated automatically rather than by hand.

## 4. Architecture Vision (BDAT)

- **Vision last reviewed:** `2026-12-04 Europe/Istanbul` — Drafted under `ROA-46` (`application-architect`); pending layer-owner reviews — Business: `business-architect`; Data: `data-architect`; Application: `application-architect`; Technology: `technology-architect`; Pipeline: `cicd-devsecops`. Next review due `2027-06-02` (180-day target-4 cadence).
- **ADRs and diagrams:** [ADR-0001 Translate at the edge](https://github.com/COPUR/EV_PNC_docs/blob/main/docs/adr/0001-translate-at-the-edge.md), [ADR-0005 Hub sequencing](https://github.com/COPUR/EV_PNC_docs/blob/main/docs/adr/0005-hub-sequencing.md), [ADR-0010 Event contracts](https://github.com/COPUR/EV_PNC_docs/blob/main/docs/architecture/kafka-backend/adr/0010-event-contracts-and-topic-conventions.md), [ADR-0011 Delivery & outbox](https://github.com/COPUR/EV_PNC_docs/blob/main/docs/architecture/kafka-backend/adr/0011-delivery-guarantees-and-sagas.md), [ADR-0012 rev 0.5 Runtime](https://github.com/COPUR/EV_PNC_docs/blob/main/docs/architecture/kafka-backend/adr/0012-runtime-and-frameworks.md), and [PnC Authorize Sequence](https://github.com/COPUR/EV_PNC_docs/blob/main/docs/architecture/diagrams/pnc-roaming-authorize-sequence.svg).

```mermaid
flowchart LR
    CPO["Bilateral CPOs\n(OCPI 2.2.1)"] -->|"PartnerAuthFilter\nTOKEN_A / TOKEN_C"| Router["Spring MVC RouterFunction\n(/ocpi/2.2.1/*)"]
    Router --> Consent["ConsentGatePort\n(fail-closed DENY)"]
    Router --> Policy["PolicyHookPort"]
    Router --> PG[("PostgreSQL + Flyway\n(V1__init_ocpi_emsp_schema.sql)")]
    PG --> Outbox["RoamingOutboxBus\n(6 ev.roaming.*.v1 topics)"]
    Outbox -->|"Kafka (target)"| Consumers["telemetry, pricing, payments,\ninvoicing, hub-gateway, analytics"]
```

### 4.1 Business (owner: business-architect)

- **Current state:** Implements bilateral OCPI 2.2.1 eMSP onboarding (`TOKEN_A` -> `TOKEN_C` credential exchange/rotation/revocation), locations/tariffs/tokens synchronization, real-time authorization (`paymentId` minted only on `PERMIT`), async command callbacks, session updates, and idempotent CDR intake (`CP-ACCESS-001..002`, `P1-07`, `P1-10`).
- **Target vision:** Reach depth `4` (`business-depth-map.md`) with verified bilateral CPO pilot connections (Fallback Option E readiness per `go-no-go.md`), documented CPO onboarding and session journeys, and `KPI-1`/`KPI-5`/`KPI-6` telemetry hooks.
- **Gaps:** Outbound CPO command dispatch & active token push (`EV_PNC_ocpi-emsp#4` in review); driver/operator journeys and bilateral CPO SLA profiles (`TR-08`/`K1`) remain open.

### 4.2 Data (owner: data-architect)

- **Current state:** Flyway-managed PostgreSQL schema (`src/main/resources/db/migration/V1__init_ocpi_emsp_schema.sql`) with SHA-256 credential hashing, idempotent CDR deduplication by `(country_code, party_id, cdr_id)`, local `consent_grants` read model, and `RoamingOutboxBus` (`JdbcRoamingOutboxBus`) writing CloudEvents headers (`ce_id`, `traceparent`, `correlationid`, `dataclass`) with `ADR-0013` PII exclusion across 6 topics (`location-changed`, `evse-status-changed`, `tariff-changed`, `token-changed`, `session-updated`, `cdr-received`).
- **Target vision:** Relay transactional outbox rows to Kafka 4.3.2 KRaft with Avro `BACKWARD_TRANSITIVE` schemas (`X-03`), consume `ev.consent.grant-changed.v1`, `ev.policy.policy-changed.v1`, and `ev.pnc.contract-changed.v1`, and ingest normalized hub CDRs into the single-writer CDR port (`DP-1`).
- **Gaps:** Kafka relay and inbound consumers (`grant-changed`, `policy-changed`, `contract-changed`) + hub CDR ingest port are not yet wired (`X-02` / `X-03`); `components.csv` dependency on `EV_PNC_ocpi-model` is not yet bound via published Maven artifact (`M-01`).

### 4.3 Application (owner: application-architect)

- **Current state:** Functional Spring MVC `RouterFunction<ServerResponse>` endpoints on virtual threads, standard `OcpiResponse<T>` envelope, sanitized `OcpiExceptionHandler` (no stack traces), `PartnerAuthFilter`, fail-closed `ConsentGatePort` (`JdbcConsentGateAdapter`), and `PolicyHookPort`. Aligns with `components_v2_1.csv` (`ocpi-emsp-server`, `Ca=0 Ce=3 I=1.00`, depends on `ocpi-model;policy-api;consent-contracts`).
- **Target vision:** Publish an explicit `OpenAPI 3.1.0` contract for the bilateral OCPI 2.2.1 partner profile and hub CDR ingest port, wire `EV_PNC_ocpi-model` Java 26 bindings (`M-01`), and verify redelivery/outbox behavior with `EV_PNC_simulator` (`X-07`).
- **Gaps:** No `openapi/` spec file yet; outbound `RestClient`/Resilience4j CPO adapter is still in open PR (`#4`); hub CDR ingest port (`P1-10`) and consumer-driven consent tests remain pending.

### 4.4 Technology (owner: technology-architect; cicd-devsecops for the pipeline)

- **Current state:** Java `26` toolchain + Spring Boot `4.1.2` + `io.spring.dependency-management` `1.1.7` + Gradle `9.8.2` + Checkstyle `10.26.1` (`maxWarnings = 0`, `config/checkstyle/checkstyle.xml`) + Flyway + PostgreSQL runtime / H2 `MODE=PostgreSQL` test harness. `Dockerfile` uses `FROM eclipse-temurin:25-jre-alpine` with non-root `USER 10001`. CI runs `./gradlew clean check --no-daemon`, `EV_PNC_infra-modules@f00e29f8` (`forbid-python: true`, `gitleaks`), and `review / verdict` pinned to `36e19a31` (`req-id-pattern: ""`).
- **Target vision:** Align Java compile target (`options.release.set(25)` or `eclipse-temurin:26-jre-alpine`), enforce JaCoCo `>= 85%` coverage, emit OpenTelemetry `traceparent` spans (`ADR-0022`, `ADR-0023`), and deploy to Türkiye dual-region Managed Kubernetes (`tr-istanbul-1` + `tr-ankara-1`, `ADR-0020`).
- **Gaps:** `Dockerfile` (`eclipse-temurin:25-jre-alpine`) mismatches Java `26` compilation bytecode (`build.gradle` lacks `options.release.set(25)`); JaCoCo coverage gate and `COPUR/cvedetector` Helm/K8s manifests remain open.

## 5. Domain position, rules, KPIs and compliance

- **Domain position:** `Roaming / OCPI eMSP Server` (`EV_PNC_ocpi-emsp`, Supporting domain, target depth `4`). Neighbours: bilateral CPOs (`Open Host Service` / `Conformist` to OCPI 2.2.1), `EV_PNC_ocpi-model` (`Published Language`), `EV_PnC_Consent_decision` & `EV_PnC_Consent_registry` (`Customer-Supplier`, fail-closed `ConsentGatePort`), `EV_PNC_policy-engine` (`PolicyHookPort`), and downstream consumers (`telemetry`, `pricing`, `payments`, `invoicing`, `hub-gateway`, `pilot-analytics`).
- **Key business rules:**
  - `RC-GATE-001`, `RC-GATE-002`, `RC-GATE-003`, `RC-GATE-004`: Fail-closed consent gating on token sync/authorization (`DENY` on missing, revoked, expired, stale, or unavailable grant) and immediate EMAID/grant invalidation propagation.
  - `DP-1` / `ADR-0010`: Single writer of all six `ev.roaming.*.v1` topics across bilateral and hub channels.
  - `DP-8`: `paymentId` (= OCPI `authorization_reference`) minted only on `PERMIT` and used as idempotency correlation key; CDRs deduplicated by `(country_code, party_id, cdr_id)`.
  - `CP-ACCESS-001..002`: Bilateral OCPI 2.2.1 access channel and guest `AD_HOC_USER` support.
- **KPIs:** Supplies authoritative session/CDR/status facts for **`KPI-1`**, **`KPI-3`**, **`KPI-5`**, **`KPI-6`**, **`KPI-7`**, and **`K1`** ([EV_PNC_docs `kpis.md`](https://github.com/COPUR/EV_PNC_docs/blob/main/docs/pilot/kpis.md)).
- **Regulatory notes:** `KVKK Law No. 6698` & `RC-NFR-002` (Türkiye residency, SHA-256 credential hashing, `ADR-0013` PII exclusion on Kafka); OCPI `2.2.1` spec compliance (CC BY-ND 4.0); bilateral CPO commercial contracts and `TR-01`/`TR-05` legal review remain open.
- **Requirements:** [EV_PNC_docs `spec.md`](https://github.com/COPUR/EV_PNC_docs/blob/main/docs/pilot/spec.md) (`CP-ACCESS-001..003`, `CP-DATA-001`), [EV_PnC_Consent_docs](https://github.com/COPUR/EV_PnC_Consent_docs) (`RC-GATE-001..004`), and [BACKLOG.md](BACKLOG.md).
- **Business-depth rating:** `3` (Target `4`) — last reviewed `2026-12-04 Europe/Istanbul` by `application-architect` (`ROA-46`, pending `business-architect` and remaining BDAT layer-owner reviews). Next pass due `2027-06-02`.

## Build & Verification

```bash
./gradlew clean check --no-daemon
```

- Uses PostgreSQL in production (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`) and H2 `MODE=PostgreSQL` for local/CI verification with Flyway migrations.
- Checkstyle ([config/checkstyle/checkstyle.xml](config/checkstyle/checkstyle.xml)) runs with `maxWarnings = 0`.
- Apache-2.0 licensed (`LICENSE`).
