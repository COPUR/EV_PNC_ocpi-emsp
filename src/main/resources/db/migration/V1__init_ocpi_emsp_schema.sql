-- EV_PNC OCPI 2.2.1 eMSP Server initial schema (V1)
-- Compatible with PostgreSQL 16+ and H2 MODE=PostgreSQL for integration testing.

CREATE TABLE partner_credentials (
    partner_id      VARCHAR(64)  PRIMARY KEY,
    tenant_id       VARCHAR(64)  NOT NULL,
    country_code    VARCHAR(2)   NOT NULL,
    party_id        VARCHAR(3)   NOT NULL,
    role            VARCHAR(16)  NOT NULL,
    business_name   VARCHAR(128) NOT NULL,
    partner_url     VARCHAR(512) NOT NULL,
    token_hash      VARCHAR(64)  NOT NULL,
    token_type      VARCHAR(16)  NOT NULL,
    status          VARCHAR(16)  NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_partner_party UNIQUE (country_code, party_id),
    CONSTRAINT uq_partner_token_hash UNIQUE (token_hash)
);

CREATE TABLE locations (
    location_uid    VARCHAR(128) PRIMARY KEY,
    country_code    VARCHAR(2)   NOT NULL,
    party_id        VARCHAR(3)   NOT NULL,
    location_id     VARCHAR(36)  NOT NULL,
    name            VARCHAR(255) NOT NULL,
    address         VARCHAR(255),
    city            VARCHAR(128),
    country         VARCHAR(3)   NOT NULL,
    latitude        VARCHAR(32)  NOT NULL,
    longitude       VARCHAR(32)  NOT NULL,
    publish         BOOLEAN      NOT NULL,
    payload_json    TEXT         NOT NULL,
    last_updated    TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_locations_cpo_id UNIQUE (country_code, party_id, location_id)
);

