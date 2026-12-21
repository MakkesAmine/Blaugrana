// A rush on 200 seats: many people want the same few places at once. Nobody may get the same seat twice.
import { buy, createUsers, hold } from "./common.js";

const MATCH = Number(__ENV.MATCH || 5);
const RATE = Number(__ENV.RATE || 200);
// the 200 seats fought over: seats 1000 to 1199, or the list given (seats still free in a database that has sales)
const SEATS = __ENV.SEATS ? __ENV.SEATS.split(",").map(Number) : Array.from({ length: 200 }, (_, i) => 1000 + i);

export const options = {
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max"],
  scenarios: {
    rush: {
      executor: "constant-arrival-rate", // requests keep arriving even if the server slows down
      rate: RATE, timeUnit: "1s", duration: __ENV.DURATION || "30s", preAllocatedVUs: 200, maxVUs: 600,
    },
  },
  thresholds: { unexpected_answers: ["count==0"] },
};

export function setup() {
  return { tokens: createUsers(Number(__ENV.USERS || 600)) };
}

export default function (data) {
  const token = data.tokens[Math.floor(Math.random() * data.tokens.length)];
  const seat = SEATS[Math.floor(Math.random() * SEATS.length)];
  const holdId = hold(token, MATCH, [seat]);
  if (holdId) buy(token, MATCH, holdId);
}
