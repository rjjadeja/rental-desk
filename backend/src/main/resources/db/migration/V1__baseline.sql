CREATE EXTENSION IF NOT EXISTS btree_gist;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE tenant (
    id                 uuid PRIMARY KEY,
    name               varchar(120) NOT NULL,
    slug               varchar(50)  NOT NULL,
    timezone           varchar(64)  NOT NULL,
    currency           varchar(3)   NOT NULL,
    description        varchar(500),
    contact_phone      varchar(30),
    contact_email      varchar(254),
    pickup_time        time         NOT NULL DEFAULT '10:00',
    return_time        time         NOT NULL DEFAULT '18:00',
    hold_hours         integer      NOT NULL DEFAULT 24,
    quote_valid_days   integer      NOT NULL DEFAULT 7,
    advance_percent    numeric(5,2) NOT NULL DEFAULT 25.00,
    late_fee_type      varchar(24)  NOT NULL DEFAULT 'PERCENT_OF_DAILY_RATE',
    late_fee_value     numeric(12,2) NOT NULL DEFAULT 100.00,
    late_grace_minutes integer      NOT NULL DEFAULT 60,
    is_demo            boolean      NOT NULL DEFAULT false,
    demo_reset_at      timestamptz,
    created_at         timestamptz  NOT NULL DEFAULT now(),
    updated_at         timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_tenant_slug UNIQUE (slug),
    CONSTRAINT ck_tenant_slug CHECK (slug ~ '^[a-z0-9][a-z0-9-]{1,48}[a-z0-9]$'),
    CONSTRAINT ck_tenant_currency CHECK (currency IN ('INR','USD','EUR','GBP','AUD','CAD','SGD','AED')),
    CONSTRAINT ck_tenant_times CHECK (return_time > pickup_time),
    CONSTRAINT ck_tenant_hold_hours CHECK (hold_hours BETWEEN 1 AND 168),
    CONSTRAINT ck_tenant_quote_days CHECK (quote_valid_days BETWEEN 1 AND 60),
    CONSTRAINT ck_tenant_advance CHECK (advance_percent BETWEEN 0 AND 100),
    CONSTRAINT ck_tenant_late_type CHECK (late_fee_type IN ('NONE','PERCENT_OF_DAILY_RATE','FLAT_PER_DAY')),
    CONSTRAINT ck_tenant_late_value CHECK (late_fee_value >= 0),
    CONSTRAINT ck_tenant_late_percent CHECK (late_fee_type <> 'PERCENT_OF_DAILY_RATE' OR late_fee_value <= 500),
    CONSTRAINT ck_tenant_grace CHECK (late_grace_minutes BETWEEN 0 AND 1440)
);
CREATE UNIQUE INDEX uq_tenant_single_demo ON tenant (is_demo) WHERE is_demo;

CREATE TABLE app_user (
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenant (id),
    name          varchar(120) NOT NULL,
    email         varchar(254) NOT NULL,
    password_hash varchar(100) NOT NULL,
    role          varchar(10)  NOT NULL,
    active        boolean      NOT NULL DEFAULT true,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    updated_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_app_user_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_app_user_email UNIQUE (tenant_id, email),
    CONSTRAINT ck_app_user_email CHECK (email = lower(email)),
    CONSTRAINT ck_app_user_role CHECK (role IN ('OWNER','STAFF'))
);
CREATE INDEX ix_app_user_email ON app_user (email);

CREATE TABLE refresh_token (
    id                uuid PRIMARY KEY,
    tenant_id         uuid        NOT NULL,
    user_id           uuid        NOT NULL,
    family_id         uuid        NOT NULL,
    token_hash        varchar(64) NOT NULL,
    issued_at         timestamptz NOT NULL,
    expires_at        timestamptz NOT NULL,
    family_expires_at timestamptz NOT NULL,
    rotated_at        timestamptz,
    revoked_at        timestamptz,
    CONSTRAINT uq_refresh_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_refresh_token_user FOREIGN KEY (tenant_id, user_id) REFERENCES app_user (tenant_id, id)
);
CREATE INDEX ix_refresh_token_family ON refresh_token (family_id);
CREATE INDEX ix_refresh_token_user ON refresh_token (user_id);
CREATE INDEX ix_refresh_token_expiry ON refresh_token (expires_at);

