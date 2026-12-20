import { beforeAll, describe, expect, it } from "vitest";
import { arcOf, distanceToPitch } from "./geometry";
import { defaultSpec, generateSeats, pointAt, type Seat } from "./layout";
import { SeatPicker3D } from "./picking";

let seats: Seat[];
let picker: SeatPicker3D;
beforeAll(() => {
  seats = generateSeats();
  picker = new SeatPicker3D(defaultSpec, seats);
});

describe("geometry", () => {
  it("arcOf gives back the position a point was generated at, all around the loop", () => {
    const { length, width } = defaultSpec.pitch;
    for (const d of [8, 30, 70]) {
      const total = 2 * length + 2 * width + 2 * Math.PI * d;
      for (let k = 1; k < 400; k++) {
        const s = (k / 400) * total;
        const [x, y] = pointAt(s, d, length, width);
        expect(Math.abs(arcOf(x, y, d, length, width) - s)).toBeLessThan(1e-6);
      }
    }
  });

  it("the distance to the pitch of a seat is its row offset", () => {
    const { length, width } = defaultSpec.pitch;
    const s = seats[5000]!;
    const t = defaultSpec.tiers.find((x) => x.id === s.tier)!;
    expect(distanceToPitch(s.x, s.y, length, width)).toBeCloseTo(t.offset + (s.row - 1) * t.rowDepth, 6);
  });
});

describe("picking a seat under a ray", () => {
  /** A viewer 80 m above the centre of the pitch looks straight at a seat. */
  function pickFromAbove(seat: Seat): number {
    const o: [number, number, number] = [0, 0, 80];
    const v = [seat.x - o[0], seat.y - o[1], seat.z - o[2]];
    const n = Math.hypot(...(v as [number, number, number]));
    return picker.pick(o, [v[0]! / n, v[1]! / n, v[2]! / n]);
  }

  it("finds the right seat for 3,000 seats spread over the whole stadium", () => {
    let wrong = 0;
    for (let i = 0; i < 3000; i++) {
      const seat = seats[(i * 34) % seats.length]!;
      if (pickFromAbove(seat) !== seat.index + 1) wrong++;
    }
    expect(wrong).toBe(0);
  });

  it("finds nothing when the ray goes to the sky or hits the pitch", () => {
    expect(picker.pick([0, 0, 50], [0, 0, 1])).toBe(0);
    expect(picker.pick([0, 0, 50], [0, 0, -1])).toBe(0);
  });

  it("is fast: well under a millisecond a ray", () => {
    const t0 = performance.now();
    for (let i = 0; i < 2000; i++) pickFromAbove(seats[(i * 51) % seats.length]!);
    const perRay = (performance.now() - t0) / 2000;
    expect(perRay).toBeLessThan(1);
  });
});
