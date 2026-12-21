import { describe, expect, it } from "vitest";
import { generateSeats } from "../stadium/layout";
import { mosaicPoint } from "./mosaic";

describe("seat picture behind the goal", () => {
  const inside = generateSeats().filter((s) => mosaicPoint(s, 1));

  it("covers the three upper rings at one end only", () => {
    expect(inside.length).toBeGreaterThan(4000);
    expect(inside.every((s) => s.tier !== "LOWER" && s.x > 0)).toBe(true);
    expect(new Set(inside.map((s) => s.tier)).size).toBe(3);
  });

  it("puts the top of the picture on the highest row and the bottom on the lowest", () => {
    expect(mosaicPoint({ tier: "UPPER", nx: -1, y: 0, row: 34 }, 1)).toEqual([0.5, 0]);
    expect(mosaicPoint({ tier: "MIDDLE", nx: -1, y: 0, row: 1 }, 1)).toEqual([0.5, 1]);
  });
});