CREATE TABLE item (
    id             uuid PRIMARY KEY,
    tenant_id      uuid          NOT NULL REFERENCES tenant (id),
    name           varchar(120)  NOT NULL,
    description    varchar(1000),
    kind           varchar(10)   NOT NULL,
    daily_rate     numeric(12,2) NOT NULL,
    deposit        numeric(12,2) NOT NULL DEFAULT 0,
    buffer_hours   integer       NOT NULL DEFAULT 0,
    total_quantity integer,
    active         boolean       NOT NULL DEFAULT true,
    version        integer       NOT NULL DEFAULT 0,
    created_at     timestamptz   NOT NULL DEFAULT now(),
    updated_at     timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT uq_item_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT ck_item_kind CHECK (kind IN ('UNIQUE','BULK')),
    CONSTRAINT ck_item_rate CHECK (daily_rate BETWEEN 0 AND 1000000),
    CONSTRAINT ck_item_deposit CHECK (deposit BETWEEN 0 AND 1000000),
    CONSTRAINT ck_item_buffer CHECK (buffer_hours BETWEEN 0 AND 720),
    CONSTRAINT ck_item_quantity CHECK (
        (kind = 'BULK' AND total_quantity IS NOT NULL AND total_quantity BETWEEN 0 AND 100000)
        OR (kind = 'UNIQUE' AND total_quantity IS NULL))
);
CREATE UNIQUE INDEX uq_item_name ON item (tenant_id, lower(name)) WHERE active;
CREATE INDEX ix_item_name_trgm ON item USING gin (lower(name) gin_trgm_ops);

CREATE TABLE item_unit (
    id         uuid PRIMARY KEY,
    tenant_id  uuid        NOT NULL,
    item_id    uuid        NOT NULL,
    tag        varchar(60) NOT NULL,
    condition  varchar(16) NOT NULL DEFAULT 'GOOD',
    notes      varchar(500),
    active     boolean     NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_item_unit_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_item_unit_tag UNIQUE (item_id, tag),
    CONSTRAINT fk_item_unit_item FOREIGN KEY (tenant_id, item_id) REFERENCES item (tenant_id, id),
    CONSTRAINT ck_item_unit_condition CHECK (condition IN ('GOOD','WORN','NEEDS_REPAIR'))
);

CREATE TABLE customer (
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL REFERENCES tenant (id),
    name       varchar(120) NOT NULL,
    phone      varchar(30),
    phone_key  varchar(10),
    email      varchar(254),
    notes      varchar(2000),
    source     varchar(10)  NOT NULL DEFAULT 'STAFF',
    created_at timestamptz  NOT NULL DEFAULT now(),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_customer_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT ck_customer_email CHECK (email = lower(email)),
    CONSTRAINT ck_customer_source CHECK (source IN ('STAFF','PUBLIC'))
);
CREATE INDEX ix_customer_tenant_name ON customer (tenant_id, lower(name));
CREATE INDEX ix_customer_phone_key ON customer (tenant_id, phone_key);

