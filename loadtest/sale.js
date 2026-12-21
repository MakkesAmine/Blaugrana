// The sale opens on the whole stadium: people look at the map, hold seats, then pay, give up or leave.
import http from "k6/http";
import { BASE, buy, createUsers, hold, release } from "./common.js";

const MATCH = Number(__ENV.MATCH || 7);
const RATE = Number(__ENV.RATE || 100);

export const options = {
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max"],
  scenarios: {
    sale: {
      executor: "constant-arrival-rate",
      rate: RATE, timeUnit: "1s", duration: __ENV.DURATION || "60s", preAllocatedVUs: 200, maxVUs: 800,
    },
  },
  thresholds: __ENV.FAILURES ? {} : { unexpected_answers: ["count==0"] },
};

export function setup() {
  return { tokens: createUsers(Number(__ENV.USERS || 2000)) };
}

export default function (data) {
  const token = data.tokens[Math.floor(Math.random() * data.tokens.length)];
  if (Math.random() < 0.3) {
    http.get(`${BASE}/api/matches/${MATCH}/seats/snapshot`, { responseType: "none", responseCallback: http.expectedStatuses(200, 503) });
  }
  const first = 1 + Math.floor(Math.random() * 104000);
  const holdId = hold(token, MATCH, [first, first + 1]);
  if (!holdId) return;
  const what = Math.random();
  if (what < 0.5) buy(token, MATCH, holdId);
  else if (what < 0.7) release(token, MATCH, holdId);
  // otherwise the hold is left to expire on its own
}
