#!/usr/bin/env python3
"""Writes SYNTHETIC supporters and their purchases into a LOCAL demonstration database (60 000 by default).

    python scripts/load_season.py       # first: the real fixtures
    python scripts/seed_supporters.py
    python scripts/seed_supporters.py --fans 100000 --passes 3000

With BLAUGRANA_KUBERNETES=true both scripts write into the database of the current kubectl context.

Everything is set-based SQL run inside PostgreSQL: going through the public API (Argon2, rate limits) would take
days. The accounts have an unusable password, no Kafka event is written and their tickets carry no QR code.
Season passes are written first, then single tickets with the loyalty discount each buyer had earned at the time.
The demonstration accounts made by seed_demo.py, if present, get a purchase history too.
"""

from __future__ import annotations

import argparse
import base64
import os
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from load_season import psql  # noqa: E402


def unusable_hash() -> str:
    """A well-formed Argon2 hash of random bytes: it matches no password."""
    part = lambda n: base64.b64encode(os.urandom(n)).decode().rstrip("=")
    return f"$argon2id$v=19$m=16384,t=2,p=1${part(16)}${part(32)}"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--fans", type=int, default=60_000, help="synthetic supporter accounts")
    parser.add_argument("--passes", type=int, default=2_000, help="season passes among them")
    args = parser.parse_args()
    if not 1 <= args.fans <= 999_999 or args.passes < 0:  # the address numbers have six digits
        parser.error("--fans must be between 1 and 999999, --passes cannot be negative")
    if psql("SELECT count(*) FROM match WHERE competition = 'La Liga';") == "0":
        sys.exit("load the season first: python scripts/load_season.py")
    if psql("SELECT count(*) FROM app_user WHERE email LIKE 'fan%@fans.example.com';") != "0":
        print("the supporters are already there, nothing to do")
        return
    print(psql(f"""
SELECT setseed(0.42) \\g /dev/null

INSERT INTO app_user (email, password_hash, created_at)
    SELECT 'fan' || lpad(n::text, 6, '0') || '@fans.example.com', '{unusable_hash()}',
           timestamptz '2025-07-01' + random() * interval '400 days'
    FROM generate_series(1, {args.fans}) n;
-- Statistics are refreshed after each large insert: a foreign-key check planned while a table still looks empty
-- reads it in full for every row, and the script would run for hours on a fresh database.
ANALYZE app_user;

-- how many different matches each buyer goes to: half are casual, a third regular, the rest devoted
CREATE TEMP TABLE fan ON COMMIT DROP AS
    SELECT id, CASE WHEN p < 0.50 THEN 1 + floor(random() * 2)::int
                    WHEN p < 0.85 THEN 3 + floor(random() * 5)::int
                    ELSE 8 + floor(random() * 7)::int END AS matches, false AS demo
    FROM (SELECT id, random() AS p FROM app_user WHERE email LIKE 'fan%@fans.example.com') x;
INSERT INTO fan
    SELECT id, CASE email WHEN 'supporter1.demo@example.com' THEN 14 WHEN 'supporter2.demo@example.com' THEN 9
                          WHEN 'supporter3.demo@example.com' THEN 4 WHEN 'demo.supporter@example.com' THEN 10 ELSE 2 END, true
    FROM app_user WHERE (email LIKE 'supporter_.demo@example.com' OR email = 'demo.supporter@example.com') AND deleted_at IS NULL;

CREATE TEMP TABLE game ON COMMIT DROP AS
    SELECT id, kickoff, status = 'FINISHED' AS past, competition,
           (CASE demand_class WHEN 'CLASICO' THEN 4.0 WHEN 'BIG' THEN 1.8 ELSE 1.0 END)
           * (CASE WHEN status = 'FINISHED' THEN 1.0 ELSE 0.45 END) AS appeal -- upcoming matches are still selling
    FROM match;

-- season passes: one seat for every remaining league match
CREATE TEMP TABLE pass ON COMMIT DROP AS
    WITH buyers AS (
        SELECT id AS user_id, row_number() OVER (ORDER BY random()) AS n FROM fan WHERE NOT demo AND matches >= 8),
    seats AS (
        SELECT id AS seat_id, row_number() OVER (ORDER BY random()) AS n FROM seat)
    SELECT gen_random_uuid() AS id, b.user_id, s.seat_id, gen_random_uuid()::text AS ref,
           timestamptz '2026-12-01 10:00+00' + random() * interval '19 days' AS at
    FROM buyers b JOIN seats s USING (n) WHERE b.n <= {args.passes};
CREATE TEMP TABLE pass_order ON COMMIT DROP AS
    SELECT gen_random_uuid() AS oid, p.id AS pass_id, p.user_id, p.seat_id, p.ref, p.at, m.id AS match_id,
           (price.amount_cents * 75 / 100) AS cents
    FROM pass p
    JOIN match m ON m.competition = 'La Liga' AND m.status = 'ON_SALE'
    JOIN seat s ON s.id = p.seat_id
    JOIN price ON price.match_id = m.id AND price.zone_id = s.zone_id;
INSERT INTO season_pass (id, user_id, season, seat_id, price_cents, status, provider_ref, created_at)
    SELECT pass_id, user_id, '2026-27', seat_id, sum(cents), 'ACTIVE', 'pass_' || ref, at
    FROM pass_order GROUP BY pass_id, user_id, seat_id, ref, at;
ANALYZE season_pass;
INSERT INTO orders (id, match_id, user_id, status, total_cents, idempotency_key, season_pass_id, created_at, updated_at)
    SELECT oid, match_id, user_id, 'PAID', cents, pass_id || ':' || match_id, pass_id, at, at FROM pass_order;
ANALYZE orders;
INSERT INTO order_item (order_id, seat_id, price_cents) SELECT oid, seat_id, cents FROM pass_order;
INSERT INTO payment (order_id, provider_ref, status, created_at)
    SELECT oid, 'pass_' || ref || ':' || match_id, 'SUCCEEDED', at FROM pass_order;
INSERT INTO ticket (match_id, seat_id, order_id, qr_nonce, issued_at)
    SELECT match_id, seat_id, oid, oid::text, at FROM pass_order;

-- single tickets: each buyer picks different matches, the big ones more often (weighted sampling)
CREATE TEMP TABLE pick ON COMMIT DROP AS
    SELECT gen_random_uuid() AS oid, user_id, match_id, past, kickoff,
           CASE WHEN q < 0.50 THEN 1 WHEN q < 0.85 THEN 2 WHEN q < 0.95 THEN 3 ELSE 4 END AS qty,
           CASE WHEN past THEN kickoff - random() * interval '30 days'
                ELSE timestamptz '2026-12-01 09:00+00' + random() * (now() - timestamptz '2026-12-01 09:00+00') END AS at
    FROM (
        SELECT f.id AS user_id, g.id AS match_id, g.past, g.kickoff, random() AS q, f.matches, f.demo,
               row_number() OVER (PARTITION BY f.id ORDER BY -ln(1.0 - random()) / g.appeal) AS n
        FROM fan f CROSS JOIN game g
        WHERE (g.past OR NOT f.demo) -- demonstration accounts buy their upcoming matches through the API
          AND NOT EXISTS (SELECT 1 FROM pass p WHERE p.user_id = f.id AND g.competition = 'La Liga' AND NOT g.past)
    ) x WHERE n <= matches;

-- the discount earned by the matches bought before this one, over one year
CREATE TEMP TABLE priced ON COMMIT DROP AS
    SELECT p.*, CASE WHEN before >= 14 THEN 15 WHEN before >= 8 THEN 10 WHEN before >= 3 THEN 5 ELSE 0 END AS percent
    FROM (SELECT pick.*, row_number() OVER (PARTITION BY user_id ORDER BY at) - 1 AS before FROM pick) p;

-- seats: free seats of each match taken row by row, rows in a random order, so that a group sits together
CREATE TEMP TABLE free_seat ON COMMIT DROP AS
    SELECT g.id AS match_id, s.id AS seat_id, s.zone_id,
           row_number() OVER (PARTITION BY g.id ORDER BY md5(g.id::text || s.tier || s.side || s.sector || '/' || s.row_no), s.seat_no) AS n
    FROM game g CROSS JOIN seat s
    WHERE NOT EXISTS (SELECT 1 FROM ticket t WHERE t.match_id = g.id AND t.seat_id = s.id);
CREATE TEMP TABLE wanted ON COMMIT DROP AS
    SELECT oid, match_id, percent, row_number() OVER (PARTITION BY match_id ORDER BY md5(oid::text), k) AS n
    FROM priced CROSS JOIN LATERAL generate_series(1, qty) k;
CREATE INDEX ON free_seat (match_id, n);
ANALYZE free_seat;
CREATE TEMP TABLE item ON COMMIT DROP AS
    SELECT w.oid, w.match_id, f.seat_id, GREATEST(1, price.amount_cents * (100 - w.percent) / 100) AS cents,
           price.amount_cents AS full_cents
    FROM wanted w JOIN free_seat f USING (match_id, n)
    JOIN price ON price.match_id = w.match_id AND price.zone_id = f.zone_id;

INSERT INTO orders (id, match_id, user_id, status, total_cents, discount_cents, idempotency_key, created_at, updated_at)
    SELECT p.oid, p.match_id, p.user_id, 'PAID', sum(i.cents), sum(i.full_cents - i.cents), 'syn:' || p.oid, p.at, p.at
    FROM priced p JOIN item i USING (oid) GROUP BY p.oid, p.match_id, p.user_id, p.at;
ANALYZE orders;
INSERT INTO order_item (order_id, seat_id, price_cents) SELECT oid, seat_id, cents FROM item;
INSERT INTO payment (order_id, provider_ref, status, created_at)
    SELECT oid, 'syn_' || oid, 'SUCCEEDED', at FROM priced WHERE EXISTS (SELECT 1 FROM item i WHERE i.oid = priced.oid);
INSERT INTO ticket (match_id, seat_id, order_id, qr_nonce, issued_at)
    SELECT i.match_id, i.seat_id, i.oid, i.oid || ':' || i.seat_id, p.at FROM item i JOIN priced p USING (oid);

-- matches already played: the tickets were used at the gate
UPDATE ticket t SET status = 'USED', used_at = m.kickoff - random() * interval '80 minutes'
    FROM match m WHERE m.id = t.match_id AND m.status = 'FINISHED';

-- some of those who earned a gift have claimed it
INSERT INTO reward_claim (user_id, reward, season, voucher)
    SELECT user_id, g.code, '2026-27', g.code || '-' || upper(substr(md5(user_id::text || g.code), 1, 12))
    FROM (SELECT o.user_id, count(DISTINCT o.match_id) AS matches FROM orders o JOIN match m ON m.id = o.match_id
          JOIN fan f ON f.id = o.user_id AND NOT f.demo
          WHERE m.status = 'FINISHED' GROUP BY o.user_id) x
    JOIN (VALUES ('SCARF', 3), ('SHIRT', 8), ('TOUR', 14)) g(code, needed) ON x.matches >= g.needed
    WHERE random() < 0.4;

SELECT 'supporters: ' || count(*) FROM fan WHERE NOT demo;
SELECT 'orders: ' || count(*) FROM orders;
SELECT 'tickets: ' || count(*) FROM ticket;
SELECT 'season passes: ' || count(*) FROM season_pass;
SELECT 'gifts claimed: ' || count(*) FROM reward_claim;
SELECT 'revenue (simulated, EUR): ' || sum(total_cents) / 100 FROM orders WHERE status = 'PAID';
"""))
    psql_analyze()


def psql_analyze() -> None:
    psql("ANALYZE;")


if __name__ == "__main__":
    main()