CREATE TABLE booking (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid          NOT NULL REFERENCES tenant (id),
    reference          varchar(9)    NOT NULL,
    customer_id        uuid          NOT NULL,
    status             varchar(12)   NOT NULL,
    source             varchar(10)   NOT NULL,
    start_at           timestamptz   NOT NULL,
    end_at             timestamptz   NOT NULL,
    rental_days        integer       NOT NULL,
    daily_total        numeric(12,2) NOT NULL,
    rental_total       numeric(12,2) NOT NULL,
    deposit_total      numeric(12,2) NOT NULL,
    advance_due        numeric(12,2) NOT NULL,
    late_fee_type      varchar(24)   NOT NULL,
    late_fee_value     numeric(12,2) NOT NULL,
    late_grace_minutes integer       NOT NULL,
    late_fee_total     numeric(12,2) NOT NULL DEFAULT 0,
    damage_total       numeric(12,2) NOT NULL DEFAULT 0,
    deposit_applied    numeric(12,2) NOT NULL DEFAULT 0,
    written_off        numeric(12,2) NOT NULL DEFAULT 0,
    hold_expires_at    timestamptz,
    confirmed_at       timestamptz,
    handed_over_at     timestamptz,
    returned_at        timestamptz,
    closed_at          timestamptz,
    cancelled_at       timestamptz,
    expired_at         timestamptz,
    overdue_flagged_at timestamptz,
    cancel_reason      varchar(500),
    notes              varchar(2000),
    idempotency_key    varchar(100),
    created_by         uuid,
    created_at         timestamptz   NOT NULL DEFAULT now(),
    updated_at         timestamptz   NOT NULL DEFAULT now(),
    version            integer       NOT NULL DEFAULT 0,
    CONSTRAINT uq_booking_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_booking_reference UNIQUE (tenant_id, reference),
    CONSTRAINT uq_booking_idempotency UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT fk_booking_customer FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
    CONSTRAINT fk_booking_created_by FOREIGN KEY (tenant_id, created_by) REFERENCES app_user (tenant_id, id),
    CONSTRAINT ck_booking_status CHECK (status IN
        ('QUOTE','HOLD','CONFIRMED','HANDED_OVER','RETURNED','CLOSED','CANCELLED','EXPIRED')),
    CONSTRAINT ck_booking_source CHECK (source IN ('STAFF','ENQUIRY','PUBLIC')),
    CONSTRAINT ck_booking_period CHECK (end_at > start_at),
    CONSTRAINT ck_booking_days CHECK (rental_days BETWEEN 1 AND 92),
    CONSTRAINT ck_booking_amounts CHECK (
        daily_total >= 0 AND rental_total >= 0 AND deposit_total >= 0 AND advance_due >= 0
        AND advance_due <= rental_total AND late_fee_total >= 0 AND damage_total >= 0
        AND deposit_applied >= 0 AND written_off >= 0),
    CONSTRAINT ck_booking_late_type CHECK (late_fee_type IN ('NONE','PERCENT_OF_DAILY_RATE','FLAT_PER_DAY')),
    CONSTRAINT ck_booking_hold CHECK (status <> 'HOLD' OR hold_expires_at IS NOT NULL),
    CONSTRAINT ck_booking_confirmed CHECK (
        status NOT IN ('CONFIRMED','HANDED_OVER','RETURNED','CLOSED') OR confirmed_at IS NOT NULL),
    CONSTRAINT ck_booking_handed_over CHECK (
        status NOT IN ('HANDED_OVER','RETURNED','CLOSED') OR handed_over_at IS NOT NULL),
    CONSTRAINT ck_booking_returned CHECK (
        status NOT IN ('RETURNED','CLOSED') OR (returned_at IS NOT NULL AND returned_at > handed_over_at)),
    CONSTRAINT ck_booking_closed CHECK (status <> 'CLOSED' OR closed_at IS NOT NULL)
);
CREATE INDEX ix_booking_tenant_status_start ON booking (tenant_id, status, start_at);
CREATE INDEX ix_booking_tenant_created ON booking (tenant_id, created_at DESC);
CREATE INDEX ix_booking_customer ON booking (tenant_id, customer_id, start_at DESC);
CREATE INDEX ix_booking_hold_expiry ON booking (hold_expires_at) WHERE status = 'HOLD';
CREATE INDEX ix_booking_out ON booking (end_at) WHERE status = 'HANDED_OVER';

