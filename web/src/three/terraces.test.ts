import { describe, expect, it } from "vitest";
import { outerOffset } from "../stadium/geometry";
import { defaultSpec } from "../stadium/layout";
import { facadeGeometry, roofGeometry, terraceGeometry, terraceProfile } from "./terraces";

const { length, width } = defaultSpec.pitch;

describe("stadium surfaces", () => {
  it("every terrace profile climbs from the ground and back, in order of distance", () => {
    for (const t of defaultSpec.tiers) {
      const p = terraceProfile(t);
      expect(p[0]![1]).toBe(0);
      expect(p.at(-1)![1]).toBe(0);
      const treads = p.slice(1, -1);
      for (let i = 2; i < treads.length; i++) expect(treads[i]![0]).toBeGreaterThanOrEqual(treads[i - 2]![0]);
      for (let i = 2; i < treads.length; i += 2) expect(treads[i]![1]).toBeGreaterThan(treads[i - 2]![1]);
    }
  });

  it("builds finite geometry that stays inside the outer wall", () => {
    const outer = outerOffset(defaultSpec) + 12;
    for (const g of [...defaultSpec.tiers.map((t) => terraceGeometry(t, length, width)), facadeGeometry(defaultSpec), roofGeometry(defaultSpec)]) {
      const pos = g.getAttribute("position").array as Float32Array;
      expect(pos.length % 3).toBe(0);
      for (let i = 0; i < pos.length; i++) expect(Number.isFinite(pos[i])).toBe(true);
      g.computeBoundingBox();
      expect(g.boundingBox!.max.x).toBeLessThan(length / 2 + outer);
      expect(g.boundingBox!.max.y).toBeLessThan(width / 2 + outer);
    }
  });
});
