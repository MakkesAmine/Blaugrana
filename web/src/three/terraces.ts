import { BufferGeometry, Float32BufferAttribute } from "three";
import { loopLength, outerOffset, rowOffset } from "../stadium/geometry";
import { pointAt, type StadiumSpec, type Tier } from "../stadium/layout";

/**
 * A surface made by sweeping a profile (distance from the pitch, height) once around the stadium.
 * Coordinates are the stadium's own (x along the pitch, y across, z up).
 */
export function sweep(profile: [number, number][], length: number, width: number, samples = 400): BufferGeometry {
  const positions: number[] = [];
  const indices: number[] = [];
  const m = profile.length;
  for (let k = 0; k <= samples; k++) {
    const f = k / samples;
    for (const [d, z] of profile) {
      const [x, y] = pointAt(f * loopLength(d, length, width) * 0.999999, d, length, width);
      positions.push(x, y, z);
    }
  }
  for (let k = 0; k < samples; k++) {
    for (let j = 0; j < m - 1; j++) {
      const a = k * m + j;
      const b = a + m;
      indices.push(a, a + 1, b, b, a + 1, b + 1);
    }
  }
  const g = new BufferGeometry();
  g.setAttribute("position", new Float32BufferAttribute(positions, 3));
  g.setIndex(indices);
  g.computeVertexNormals();
  return g;
}

/** The stepped concrete of one tier: a tread under each row and a riser up to the next. */
export function terraceProfile(t: Tier): [number, number][] {
  const h = t.rowDepth / 2;
  const below = 0.28;
  const p: [number, number][] = [[rowOffset(t, 0) - h, 0]];
  for (let r = 0; r < t.rows; r++) {
    const z = t.baseHeight + t.rise * r - below;
    p.push([rowOffset(t, r) - h, z], [rowOffset(t, r) + h, z]);
  }
  p.push([rowOffset(t, t.rows - 1) + h, 0]);
  return p;
}

export function terraceGeometry(t: Tier, length: number, width: number): BufferGeometry {
  return sweep(terraceProfile(t), length, width);
}

/** Outer wall, from the ground up past the last row. */
export function facadeGeometry(spec: StadiumSpec): BufferGeometry {
  const outer = outerOffset(spec) + 2.5;
  const top = Math.max(...spec.tiers.map((t) => t.baseHeight + t.rise * t.rows)) + 4;
  return sweep([[outer, 0], [outer, top]], spec.pitch.length, spec.pitch.width);
}

/** A light canopy over the stands, seen through from above. */
export function roofGeometry(spec: StadiumSpec): BufferGeometry {
  const outer = outerOffset(spec) + 7;
  const inner = Math.min(...spec.tiers.map((t) => t.offset)) + 34;
  const top = Math.max(...spec.tiers.map((t) => t.baseHeight + t.rise * t.rows)) + 9;
  return sweep([[inner, top - 2], [outer, top + 3]], spec.pitch.length, spec.pitch.width, 360);
}