CREATE TABLE quote (
    id          uuid PRIMARY KEY,
    tenant_id   uuid          NOT NULL,
    source_text varchar(2000),
    parsed_json jsonb,
    total       numeric(12,2) NOT NULL,
    valid_until timestamptz   NOT NULL,
    ai_used     boolean       NOT NULL DEFAULT false,
    created_by  uuid,
    created_at  timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_quote_booking FOREIGN KEY (tenant_id, id) REFERENCES booking (tenant_id, id),
    CONSTRAINT fk_quote_created_by FOREIGN KEY (tenant_id, created_by) REFERENCES app_user (tenant_id, id),
    CONSTRAINT ck_quote_total CHECK (total >= 0)
);
CREATE INDEX ix_quote_valid_until ON quote (valid_until);

CREATE TABLE booking_line (
    id           uuid PRIMARY KEY,
    tenant_id    uuid          NOT NULL,
    booking_id   uuid          NOT NULL,
    item_id      uuid          NOT NULL,
    quantity     integer       NOT NULL,
    rate         numeric(12,2) NOT NULL,
    deposit      numeric(12,2) NOT NULL,
    buffer_hours integer       NOT NULL,
    CONSTRAINT uq_booking_line_ref UNIQUE (tenant_id, booking_id, id),
    CONSTRAINT uq_booking_line_item UNIQUE (booking_id, item_id),
    CONSTRAINT fk_booking_line_booking FOREIGN KEY (tenant_id, booking_id) REFERENCES booking (tenant_id, id),
    CONSTRAINT fk_booking_line_item FOREIGN KEY (tenant_id, item_id) REFERENCES item (tenant_id, id),
    CONSTRAINT ck_booking_line_values CHECK (
        quantity BETWEEN 1 AND 100000 AND rate >= 0 AND deposit >= 0 AND buffer_hours >= 0)
);
CREATE INDEX ix_booking_line_item ON booking_line (tenant_id, item_id);

CREATE TABLE unit_reservation (
    id              uuid PRIMARY KEY,
    tenant_id       uuid        NOT NULL,
    unit_id         uuid        NOT NULL,
    booking_id      uuid        NOT NULL,
    booking_line_id uuid        NOT NULL,
    period          tstzrange   NOT NULL,
    active          boolean     NOT NULL DEFAULT true,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT fk_unit_reservation_unit FOREIGN KEY (tenant_id, unit_id) REFERENCES item_unit (tenant_id, id),
    CONSTRAINT fk_unit_reservation_line FOREIGN KEY (tenant_id, booking_id, booking_line_id)
        REFERENCES booking_line (tenant_id, booking_id, id),
    CONSTRAINT ck_unit_reservation_period CHECK (
        NOT isempty(period) AND lower_inc(period) AND NOT upper_inc(period)
        AND NOT lower_inf(period) AND NOT upper_inf(period)),
    CONSTRAINT ex_unit_reservation_no_overlap
        EXCLUDE USING gist (unit_id WITH =, period WITH &&) WHERE (active)
);
CREATE INDEX ix_unit_reservation_booking ON unit_reservation (tenant_id, booking_id);

CREATE TABLE bulk_reservation (
    id              uuid PRIMARY KEY,
    tenant_id       uuid        NOT NULL,
    item_id         uuid        NOT NULL,
    booking_id      uuid        NOT NULL,
    booking_line_id uuid        NOT NULL,
    quantity        integer     NOT NULL,
    period          tstzrange   NOT NULL,
    active          boolean     NOT NULL DEFAULT true,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT fk_bulk_reservation_item FOREIGN KEY (tenant_id, item_id) REFERENCES item (tenant_id, id),
    CONSTRAINT fk_bulk_reservation_line FOREIGN KEY (tenant_id, booking_id, booking_line_id)
        REFERENCES booking_line (tenant_id, booking_id, id),
    CONSTRAINT ck_bulk_reservation_quantity CHECK (quantity > 0),
    CONSTRAINT ck_bulk_reservation_period CHECK (
        NOT isempty(period) AND lower_inc(period) AND NOT upper_inc(period)
        AND NOT lower_inf(period) AND NOT upper_inf(period))
);
CREATE INDEX ix_bulk_reservation_overlap ON bulk_reservation USING gist (item_id, period) WHERE (active);
CREATE INDEX ix_bulk_reservation_booking ON bulk_reservation (tenant_id, booking_id);

