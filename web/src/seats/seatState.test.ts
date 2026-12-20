import { describe, expect, it } from "vitest";
import { applyDelta, decodeSnapshot, emptyStates, FREE, HELD, SOLD } from "./seatState";

/** Builds the snapshot the server would send, as Redis lays it out (2 bits per seat, id 0 in the high bits). */
function encode(states: Record<number, number>, seatCount: number): string {
  const bytes = new Uint8Array(Math.ceil((seatCount * 2 + 2) / 8) + 1);
  for (const [id, v] of Object.entries(states)) {
    const bit = Number(id) * 2;
    bytes[bit >> 3]! |= v << (6 - (bit % 8));
  }
  return btoa(String.fromCharCode(...bytes));
}

describe("seat states", () => {
  it("reads every state from the compact snapshot", () => {
    const s = decodeSnapshot(encode({ 1: HELD, 2: SOLD, 5: HELD, 103: SOLD }, 104), 104);
    expect([s[1], s[2], s[3], s[4], s[5], s[103], s[104]]).toEqual([HELD, SOLD, FREE, FREE, HELD, SOLD, FREE]);
  });

  it("a change sets the new state, and applying it twice changes nothing more", () => {
    const s = emptyStates(10);
    applyDelta(s, 3, HELD);
    applyDelta(s, 3, HELD);
    expect(s[3]).toBe(HELD);
    applyDelta(s, 3, FREE);
    expect(s[3]).toBe(FREE);
  });

  it("ignores a change for a seat that does not exist", () => {
    const s = emptyStates(10);
    applyDelta(s, 99, SOLD);
    applyDelta(s, 0, SOLD);
    expect(Array.from(s).every((x) => x === 0)).toBe(true);
  });
});