CREATE TABLE evses (
    evse_uid        VARCHAR(128) PRIMARY KEY,
    location_uid    VARCHAR(128) NOT NULL REFERENCES locations(location_uid) ON DELETE CASCADE,
    evse_id         VARCHAR(48),
    status          VARCHAR(32)  NOT NULL,
    payload_json    TEXT         NOT NULL,
    last_updated    TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_evses_location ON evses (location_uid);

CREATE TABLE tariffs (
    tariff_uid      VARCHAR(128) PRIMARY KEY,
    country_code    VARCHAR(2)   NOT NULL,
    party_id        VARCHAR(3)   NOT NULL,
    tariff_id       VARCHAR(36)  NOT NULL,
    currency        VARCHAR(3)   NOT NULL,
    active          BOOLEAN      NOT NULL,
    payload_json    TEXT         NOT NULL,
    last_updated    TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_tariffs_cpo_id UNIQUE (country_code, party_id, tariff_id)
);

CREATE TABLE tokens (
    token_uid         VARCHAR(64)  PRIMARY KEY,
    tenant_id         VARCHAR(64)  NOT NULL,
    driver_ref        VARCHAR(64)  NOT NULL,
    country_code      VARCHAR(2)   NOT NULL,
    party_id          VARCHAR(3)   NOT NULL,
    token_type        VARCHAR(16)  NOT NULL,
    contract_id       VARCHAR(36)  NOT NULL,
    visual_number     VARCHAR(64),
    issuer            VARCHAR(64)  NOT NULL,
    valid             BOOLEAN      NOT NULL,
    whitelist         VARCHAR(32)  NOT NULL,
    language          VARCHAR(8),
    revocation_reason VARCHAR(128),
    last_updated      TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_tokens_driver ON tokens (driver_ref);
CREATE INDEX idx_tokens_contract ON tokens (contract_id);

CREATE TABLE consent_grants (
    grant_id          VARCHAR(64)  PRIMARY KEY,
    tenant_id         VARCHAR(64)  NOT NULL,
    driver_ref        VARCHAR(64)  NOT NULL,
    partner_id        VARCHAR(64)  NOT NULL,
    purpose_code      VARCHAR(64)  NOT NULL,
    status            VARCHAR(16)  NOT NULL,
    safeguard_valid   BOOLEAN      NOT NULL,
    version           BIGINT       NOT NULL,
    expires_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    synced_at         TIMESTAMP WITH TIME ZONE NOT NULL,
    revocation_reason VARCHAR(128)
);

CREATE INDEX idx_consent_grants_lookup
    ON consent_grants (tenant_id, driver_ref, partner_id, purpose_code);

CREATE TABLE driver_policies (
    driver_ref              VARCHAR(64)  PRIMARY KEY,
    tenant_id               VARCHAR(64)  NOT NULL,
    blocked                 BOOLEAN      NOT NULL,
    max_session_minor_units BIGINT       NOT NULL,
    currency                VARCHAR(3)   NOT NULL,
    allowed_countries       VARCHAR(128),
    updated_at              TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE commands (
    command_uid             VARCHAR(64)  PRIMARY KEY,
    partner_id              VARCHAR(64)  NOT NULL,
    command_type            VARCHAR(32)  NOT NULL,
    token_uid               VARCHAR(64),
    location_id             VARCHAR(36),
    evse_uid                VARCHAR(64),
    session_id              VARCHAR(64),
    authorization_reference VARCHAR(64),
    status                  VARCHAR(32)  NOT NULL,
    result_message          VARCHAR(255),
    created_at              TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at              TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE sessions (
    session_uid             VARCHAR(128) PRIMARY KEY,
    country_code            VARCHAR(2)   NOT NULL,
    party_id                VARCHAR(3)   NOT NULL,
    session_id              VARCHAR(36)  NOT NULL,
    authorization_reference VARCHAR(64)  NOT NULL,
    location_id             VARCHAR(36)  NOT NULL,
    evse_uid                VARCHAR(64)  NOT NULL,
    connector_id            VARCHAR(36)  NOT NULL,
    token_uid               VARCHAR(64)  NOT NULL,
    kwh                     DECIMAL(12, 4) NOT NULL,
    currency                VARCHAR(3)   NOT NULL,
    total_cost_minor        BIGINT       NOT NULL,
    status                  VARCHAR(24)  NOT NULL,
    start_date_time         TIMESTAMP WITH TIME ZONE NOT NULL,
    end_date_time           TIMESTAMP WITH TIME ZONE,
    payload_json            TEXT         NOT NULL,
    last_updated            TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_sessions_cpo_id UNIQUE (country_code, party_id, session_id)
);

CREATE INDEX idx_sessions_payment_id ON sessions (authorization_reference);

CREATE TABLE cdrs (
    cdr_uid                    VARCHAR(128) PRIMARY KEY,
    country_code               VARCHAR(2)   NOT NULL,
    party_id                   VARCHAR(3)   NOT NULL,
    cdr_id                     VARCHAR(36)  NOT NULL,
    authorization_reference    VARCHAR(64)  NOT NULL,
    session_id                 VARCHAR(36),
    token_uid                  VARCHAR(64)  NOT NULL,
    total_energy               DECIMAL(12, 4) NOT NULL,
    total_time                 DECIMAL(12, 4) NOT NULL,
    currency                   VARCHAR(3)   NOT NULL,
    total_cost_excl_vat_minor  BIGINT       NOT NULL,
    total_vat_minor            BIGINT       NOT NULL,
    total_cost_incl_vat_minor  BIGINT       NOT NULL,
    payload_json               TEXT         NOT NULL,
    last_updated               TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_cdrs_cpo_id UNIQUE (country_code, party_id, cdr_id)
);

CREATE INDEX idx_cdrs_payment_id ON cdrs (authorization_reference);

CREATE TABLE outbox_events (
    event_id        VARCHAR(64)  PRIMARY KEY,
    topic           VARCHAR(128) NOT NULL,
    event_key       VARCHAR(128) NOT NULL,
    ce_type         VARCHAR(128) NOT NULL,
    ce_source       VARCHAR(128) NOT NULL,
    ce_time         TIMESTAMP WITH TIME ZONE NOT NULL,
    ce_subject      VARCHAR(128) NOT NULL,
    traceparent     VARCHAR(128) NOT NULL,
    correlation_id  VARCHAR(128) NOT NULL,
    data_class      VARCHAR(32)  NOT NULL,
    expires_at      TIMESTAMP WITH TIME ZONE,
    payload_json    TEXT         NOT NULL,
    headers_json    TEXT         NOT NULL,
    status          VARCHAR(16)  NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at    TIMESTAMP WITH TIME ZONE
);

CREATE INDEX idx_outbox_status_created ON outbox_events (status, created_at);
CREATE INDEX idx_outbox_topic_key ON outbox_events (topic, event_key);