CREATE TABLE damage_report (
    id              uuid PRIMARY KEY,
    tenant_id       uuid          NOT NULL,
    booking_id      uuid          NOT NULL,
    booking_line_id uuid          NOT NULL,
    unit_id         uuid,
    note            varchar(1000) NOT NULL,
    charge          numeric(12,2) NOT NULL DEFAULT 0,
    recorded_by     uuid          NOT NULL,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT uq_damage_report_ref UNIQUE (tenant_id, booking_id, id),
    CONSTRAINT uq_damage_report_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT fk_damage_report_line FOREIGN KEY (tenant_id, booking_id, booking_line_id)
        REFERENCES booking_line (tenant_id, booking_id, id),
    CONSTRAINT fk_damage_report_unit FOREIGN KEY (tenant_id, unit_id) REFERENCES item_unit (tenant_id, id),
    CONSTRAINT fk_damage_report_user FOREIGN KEY (tenant_id, recorded_by) REFERENCES app_user (tenant_id, id),
    CONSTRAINT ck_damage_report_charge CHECK (charge BETWEEN 0 AND 10000000)
);

CREATE TABLE damage_photo (
    id               uuid PRIMARY KEY,
    tenant_id        uuid        NOT NULL,
    damage_report_id uuid,
    uploaded_by      uuid        NOT NULL,
    content_type     varchar(20) NOT NULL,
    byte_size        integer     NOT NULL,
    sha256           varchar(64) NOT NULL,
    data             bytea       NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT fk_damage_photo_report FOREIGN KEY (tenant_id, damage_report_id) REFERENCES damage_report (tenant_id, id),
    CONSTRAINT fk_damage_photo_user FOREIGN KEY (tenant_id, uploaded_by) REFERENCES app_user (tenant_id, id),
    CONSTRAINT ck_damage_photo_type CHECK (content_type IN ('image/jpeg','image/png','image/webp')),
    CONSTRAINT ck_damage_photo_size CHECK (byte_size BETWEEN 1 AND 1048576 AND byte_size = octet_length(data))
);
CREATE INDEX ix_damage_photo_report ON damage_photo (tenant_id, damage_report_id);
CREATE INDEX ix_damage_photo_orphan ON damage_photo (created_at) WHERE damage_report_id IS NULL;

CREATE TABLE payment (
    id               uuid PRIMARY KEY,
    tenant_id        uuid          NOT NULL,
    booking_id       uuid          NOT NULL,
    type             varchar(20)   NOT NULL,
    amount           numeric(12,2) NOT NULL,
    method           varchar(16),
    reference        varchar(100),
    damage_report_id uuid,
    recorded_by      uuid          NOT NULL,
    idempotency_key  varchar(100),
    created_at       timestamptz   NOT NULL,
    CONSTRAINT uq_payment_idempotency UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT fk_payment_booking FOREIGN KEY (tenant_id, booking_id) REFERENCES booking (tenant_id, id),
    CONSTRAINT fk_payment_damage FOREIGN KEY (tenant_id, booking_id, damage_report_id)
        REFERENCES damage_report (tenant_id, booking_id, id),
    CONSTRAINT fk_payment_user FOREIGN KEY (tenant_id, recorded_by) REFERENCES app_user (tenant_id, id),
    CONSTRAINT ck_payment_type CHECK (type IN
        ('ADVANCE','BALANCE','DEPOSIT_IN','DEPOSIT_REFUND','RENTAL_REFUND','LATE_FEE','DAMAGE_DEDUCTION')),
    CONSTRAINT ck_payment_amount CHECK (amount > 0),
    CONSTRAINT ck_payment_method CHECK (
        (type IN ('LATE_FEE','DAMAGE_DEDUCTION') AND method IS NULL)
        OR (type NOT IN ('LATE_FEE','DAMAGE_DEDUCTION') AND method IS NOT NULL
            AND method IN ('CASH','UPI','CARD','BANK_TRANSFER','OTHER'))),
    CONSTRAINT ck_payment_damage CHECK ((type = 'DAMAGE_DEDUCTION') = (damage_report_id IS NOT NULL))
);
CREATE INDEX ix_payment_booking ON payment (tenant_id, booking_id, created_at);
CREATE INDEX ix_payment_month ON payment (tenant_id, created_at);
CREATE UNIQUE INDEX uq_payment_single ON payment (booking_id, type)
    WHERE type IN ('ADVANCE','LATE_FEE','DEPOSIT_REFUND','RENTAL_REFUND');

