// Many supporters ask for a season pass in the same area at the same moment. Each takes one seat in every
// remaining league match; nobody may end up with the seat of somebody else.
import http from "k6/http";
import exec from "k6/execution";
import { Counter, Trend } from "k6/metrics";
import { BASE, createUsers, unexpected } from "./common.js";

const BUYERS = Number(__ENV.BUYERS || 300);
const ZONE = __ENV.ZONE || "LOWER_GOAL";

const accepted = new Counter("passes_accepted");
const noSeat = new Counter("passes_refused_no_seat");
const taken = new Counter("passes_refused_taken");
const passTime = new Trend("pass_duration", true);

export const options = {
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max"],
  setupTimeout: "180s",
  scenarios: { pass: { executor: "shared-iterations", vus: Number(__ENV.VUS || 100), iterations: BUYERS, maxDuration: "180s" } },
};

export function setup() {
  return { tokens: createUsers(BUYERS) };
}

export default function (data) {
  const token = data.tokens[exec.scenario.iterationInTest];
  const r = http.post(`${BASE}/api/season-pass`, JSON.stringify({ zone: ZONE }), {
    headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
    responseCallback: http.expectedStatuses(201, 409),
  });
  passTime.add(r.timings.duration);
  if (r.status === 201) accepted.add(1);
  else if (r.status === 409 && r.json("error") === "NO_SEAT_FOR_ALL_MATCHES") noSeat.add(1);
  else if (r.status === 409) taken.add(1);
  else unexpected.add(1, { status: String(r.status), call: "pass" });
}
