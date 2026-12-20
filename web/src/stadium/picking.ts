import { arcOf, distanceToPitch, loopLength, rowOffset, terraceHeight, tierExtent } from "./geometry";
import type { Seat, StadiumSpec } from "./layout";

/**
 * Finds the seat under a ray by arithmetic: the seats lie on the terraces, so the ray is followed until it
 * goes under a terrace surface, then the row and the position along the row give the seat. The cost does not
 * depend on the number of seats (no test against 104,000 instances).
 */
export class SeatPicker3D {
  /** per tier, per row: slot -> seat id (0 = aisle) */
  private table: Int32Array[][] = [];

  constructor(private spec: StadiumSpec, seats: Seat[]) {
    const { length, width } = spec.pitch;
    this.table = spec.tiers.map((t) =>
      Array.from({ length: t.rows }, (_, r) => new Int32Array(Math.floor(loopLength(rowOffset(t, r), length, width) / t.seatWidth))),
    );
    const tierIndex = new Map(spec.tiers.map((t, i) => [t.id, i]));
    for (const s of seats) {
      const ti = tierIndex.get(s.tier)!;
      const t = spec.tiers[ti]!;
      const d = rowOffset(t, s.row - 1);
      const n = this.table[ti]![s.row - 1]!.length;
      const slot = Math.min(n - 1, Math.floor(arcOf(s.x, s.y, d, length, width) / (loopLength(d, length, width) / n)));
      this.table[ti]![s.row - 1]![slot] = s.index + 1;
    }
  }

  /**
   * @param o ray origin and @param dir direction, in stadium coordinates (x along the pitch, y across it, z up)
   * @returns the seat id, or 0 if the ray meets no seat
   */
  pick(o: [number, number, number], dir: [number, number, number], maxDistance = 600): number {
    const { length, width } = this.spec.pitch;
    let best = Infinity;
    let bestSeat = 0;
    const step = 0.5;
    for (let ti = 0; ti < this.spec.tiers.length; ti++) {
      const t = this.spec.tiers[ti]!;
      const { near, far } = tierExtent(t);
      const above = (tt: number): number => {
        const x = o[0] + dir[0] * tt;
        const y = o[1] + dir[1] * tt;
        const z = o[2] + dir[2] * tt;
        const d = distanceToPitch(x, y, length, width);
        if (d < near - 1 || d > far + 1) return NaN; // a margin, so a crossing right at the edge is still seen
        return z - terraceHeight(t, d);
      };
      let prev = NaN;
      let prevT = 0;
      for (let tt = 0; tt < Math.min(maxDistance, best); tt += step) {
        const f = above(tt);
        if (!Number.isNaN(prev) && !Number.isNaN(f) && prev >= 0 && f < 0) {
          let lo = prevT;
          let hi = tt;
          for (let i = 0; i < 24; i++) {
            const mid = (lo + hi) / 2;
            if (above(mid) >= 0) lo = mid; else hi = mid;
          }
          const hit = (lo + hi) / 2;
          const x = o[0] + dir[0] * hit;
          const y = o[1] + dir[1] * hit;
          const dH = distanceToPitch(x, y, length, width);
          if (dH < near || dH > far) break; // the crossing is in the margin, not on a row
          const r = Math.min(t.rows - 1, Math.max(0, Math.round((dH - t.offset) / t.rowDepth)));
          const fraction = arcOf(x, y, dH, length, width) / loopLength(dH, length, width);
          const row = this.table[ti]![r]!;
          const slot = Math.min(row.length - 1, Math.floor(fraction * row.length));
          if (hit < best) {
            best = hit;
            bestSeat = row[slot] ?? 0;
          }
          break;
        }
        prev = f;
        prevT = tt;
      }
    }
    return bestSeat;
  }
}
