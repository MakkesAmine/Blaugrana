import { describe, expect, it } from "vitest";
import { generateSeats } from "../stadium/layout";
import { DECOR, decorColor, isLetter } from "./decor";

describe("seat decor", () => {
  const seats = generateSeats();
  const letters = seats.filter(isLetter);

  it("spells the mottos on the middle ring of both long sides", () => {
    expect(letters.every((s) => s.tier === "MIDDLE" && Math.abs(s.ny) > 0.999)).toBe(true);
    for (const side of [1, -1]) {
      const of = letters.filter((s) => s.y * side > 0);
      expect(of.length).toBeGreaterThan(1000);
      expect(of.some((s) => s.row > 20)).toBe(true); // first line
      expect(of.some((s) => s.row < 14)).toBe(true); // second line
    }
  });

  it("keeps a gap between the two lines", () => {
    expect(letters.some((s) => s.y > 0 && s.row === 16)).toBe(false);
  });

  it("gives every seat one of the decor colours", () => {
    const known = new Set<string>(Object.values(DECOR));
    expect(seats.every((s) => known.has(decorColor(s)))).toBe(true);
  });
});
