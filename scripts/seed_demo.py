#!/usr/bin/env python3
"""Demonstration data, made through the public API exactly as users would (nothing is written by SQL).

    DEMO_PASSWORD=... python scripts/seed_demo.py

The server must be started with BLAUGRANA_ADMINS=admin.demo@example.com,
BLAUGRANA_STEWARDS=steward.demo@example.com and BLAUGRANA_DEMO_SCENARIOS=true. Can be run again: existing
accounts and their orders are kept, and a new "tonight" match is made when the last one has passed.
All people and purchases are synthetic.
"""

from __future__ import annotations

import json
import os
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone

BASE = os.environ.get("BASE_URL", "http://127.0.0.1:8080")
PASSWORD = os.environ.get("DEMO_PASSWORD", "")
TONIGHT = "Demo Night FC"


def call(method: str, path: str, token: str | None = None, body: object = None, headers: dict | None = None):
    request = urllib.request.Request(BASE + path, method=method, data=None if body is None else json.dumps(body).encode())
    request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", "Bearer " + token)
    for key, value in (headers or {}).items():
        request.add_header(key, value)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            text = response.read()
            return response.status, json.loads(text) if text else None
    except urllib.error.HTTPError as error:
        text = error.read()
        return error.code, json.loads(text) if text else None


def account(email: str) -> str:
    status, body = call("POST", "/api/auth/register", body={"email": email, "password": PASSWORD})
    if status == 409:
        status, body = call("POST", "/api/auth/login", body={"email": email, "password": PASSWORD})
    if status not in (200, 201):
        sys.exit(f"cannot open the account {email}: {status} {body}")
    return body["accessToken"]


def buy(token: str, match: int, seats: list[int], scenario: str = "SUCCESS") -> str | None:
    """Holds, orders and waits for the simulated payment. None if a seat was already taken."""
    status, hold = call("POST", f"/api/matches/{match}/holds", token, {"seatIds": seats})
    if status not in (200, 201):
        return None
    status, order = call("POST", "/api/orders", token, {"matchId": match, "holdId": hold["holdId"], "paymentScenario": scenario},
                         {"Idempotency-Key": hold["holdId"]})
    if status not in (200, 201):
        sys.exit(f"order refused: {status} {order}")
    for _ in range(60):
        _, order = call("GET", f"/api/orders/{order['id']}", token)
        if order["status"] != "CREATED":
            break
        time.sleep(0.5)
    return order["id"]


def main() -> None:
    if len(PASSWORD) < 10:
        sys.exit("set DEMO_PASSWORD (10 characters at least)")
    admin = account("admin.demo@example.com")
    steward = account("steward.demo@example.com")
    supporters = [account(f"supporter{n}.demo@example.com") for n in range(1, 7)]

    _, matches = call("GET", "/api/admin/matches", admin)
    now = datetime.now(timezone.utc)
    tonight = next((m["id"] for m in matches
                    if m["away"] == TONIGHT and datetime.fromisoformat(m["kickoff"]) > now + timedelta(minutes=30)), None)
    if tonight is None:
        status, made = call("POST", "/api/admin/matches", admin, {
            "home": "FC Barcelona", "away": TONIGHT, "kickoff": (now + timedelta(hours=2)).isoformat(),
            "saleOpensAt": (now - timedelta(days=1)).isoformat(), "demandClass": "BIG"})
        if status != 201:
            sys.exit(f"cannot create the match: {status} {made}")
        tonight = made["id"]
        for n, token in enumerate(supporters, 1):
            buy(token, tonight, [5000 + 10 * n, 5001 + 10 * n])
        print(f"match of tonight created (id {tonight}) with 12 tickets")

    def buys_ahead(token: str) -> bool:
        return any(datetime.fromisoformat(t["kickoff"]) > now and t["away"] != TONIGHT for t in call("GET", "/api/me/tickets", token)[1])

    if not buys_ahead(supporters[0]):  # accounts with a past only (seed_supporters.py) still need tickets to come
        upcoming = [m["id"] for m in matches if m["away"] != TONIGHT and m["status"] == "ON_SALE"][:4]
        for n, token in enumerate(supporters, 1):
            for k, match in enumerate(upcoming[: 2 + n % 3]):
                start = 20000 + 300 * n + 7 * k
                buy(token, match, list(range(start, start + 1 + (n + k) % 3)))
        # one refused payment and one cancellation, so that the history shows every state
        buy(supporters[1], upcoming[-1], [31000], "FAIL")
        cancelled = buy(supporters[0], upcoming[-1], [31010, 31011])
        if cancelled:
            call("POST", f"/api/orders/{cancelled}/cancel", supporters[0])
        # a later match opened in phase 1: the two upper rings stay closed
        later = [m["id"] for m in matches if m["away"] != TONIGHT][-1]  # refused if seats there are already sold
        call("PUT", f"/api/admin/matches/{later}/closures", admin, {"preset": "TIERS_1_2"})

    time.sleep(3)  # the worker signs the QR codes
    for n, token in enumerate(supporters, 1):
        for i, ticket in enumerate(call("GET", "/api/me/tickets", token)[1]):
            if not ticket.get("holderName") and ticket["status"] == "VALID" and ticket.get("qrToken"):
                call("POST", f"/api/me/tickets/{ticket['id']}/holder", token, {"name": f"Demo Supporter {n}.{i + 1}"})

    # supporter 6 is already inside tonight
    for ticket in call("GET", "/api/me/tickets", supporters[5])[1]:
        if ticket["matchId"] == tonight and ticket.get("qrToken"):
            status, verdict = call("POST", "/api/gate/scan", steward, {"token": ticket["qrToken"]})
            print("gate:", verdict["result"] if status == 200 else verdict)
            break

    _, matches = call("GET", "/api/admin/matches", admin)
    print(f"tickets sold: {sum(m['ticketsSold'] for m in matches)}; revenue: {sum(m['revenueCents'] for m in matches) / 100:.0f} EUR (simulated)")


if __name__ == "__main__":
    main()
