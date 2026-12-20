import type { StadiumSpec, Tier } from "./layout";

/** Distance from a point to the pitch rectangle: positive outside, negative inside. */
export function distanceToPitch(x: number, y: number, length: number, width: number): number {
  const hl = length / 2;
  const hw = width / 2;
  const dx = Math.abs(x) - hl;
  const dy = Math.abs(y) - hw;
  if (dx > 0 && dy > 0) return Math.hypot(dx, dy);
  if (dx > 0) return dx;
  if (dy > 0) return dy;
  return Math.max(dx, dy);
}

export function loopLength(d: number, length: number, width: number): number {
  return 2 * length + 2 * width + 2 * Math.PI * d;
}

/**
 * Arc length of the point of the loop at offset d that is closest to (x, y): the inverse of the generator's
 * position function. The loop starts in the middle of the south side and runs towards the east.
 */
export function arcOf(x: number, y: number, d: number, length: number, width: number): number {
  const hl = length / 2;
  const hw = width / 2;
  const q = (Math.PI * d) / 2;
  const total = loopLength(d, length, width);
  if (Math.abs(x) <= hl && y < 0) return x >= 0 ? x : total - hl + (x + hl);        // south straight
  if (x > hl && y < -hw) return hl + d * (Math.atan2(y + hw, x - hl) + Math.PI / 2); // south-east corner
  if (x > hl && Math.abs(y) <= hw) return hl + q + (y + hw);                         // east straight
  if (x > hl) return hl + q + width + d * Math.atan2(y - hw, x - hl);                // north-east corner
  if (Math.abs(x) <= hl) return hl + q + width + q + (hl - x);                       // north straight
  if (y > hw) return hl + q + width + q + length + d * (Math.atan2(y - hw, x + hl) - Math.PI / 2); // north-west corner
  if (Math.abs(y) <= hw) return hl + q + width + q + length + q + (hw - y);          // west straight
  const phi = Math.atan2(y + hw, x + hl);                                            // south-west corner
  return hl + q + width + q + length + q + width + d * ((phi < 0 ? phi + 2 * Math.PI : phi) - Math.PI);
}

/** Height of the terrace of a tier at distance d from the pitch (the surface the seats are bolted on). */
export function terraceHeight(t: Tier, d: number): number {
  return t.baseHeight + (t.rise * (d - t.offset)) / t.rowDepth;
}

/** Offset of row r (0-based) of a tier. */
export function rowOffset(t: Tier, r: number): number {
  return t.offset + r * t.rowDepth;
}

export function tierExtent(t: Tier): { near: number; far: number } {
  return { near: t.offset - t.rowDepth / 2, far: t.offset + (t.rows - 0.5) * t.rowDepth };
}

export function outerOffset(spec: StadiumSpec): number {
  return Math.max(...spec.tiers.map((t) => tierExtent(t).far));
}
