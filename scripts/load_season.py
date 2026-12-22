#!/usr/bin/env python3
"""Replaces the synthetic matches of a LOCAL demonstration database by the real 2026-27 home fixtures.

    python scripts/load_season.py

It deletes every match with its orders, tickets and payments (accounts, seats and prices are kept), so back the
database up first. Matches already played are FINISHED. Prices stay estimates. Does nothing if the season is loaded.
The booking service must have run once (it creates the stadium and applies the migrations).
"""

from __future__ import annotations

import json
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FACTOR = {"STANDARD": 1.0, "BIG": 1.4, "CLASICO": 3.3}


def psql(sql: str) -> str:
    """Runs SQL inside PostgreSQL, in one transaction, stopping at the first error: in the container of docker compose,
    or, with BLAUGRANA_KUBERNETES=true, in the pod of the current kubectl context."""
    if os.environ.get("BLAUGRANA_KUBERNETES") == "true":
        container = ["kubectl", "exec", "-i", "statefulset/postgres", "--"]
    else:
        container = ["docker", "compose", "exec", "-T", "postgres"]
    command = container + ["sh", "-c",
                           'psql -v ON_ERROR_STOP=1 -q -At --single-transaction -U "$POSTGRES_USER" -d "$POSTGRES_DB"']
    result = subprocess.run(command, cwd=ROOT, input=sql.encode("utf-8"), capture_output=True)
    if result.returncode != 0:
        sys.exit(result.stderr.decode("utf-8", "replace"))
    return result.stdout.decode("utf-8", "replace").strip()


def quote(text: str) -> str:
    return "'" + text.replace("'", "''") + "'"


def main() -> None:
    season = json.loads((ROOT / "scripts" / "season-2026-27.json").read_text(encoding="utf-8"))
    if psql("SELECT count(*) FROM match WHERE competition = 'La Liga';") != "0":
        print("the season is already loaded, nothing to do")
        return
    rows = ",\n".join(
        f"({quote(m['date'])}::date, {quote(m['away'])}, {quote(m['competition'])}, {quote(m['round'])},"
        f" {quote(m['demand'])}, {FACTOR[m['demand']]})" for m in season["matches"])
    psql(f"""
-- base price per zone, read back from a standard match before everything goes
CREATE TEMP TABLE base ON COMMIT DROP AS
    SELECT zone_id, amount_cents FROM price
    WHERE match_id = (SELECT min(id) FROM match WHERE demand_class = 'STANDARD');
DELETE FROM scan_event;
DELETE FROM test_mail WHERE order_id IS NOT NULL;
DELETE FROM ticket;
DELETE FROM payment;
DELETE FROM order_item;
DELETE FROM orders;
DELETE FROM season_pass;
DELETE FROM reward_claim;
DELETE FROM outbox;
DELETE FROM price;
DELETE FROM closure;
DELETE FROM match;

CREATE TEMP TABLE fixture (day date, away text, competition text, round text, demand text, factor numeric) ON COMMIT DROP;
INSERT INTO fixture VALUES
{rows};
-- 21:00 in Barcelona: indicative kick-off
INSERT INTO match (venue_id, home, away, kickoff, sale_opens_at, demand_class, status, competition, round)
    SELECT (SELECT min(id) FROM venue), {quote(season['home'])}, away,
           (day + time '21:00') AT TIME ZONE 'Europe/Madrid',
           LEAST((day - 60)::timestamptz, timestamptz '2026-12-01 09:00+00'),
           demand,
           CASE WHEN (day + time '23:00') AT TIME ZONE 'Europe/Madrid' < now() THEN 'FINISHED' ELSE 'ON_SALE' END,
           competition, round
    FROM fixture ORDER BY day;
INSERT INTO price (match_id, zone_id, amount_cents)
    SELECT m.id, b.zone_id, (round(b.amount_cents * f.factor / 100) * 100)::int
    FROM match m JOIN fixture f ON f.away = m.away AND f.competition = m.competition CROSS JOIN base b;
""")
    print(psql("SELECT status || ': ' || count(*) FROM match GROUP BY status ORDER BY 1;"))


if __name__ == "__main__":
    main()
