import spec from "../../../stadium/spec/camp-nou.json";

export interface Seat {
  index: number;
  tier: string;
  side: string;
  sector: number;
  row: number;
  number: number;
  zone: string;
  accessible: boolean;
  premium: boolean;
  x: number;
  y: number;
  z: number;
  nx: number;
  ny: number;
}

export interface Tier {
  id: string;
  level: number;
  rows: number;
  offset: number;
  rowDepth: number;
  baseHeight: number;
  rise: number;
  seatWidth: number;
  aisleSeats: number;
  premium: boolean;
  accessibleRows: number;
  accessiblePerSector: number;
}

export interface StadiumSpec {
  pitch: { length: number; width: number };
  sectors: { side: string; count: number }[];
  tiers: Tier[];
}

export const defaultSpec: StadiumSpec = spec as StadiumSpec;

/** Position and inward unit normal at arc length s on the loop around the pitch at offset d. */
export function pointAt(s: number, d: number, length: number, width: number): [number, number, number, number] {
  const hl = length / 2;
  const hw = width / 2;
  const q = (Math.PI * d) / 2;
  const segs = [hl, q, width, q, length, q, width, q, hl];
  let k = 0;
  let t = s;
  for (; k < segs.length; k++) {
    if (t < segs[k]! || k === segs.length - 1) break;
    t -= segs[k]!;
  }
  switch (k) {
    case 0:
      return [t, -(hw + d), 0, 1];
    case 8:
      return [-hl + t, -(hw + d), 0, 1];
    case 1:
    case 3:
    case 5:
    case 7: {
      const cx = k === 1 || k === 3 ? hl : -hl;
      const cy = k === 1 || k === 7 ? -hw : hw;
      const a0 = k === 1 ? -90 : k === 3 ? 0 : k === 5 ? 90 : 180;
      const phi = (a0 * Math.PI) / 180 + t / d;
      return [cx + d * Math.cos(phi), cy + d * Math.sin(phi), -Math.cos(phi), -Math.sin(phi)];
    }
    case 2:
      return [hl + d, -hw + t, -1, 0];
    case 4:
      return [hl - t, hw + d, 0, -1];
    default:
      return [-hl - d, hw - t, 1, 0];
  }
}

/**
 * Generates every seat from the parameters. Same algorithm as the Java and Python versions:
 * counts and numbering use integer arithmetic, so all three give the same seats.
 */
export function generateSeats(s: StadiumSpec = defaultSpec): Seat[] {
  const { length, width } = s.pitch;
  const sectorSide: string[] = [];
  const sectorNumber: number[] = [];
  const counters = new Map<string, number>();
  for (const group of s.sectors) {
    for (let c = 0; c < group.count; c++) {
      const next = (counters.get(group.side) ?? 0) + 1;
      counters.set(group.side, next);
      sectorSide.push(group.side);
      sectorNumber.push(next);
    }
  }
  const sectorCount = sectorSide.length;
  const seats: Seat[] = [];
  for (const tier of s.tiers) {
    for (let r = 0; r < tier.rows; r++) {
      const d = tier.offset + r * tier.rowDepth;
      const perimeter = 2 * length + 2 * width + 2 * Math.PI * d;
      const n = Math.floor(perimeter / tier.seatWidth);
      const step = perimeter / n;
      for (let k = 0; k < sectorCount; k++) {
        const a = Math.floor((k * n + sectorCount - 1) / sectorCount);
        const b = Math.floor(((k + 1) * n + sectorCount - 1) / sectorCount);
        const side = sectorSide[k]!;
        const group = side === "TRIBUNA" ? "TRIBUNA" : side === "LATERAL" ? "LATERAL" : "GOAL";
        for (let i = a + tier.aisleSeats; i < b; i++) {
          const number = i - (a + tier.aisleSeats) + 1;
          const [x, y, nx, ny] = pointAt((i + 0.5) * step, d, length, width);
          seats.push({
            index: seats.length,
            tier: tier.id,
            side,
            sector: sectorNumber[k]!,
            row: r + 1,
            number,
            zone: `${tier.id}_${group}`,
            accessible: r + 1 <= tier.accessibleRows && number <= tier.accessiblePerSector,
            premium: tier.premium,
            x,
            y,
            z: tier.baseHeight + tier.rise * r,
            nx,
            ny,
          });
        }
      }
    }
  }
  return seats;
}
