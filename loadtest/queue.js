// A thousand people in the waiting room: all join while it gathers, then it opens and lets them in by batches.
// Nobody may reserve without a pass. ADMIN_EMAIL must be an administrator of the throw-away stack.
import http from "k6/http";
import { sleep } from "k6";
import exec from "k6/execution";
import { randomBytes } from "k6/crypto";
import { Counter, Trend } from "k6/metrics";
import { BASE, createUsers, unexpected } from "./common.js";

const PEOPLE = Number(__ENV.PEOPLE || 1000);
const MATCH = Number(__ENV.MATCH || 3);
const OPEN_AFTER = Number(__ENV.OPEN_AFTER || 15); // seconds of gathering
const ADMIN_EMAIL = __ENV.ADMIN_EMAIL || "admin.load@example.com";

const admitted = new Counter("people_admitted");
const refused = new Counter("reservations_refused_without_pass");
const busy = new Counter("queue_busy_answers");
const waited = new Trend("admission_wait_after_opening", true);

export const options = {
  summaryTrendStats: ["min", "med", "p(95)", "max"],
  setupTimeout: "240s",
  scenarios: {
    queuers: { executor: "per-vu-iterations", vus: PEOPLE, iterations: 1, maxDuration: "240s" },
    opener: { executor: "per-vu-iterations", vus: 1, iterations: 1, startTime: `${OPEN_AFTER}s`, exec: "open" },
  },
  thresholds: { unexpected_answers: ["count==0"] },
};

const json = (token) => ({ headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" } });

function setQueue(admin, mode) {
  const r = http.put(`${BASE}/api/admin/matches/${MATCH}/queue`, JSON.stringify({ mode }), json(admin));
  if (r.status >= 300) throw new Error(`queue ${mode}: ${r.status} ${r.body}`);
}

export function setup() {
  const tokens = createUsers(PEOPLE);
  const password = Array.from(new Uint8Array(randomBytes(18)), (b) => b.toString(16).padStart(2, "0")).join("");
  let r = http.post(`${BASE}/api/auth/register`, JSON.stringify({ email: ADMIN_EMAIL, password }), { headers: { "Content-Type": "application/json" } });
  if (r.status !== 201) throw new Error("the administrator account already exists: use a fresh stack or another ADMIN_EMAIL");
  const admin = r.json("accessToken");
  setQueue(admin, "GATHERING");
  return { tokens, admin };
}

export function open(data) {
  setQueue(data.admin, "ADMITTING");
}

export default function (data) {
  const token = data.tokens[exec.scenario.iterationInTest];
  const order = exec.scenario.iterationInTest;
  sleep((order / PEOPLE) * (OPEN_AFTER - 5)); // they arrive one after the other, in the order of their number
  // without a pass the seats cannot be reserved
  if (order % 20 === 0) {
    const early = http.post(`${BASE}/api/matches/${MATCH}/holds`, JSON.stringify({ seatIds: [order + 1] }),
      Object.assign(json(token), { responseCallback: http.expectedStatuses(403) }));
    if (early.status === 403) refused.add(1);
    else unexpected.add(1, { call: "hold-before-pass", status: String(early.status) });
  }
  for (;;) {
    const r = http.post(`${BASE}/api/matches/${MATCH}/queue`, null,
      Object.assign(json(token), { responseCallback: http.expectedStatuses(200, 503) }));
    if (r.status === 503) { // busy: the page asks again, and so does this client
      busy.add(1);
      sleep(1.5);
      continue;
    }
    if (r.status !== 200) {
      unexpected.add(1, { call: "queue", status: String(r.status) });
      return;
    }
    if (r.json("state") === "ADMITTED") break;
    sleep(1.5); // the server allows 60 questions a minute per person
  }
  const wait = Date.now() - exec.scenario.startTime - OPEN_AFTER * 1000; // since the doors opened
  admitted.add(1);
  waited.add(wait);
  console.log(`Q ${order} ${Math.round(wait)}`);
}

export function teardown(data) {
  setQueue(data.admin, "OFF");
}
