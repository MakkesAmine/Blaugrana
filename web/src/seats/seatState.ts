/** Seat states, as the server numbers them. */
export const FREE = 0;
export const HELD = 1;
export const SOLD = 2;
export const BLOCKED = 3;

export type SeatStates = Uint8Array; // indexed by seat id

export function emptyStates(seatCount: number): SeatStates {
  return new Uint8Array(seatCount + 1);
}

/** Reads the compact snapshot: 2 bits per seat, the first seat (id 0) in the two high bits of byte 0. */
export function decodeSnapshot(base64: string, seatCount: number): SeatStates {
  const raw = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
  const states = emptyStates(seatCount);
  for (let id = 1; id <= seatCount; id++) {
    const byte = raw[(id * 2) >> 3] ?? 0;
    states[id] = (byte >> (6 - ((id * 2) % 8))) & 3;
  }
  return states;
}

/** A change carries the new state of one seat (never an increment), so replaying it twice is harmless. */
export function applyDelta(states: SeatStates, seat: number, value: number): void {
  if (seat >= 1 && seat < states.length) states[seat] = value;
}
