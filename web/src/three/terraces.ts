import { BufferGeometry, Float32BufferAttribute } from "three";
import { loopLength, outerOffset, rowOffset } from "../stadium/geometry";
import { pointAt, type StadiumSpec, type Tier } from "../stadium/layout";

/**
 * A surface made by sweeping a profile (distance from the pitch, height) once around the stadium.
 * Coordinates are the stadium's own (x along the pitch, y across, z up).
 */
export function sweep(profile: [number, number][], length: number, width: number, samples = 400, shades?: number[]): BufferGeometry {
  const positions: number[] = [];
  const uvs: number[] = [];
  const colors: number[] = [];
  const indices: number[] = [];
  const m = profile.length;
  for (let k = 0; k <= samples; k++) {
    const f = k / samples;
    profile.forEach(([d, z], j) => {
      const [x, y] = pointAt(f * loopLength(d, length, width) * 0.999999, d, length, width);
      positions.push(x, y, z);
      uvs.push(f, j / Math.max(1, m - 1));
      if (shades) colors.push(shades[j]!, shades[j]!, shades[j]!);
    });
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
  g.setAttribute("uv", new Float32BufferAttribute(uvs, 2));
  if (shades) g.setAttribute("color", new Float32BufferAttribute(colors, 3));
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
  const profile = terraceProfile(t);
  // baked shading: each step is bright at its front edge and dark in the corner under the next riser
  const shades = profile.map((_, j) => (j === 0 || j === profile.length - 1 ? 0.45 : j % 2 ? 1 : 0.55));
  return sweep(profile, length, width, 400, shades);
}

/** Outer wall, from the ground up past the last row. */
export function facadeGeometry(spec: StadiumSpec): BufferGeometry {
  const outer = outerOffset(spec) + 2.5;
  const top = Math.max(...spec.tiers.map((t) => t.baseHeight + t.rise * t.rows)) + 4;
  return sweep([[outer, 0], [outer, top]], spec.pitch.length, spec.pitch.width);
}

/** A horizontal concrete balcony running all around the outside, at height z. */
export function slabGeometry(spec: StadiumSpec, z: number, depth = 4.5): BufferGeometry {
  const wall = outerOffset(spec) + 2.5;
  return sweep([[wall, z], [wall + depth, z], [wall + depth, z - 1.1], [wall, z - 1.1]], spec.pitch.length, spec.pitch.width, 320);
}

/** A light canopy over the stands, seen through from above. */
export function roofGeometry(spec: StadiumSpec): BufferGeometry {
  const outer = outerOffset(spec) + 7;
  const inner = Math.max(...spec.tiers.map((t) => t.offset)) + 2;
  const top = Math.max(...spec.tiers.map((t) => t.baseHeight + t.rise * t.rows)) + 9;
  return sweep([[inner, top - 2], [outer, top + 3]], spec.pitch.length, spec.pitch.width, 360);
}
