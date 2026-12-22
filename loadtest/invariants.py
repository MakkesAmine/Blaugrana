#!/usr/bin/env python3
"""Checks, after a test, that nothing impossible happened. Exit code 1 if an invariant is broken.

    python loadtest/invariants.py --project my-test-stack
    BLAUGRANA_KUBERNETES=true python loadtest/invariants.py    # the current kubectl context

Reads PostgreSQL and Redis through `docker exec` or `kubectl exec` (standard library only). The Redis password
is read from the environment of its own container, so no password appears here.
"""

from __future__ import annotations

import argparse
import base64
import os
import subprocess
import sys
import time

SEATS = 104_123


def run(container: list[str], command: str) -> str:
    done = subprocess.run([*container, "sh", "-c", command], capture_output=True, text=True, check=True)
    return done.stdout.strip()


class Stack:
    def __init__(self, project: str) -> None:
        if os.environ.get("BLAUGRANA_KUBERNETES") == "true":
            self.postgres = ["kubectl", "exec", "statefulset/postgres", "--"]
            self.redis = ["kubectl", "exec", "deployment/redis", "--"]
            self.auth = 'export REDISCLI_AUTH="$REDIS_PASSWORD"; '
        else:  # docker compose sets REDISCLI_AUTH in the container
            self.postgres = ["docker", "exec", f"{project}-postgres-1"]
            self.redis = ["docker", "exec", f"{project}-redis-1"]
            self.auth = ""

    def sql(self, query: str) -> list[list[str]]:
        out = run(self.postgres, f'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -tA -F "|" -c "{query}"')
        return [line.split("|") for line in out.splitlines() if line]

    def redis_cli(self, command: str) -> str:
        return run(self.redis, f"{self.auth}redis-cli {command}")

    def seat_states(self, match: int) -> list[int]:
        raw = base64.b64decode(run(self.redis, f"{self.auth}redis-cli --raw GET 'state:{{{match}}}' | base64 -w0"))[:-1]
        return [(raw[s // 4] >> (6 - 2 * (s % 4))) & 3 if s // 4 < len(raw) else 0 for s in range(SEATS + 1)]


def checks(stack: Stack) -> list[tuple[str, int]]:
    """Each entry: what must not exist, and how many there are."""
    one = lambda query: int(stack.sql(query)[0][0])
    found = [
        ("seats sold twice (two live tickets)", one(
            "SELECT count(*) FROM (SELECT match_id, seat_id FROM ticket WHERE status <> 'CANCELED' GROUP BY 1, 2 HAVING count(*) > 1) d")),
        ("paid orders whose tickets do not match their seats", one(
            "SELECT count(*) FROM orders o WHERE o.status = 'PAID' AND (SELECT count(*) FROM order_item i WHERE i.order_id = o.id)"
            " <> (SELECT count(*) FROM ticket t WHERE t.order_id = o.id AND t.status <> 'CANCELED')")),
        ("live tickets on orders that are not paid", one(
            "SELECT count(*) FROM ticket t JOIN orders o ON o.id = t.order_id WHERE t.status <> 'CANCELED' AND o.status <> 'PAID'")),
        ("orders and payments that disagree", one(
            "SELECT count(*) FROM orders o JOIN payment p ON p.order_id = o.id WHERE"
            " (o.status = 'PAID' AND p.status <> 'SUCCEEDED') OR (o.status = 'CREATED' AND p.status <> 'PENDING')"
            " OR (o.status IN ('EXPIRED', 'FAILED') AND p.status NOT IN ('FAILED', 'REFUNDED'))")),
        ("active season passes without one ticket per league match to come", one(
            "SELECT count(*) FROM season_pass p WHERE p.status = 'ACTIVE' AND (SELECT count(*) FROM ticket t JOIN orders o ON o.id = t.order_id"
            " WHERE o.season_pass_id = p.id AND t.seat_id = p.seat_id AND t.status <> 'CANCELED') <> (SELECT count(*) FROM orders o WHERE o.season_pass_id = p.id)")),
        ("events still waiting in the outbox", one("SELECT count(*) FROM outbox WHERE published_at IS NULL")),
        ("paid tickets without a QR code", one(
            "SELECT count(*) FROM ticket t JOIN orders o ON o.id = t.order_id JOIN app_user u ON u.id = o.user_id"
            " WHERE o.status = 'PAID' AND t.status = 'VALID' AND t.qr_token IS NULL AND u.email NOT LIKE '%@fans.example.com'")),  # bulk data has none
    ]
    sold_missing = sold_extra = expired = 0
    matches = [int(row[0]) for row in stack.sql("SELECT id FROM match WHERE status <> 'FINISHED'")]  # Redis keeps nothing of played matches
    now_ms = int(time.time() * 1000)
    for match in matches:
        expired += int(stack.redis_cli(f"ZCOUNT 'holdexp:{{{match}}}' -inf {now_ms - 5000}"))
        database = {int(r[0]) for r in stack.sql(f"SELECT seat_id FROM ticket WHERE match_id = {match} AND status <> 'CANCELED'")}
        if not database and stack.redis_cli(f"EXISTS 'state:{{{match}}}'") == "0":
            continue
        states = stack.seat_states(match)
        redis_sold = {seat for seat in range(1, SEATS + 1) if states[seat] == 2}
        sold_missing += len(database - redis_sold)
        sold_extra += len(redis_sold - database)
    found += [
        ("seats sold in the database but not in Redis", sold_missing),
        ("seats sold in Redis but not in the database", sold_extra),
        ("holds expired for more than 5 s and not freed", expired),
    ]
    return found


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--project", default="blaugrana", help="docker compose project name")
    stack = Stack(parser.parse_args().project)
    broken = 0
    for what, count in checks(stack):
        print(f"{'FAIL' if count else 'ok  '} {count:6d}  {what}")
        broken += count > 0
    tickets = stack.sql("SELECT count(*) FROM ticket WHERE status <> 'CANCELED'")[0][0]
    print(f"live tickets: {tickets}; invariants broken: {broken}")
    return 1 if broken else 0


if __name__ == "__main__":
    sys.exit(main())
