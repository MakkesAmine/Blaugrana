-- Blaugrana schema. PostgreSQL is the source of truth: the UNIQUE (match_id, seat_id) constraint on
-- ticket is what makes a double sale impossible, whatever Redis says.

CREATE TABLE venue (
    id            smallint PRIMARY KEY,
    name          text  NOT NULL,
    layout_params jsonb NOT NULL
);

CREATE TABLE zone (
    id        smallint PRIMARY KEY,
    venue_id  smallint NOT NULL REFERENCES venue (id),
    code      text     NOT NULL,
    tier      text     NOT NULL,
    side_group text    NOT NULL CHECK (side_group IN ('TRIBUNA', 'LATERAL', 'GOAL')),
    premium   boolean  NOT NULL,
    UNIQUE (venue_id, code)
);

CREATE TABLE seat (
    id         integer  PRIMARY KEY,               -- seat index + 1, same order as the generators
    venue_id   smallint NOT NULL REFERENCES venue (id),
    zone_id    smallint NOT NULL REFERENCES zone (id),
    tier       text     NOT NULL,
    side       text     NOT NULL,
    sector     smallint NOT NULL CHECK (sector > 0),
    row_no     smallint NOT NULL CHECK (row_no > 0),
    seat_no    smallint NOT NULL CHECK (seat_no > 0),
    accessible boolean  NOT NULL,
    premium    boolean  NOT NULL,
    x          double precision NOT NULL,
    y          double precision NOT NULL,
    z          double precision NOT NULL,
    nx         double precision NOT NULL,
    ny         double precision NOT NULL,
    UNIQUE (venue_id, tier, side, sector, row_no, seat_no)
);
CREATE INDEX seat_zone_idx ON seat (zone_id);

CREATE TABLE match (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    venue_id       smallint    NOT NULL REFERENCES venue (id),
    home           text        NOT NULL,
    away           text        NOT NULL,
    kickoff        timestamptz NOT NULL,
    sale_opens_at  timestamptz NOT NULL,
    demand_class   text        NOT NULL CHECK (demand_class IN ('STANDARD', 'BIG', 'CLASICO')),
    status         text        NOT NULL CHECK (status IN ('SCHEDULED', 'ON_SALE', 'SOLD_OUT', 'FINISHED', 'CANCELED')),
    CHECK (sale_opens_at < kickoff)
);

CREATE TABLE price (
    match_id     bigint   NOT NULL REFERENCES match (id),
    zone_id      smallint NOT NULL REFERENCES zone (id),
    amount_cents integer  NOT NULL CHECK (amount_cents > 0),
    PRIMARY KEY (match_id, zone_id)
);

CREATE TABLE app_user (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email         text        NOT NULL,
    password_hash text        NOT NULL,
    created_at    timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX app_user_email_idx ON app_user (lower(email));

CREATE TABLE orders (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    match_id        bigint      NOT NULL REFERENCES match (id),
    user_id         uuid        NOT NULL REFERENCES app_user (id),
    status          text        NOT NULL CHECK (status IN ('CREATED', 'PAID', 'FAILED', 'EXPIRED', 'CANCELED')),
    total_cents     integer     NOT NULL CHECK (total_cents >= 0),
    idempotency_key text        NOT NULL UNIQUE,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX orders_user_idx ON orders (user_id);
CREATE INDEX orders_match_idx ON orders (match_id);

CREATE TABLE order_item (
    order_id    uuid    NOT NULL REFERENCES orders (id),
    seat_id     integer NOT NULL REFERENCES seat (id),
    price_cents integer NOT NULL CHECK (price_cents > 0),
    PRIMARY KEY (order_id, seat_id)
);

CREATE TABLE ticket (
    id        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    match_id  bigint      NOT NULL REFERENCES match (id),
    seat_id   integer     NOT NULL REFERENCES seat (id),
    order_id  uuid        NOT NULL REFERENCES orders (id),
    issued_at timestamptz NOT NULL DEFAULT now(),
    qr_nonce  text        NOT NULL UNIQUE,
    status    text        NOT NULL DEFAULT 'VALID' CHECK (status IN ('VALID', 'USED', 'CANCELED')),
    CONSTRAINT ticket_one_per_seat_and_match UNIQUE (match_id, seat_id)
);
CREATE INDEX ticket_order_idx ON ticket (order_id);

CREATE TABLE payment (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id     uuid        NOT NULL REFERENCES orders (id),
    provider_ref text        NOT NULL UNIQUE,
    status       text        NOT NULL CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'REFUNDED')),
    attempts     smallint    NOT NULL DEFAULT 1 CHECK (attempts > 0),
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX payment_order_idx ON payment (order_id);

-- Outbox: written in the same transaction as the order, published to Kafka by a relay.
CREATE TABLE outbox (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    aggregate    text        NOT NULL,
    aggregate_id text        NOT NULL,
    type         text        NOT NULL,
    payload      jsonb       NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz
);
CREATE INDEX outbox_unpublished_idx ON outbox (id) WHERE published_at IS NULL;

-- Idempotent consumers: an event already processed by a consumer is never processed again.
CREATE TABLE processed_event (
    consumer     text        NOT NULL,
    event_id     text        NOT NULL,
    processed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, event_id)
);