CREATE TABLE enquiry (
    id              uuid PRIMARY KEY,
    tenant_id       uuid          NOT NULL,
    source_text     varchar(2000) NOT NULL,
    parsed_json     jsonb         NOT NULL,
    ai_used         boolean       NOT NULL,
    fallback_reason varchar(20),
    created_by      uuid          NOT NULL,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_enquiry_user FOREIGN KEY (tenant_id, created_by) REFERENCES app_user (tenant_id, id),
    CONSTRAINT ck_enquiry_fallback CHECK (ai_used = (fallback_reason IS NULL)),
    CONSTRAINT ck_enquiry_reason CHECK (fallback_reason IN
        ('NOT_CONFIGURED','TIMEOUT','PROVIDER_ERROR','INVALID_OUTPUT','RATE_LIMITED'))
);
CREATE INDEX ix_enquiry_created ON enquiry (created_at);

CREATE TABLE idempotency_record (
    tenant_id       uuid         NOT NULL REFERENCES tenant (id),
    idempotency_key varchar(100) NOT NULL,
    request_hash    varchar(64)  NOT NULL,
    response_status integer,
    response_body   text,
    created_at      timestamptz  NOT NULL,
    PRIMARY KEY (tenant_id, idempotency_key)
);
CREATE INDEX ix_idempotency_created ON idempotency_record (created_at);

CREATE TABLE ai_cache (
    cache_key     varchar(64) PRIMARY KEY,
    tenant_id     uuid        NOT NULL REFERENCES tenant (id),
    response_json jsonb       NOT NULL,
    created_at    timestamptz NOT NULL,
    expires_at    timestamptz NOT NULL
);
CREATE INDEX ix_ai_cache_expiry ON ai_cache (expires_at);

CREATE TABLE ai_requests (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id     uuid        NOT NULL REFERENCES tenant (id),
    purpose       varchar(30) NOT NULL,
    provider      varchar(20) NOT NULL,
    model         varchar(80) NOT NULL,
    outcome       varchar(20) NOT NULL,
    cache_hit     boolean     NOT NULL DEFAULT false,
    latency_ms    integer     NOT NULL,
    input_tokens  integer,
    output_tokens integer,
    created_at    timestamptz NOT NULL,
    CONSTRAINT ck_ai_requests_purpose CHECK (purpose IN ('ENQUIRY_PARSE')),
    CONSTRAINT ck_ai_requests_outcome CHECK (outcome IN
        ('SUCCESS','TIMEOUT','PROVIDER_ERROR','INVALID_OUTPUT','RATE_LIMITED'))
);
CREATE INDEX ix_ai_requests_created ON ai_requests (tenant_id, created_at);

CREATE TABLE audit_log (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id     uuid        NOT NULL REFERENCES tenant (id),
    actor_type    varchar(10) NOT NULL,
    actor_user_id uuid,
    action        varchar(40) NOT NULL,
    entity_type   varchar(20) NOT NULL,
    entity_id     uuid        NOT NULL,
    detail        jsonb       NOT NULL DEFAULT '{}'::jsonb,
    created_at    timestamptz NOT NULL,
    CONSTRAINT fk_audit_log_user FOREIGN KEY (tenant_id, actor_user_id) REFERENCES app_user (tenant_id, id),
    CONSTRAINT ck_audit_log_actor CHECK (
        actor_type IN ('USER','SYSTEM','PUBLIC') AND (actor_type = 'USER') = (actor_user_id IS NOT NULL))
);
CREATE INDEX ix_audit_log_entity ON audit_log (tenant_id, entity_type, entity_id, id);
