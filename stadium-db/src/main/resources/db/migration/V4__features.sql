-- Cancellation, accounts, roles, gate control, waiting room and opening phases.

ALTER TABLE app_user
    ADD COLUMN role text NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'STEWARD', 'ADMIN')),
    ADD COLUMN deleted_at timestamptz;

-- A cancelled ticket must not keep its seat: uniqueness now holds among the tickets that are still alive.
ALTER TABLE ticket DROP CONSTRAINT ticket_one_per_seat_and_match;
CREATE UNIQUE INDEX ticket_one_per_seat_and_match ON ticket (match_id, seat_id) WHERE status <> 'CANCELED';
ALTER TABLE ticket
    ADD COLUMN used_at timestamptz,
    ADD COLUMN holder_name text CHECK (char_length(holder_name) BETWEEN 1 AND 80);

-- order history of one user, newest first
CREATE INDEX orders_user_history_idx ON orders (user_id, created_at DESC, id DESC);

CREATE TABLE password_reset (
    token_hash text PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES app_user (id),
    expires_at timestamptz NOT NULL,
    used_at    timestamptz
);
CREATE INDEX password_reset_user_idx ON password_reset (user_id);

-- the test mailbox also receives mails that are not about an order
ALTER TABLE test_mail ALTER COLUMN order_id DROP NOT NULL;

CREATE TABLE scan_event (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ticket_id  uuid        REFERENCES ticket (id),
    steward_id uuid        NOT NULL REFERENCES app_user (id),
    result     text        NOT NULL CHECK (result IN ('ADMITTED', 'ALREADY_USED', 'CANCELED', 'NOT_YET', 'CLOSED', 'INVALID')),
    scanned_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE match
    ADD COLUMN queue_mode text NOT NULL DEFAULT 'OFF' CHECK (queue_mode IN ('OFF', 'GATHERING', 'ADMITTING'));

-- sectors that are not opened for a match
CREATE TABLE closure (
    match_id bigint   NOT NULL REFERENCES match (id),
    tier     text     NOT NULL,
    side     text     NOT NULL,
    sector   smallint NOT NULL,
    PRIMARY KEY (match_id, tier, side, sector)
);
