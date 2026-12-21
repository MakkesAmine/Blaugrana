-- Competitions, season passes and the loyalty programme.

ALTER TABLE match
    ADD COLUMN competition text NOT NULL DEFAULT 'Friendly',
    ADD COLUMN round       text;

-- One seat for the rest of the season, paid once. A live pass owns its seat and its owner has one pass.
CREATE TABLE season_pass (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      uuid        NOT NULL REFERENCES app_user (id),
    season       text        NOT NULL,
    seat_id      integer     NOT NULL REFERENCES seat (id),
    price_cents  integer     NOT NULL CHECK (price_cents > 0),
    status       text        NOT NULL CHECK (status IN ('PENDING', 'ACTIVE', 'FAILED', 'REFUNDED', 'CANCELED')),
    provider_ref text        NOT NULL UNIQUE,
    -- match id -> Redis hold id, to sell or free the seats when the payment answers
    holds        text        NOT NULL DEFAULT '',
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX season_pass_one_per_seat ON season_pass (season, seat_id) WHERE status IN ('PENDING', 'ACTIVE');
CREATE UNIQUE INDEX season_pass_one_per_user ON season_pass (season, user_id) WHERE status IN ('PENDING', 'ACTIVE');

ALTER TABLE orders
    ADD COLUMN discount_cents integer NOT NULL DEFAULT 0 CHECK (discount_cents >= 0),
    ADD COLUMN season_pass_id uuid REFERENCES season_pass (id);
CREATE INDEX orders_pass_idx ON orders (season_pass_id) WHERE season_pass_id IS NOT NULL;

-- A gift is claimed once per tier and season.
CREATE TABLE reward_claim (
    user_id    uuid        NOT NULL REFERENCES app_user (id),
    reward     text        NOT NULL,
    season     text        NOT NULL,
    voucher    text        NOT NULL UNIQUE,
    claimed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, reward, season)
);
