// Shared by the k6 scenarios. Run against a throw-away stack only (see the README).
import http from "k6/http";
import { check } from "k6";
import { Counter, Trend } from "k6/metrics";
import { randomBytes } from "k6/crypto";

export const BASE = __ENV.BASE_URL || "http://127.0.0.1:8080";
export const held = new Counter("seats_held");
export const refused = new Counter("seats_refused");
export const orders = new Counter("orders_created");
export const unexpected = new Counter("unexpected_answers");
export const holdTime = new Trend("hold_duration", true);
export const orderTime = new Trend("order_duration", true);

/** Accounts are created once, before the clock starts, and their tokens shared by the virtual users. */
export function createUsers(count) {
  const run = Date.now();
  // drawn for this run and never written anywhere: only the tokens are used afterwards
  const password = Array.from(new Uint8Array(randomBytes(18)), (b) => b.toString(16).padStart(2, "0")).join("");
  const tokens = [];
  for (let i = 0; i < count; i += 20) {
    const batch = [];
    for (let j = i; j < Math.min(i + 20, count); j++) {
      batch.push(["POST", `${BASE}/api/auth/register`, JSON.stringify({ email: `load-${run}-${j}@example.com`, password }),
        { headers: { "Content-Type": "application/json" } }]);
    }
    for (const r of http.batch(batch)) {
      if (r.status === 201) tokens.push(r.json("accessToken"));
    }
  }
  if (tokens.length < count) throw new Error(`only ${tokens.length} of ${count} accounts: raise the register limit of the test stack`);
  return tokens;
}

const auth = (token, extra) => ({ headers: Object.assign({ Authorization: `Bearer ${token}`, "Content-Type": "application/json" }, extra || {}) });

/** Reserves the seats; returns the hold id, or null if refused. */
export function hold(token, match, seats) {
  const r = http.post(`${BASE}/api/matches/${match}/holds`, JSON.stringify({ seatIds: seats }),
    Object.assign(auth(token), { responseCallback: http.expectedStatuses(200, 201, 409, 503) }));
  holdTime.add(r.timings.duration);
  if (r.status === 201 || r.status === 200) {
    held.add(seats.length);
    return r.json("holdId");
  }
  if (r.status === 409) refused.add(seats.length);
  else unexpected.add(1, { status: String(r.status), call: "hold" });
  return null;
}

export function buy(token, match, holdId) {
  const r = http.post(`${BASE}/api/orders`, JSON.stringify({ matchId: match, holdId }),
    Object.assign(auth(token, { "Idempotency-Key": holdId }), { responseCallback: http.expectedStatuses(200, 201, 409, 503) }));
  orderTime.add(r.timings.duration);
  if (check(r, { "order accepted or hold replaced": (x) => [200, 201, 409, 503].includes(x.status) }) && r.status < 300) orders.add(1);
}

export function release(token, match, holdId) {
  http.del(`${BASE}/api/matches/${match}/holds/${holdId}`, null, Object.assign(auth(token), { responseCallback: http.expectedStatuses(204, 404, 503) }));
}
