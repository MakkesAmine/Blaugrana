import { describe, expect, it } from "vitest";
import vectors from "../../../stadium/spec/vectors.json";
import { defaultSpec, generateSeats } from "./layout";

const seats = generateSeats();

describe("stadium layout", () => {
  it("has the same capacity as the shared vectors, close to the 105,000 target", () => {
    expect(seats.length).toBe(vectors.total);
    expect(seats.length).toBeGreaterThan(100_000);
    expect(seats.length).toBeLessThan(110_000);
  });

  it("has the same counts per tier, per side, accessible and premium", () => {
    const perTier: Record<string, number> = {};
    const perSide: Record<string, number> = {};
    for (const s of seats) {
      perTier[s.tier] = (perTier[s.tier] ?? 0) + 1;
      perSide[s.side] = (perSide[s.side] ?? 0) + 1;
    }
    expect(perTier).toEqual(vectors.perTier);
    expect(perSide).toEqual(vectors.perSide);
    expect(seats.filter((s) => s.accessible).length).toBe(vectors.accessible);
    expect(seats.filter((s) => s.premium).length).toBe(vectors.premium);
  });

  it("reproduces the sampled seats of the shared vectors to the micrometre", () => {
    for (const v of vectors.samples) {
      const s = seats[v.index]!;
      expect([s.tier, s.side, s.sector, s.row, s.number, s.zone, s.accessible]).toEqual([
        v.tier, v.side, v.sector, v.row, v.number, v.zone, v.accessible,
      ]);
      for (const key of ["x", "y", "z", "nx", "ny"] as const) {
        expect(Math.abs(s[key] - v[key])).toBeLessThan(1e-6);
      }
    }
  });

  it("never repeats a seat key or a position", () => {
    const keys = new Set<string>();
    const spots = new Set<string>();
    for (const s of seats) {
      keys.add(`${s.tier}/${s.side}/${s.sector}/${s.row}/${s.number}`);
      spots.add(`${Math.round(s.x * 1e4)}/${Math.round(s.y * 1e4)}/${Math.round(s.z * 1e4)}`);
    }
    expect(keys.size).toBe(seats.length);
    expect(spots.size).toBe(seats.length);
  });

  it("puts each seat at its row distance from the pitch edge, facing the pitch", () => {
    const hl = defaultSpec.pitch.length / 2;
    const hw = defaultSpec.pitch.width / 2;
    const tiers = new Map(defaultSpec.tiers.map((t) => [t.id, t]));
    for (const s of seats) {
      const t = tiers.get(s.tier)!;
      const expected = t.offset + (s.row - 1) * t.rowDepth;
      const distance =
        Math.abs(s.x) <= hl ? Math.abs(s.y) - hw : Math.abs(s.y) <= hw ? Math.abs(s.x) - hl : Math.hypot(Math.abs(s.x) - hl, Math.abs(s.y) - hw);
      expect(Math.abs(distance - expected)).toBeLessThan(1e-6);
      expect(Math.abs(Math.hypot(s.nx, s.ny) - 1)).toBeLessThan(1e-9);
    }
  });
});
