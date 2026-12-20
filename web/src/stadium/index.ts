import { generateSeats, type Seat } from "./layout";

export const SIDE_LABEL: Record<string, string> = { TRIBUNA: "Tribuna", LATERAL: "Lateral", GOL_NORD: "Gol Nord", GOL_SUD: "Gol Sud" };
export const TIER_LABEL: Record<string, string> = { LOWER: "Lower tier", MIDDLE: "Middle tier", PREMIUM: "Premium ring", UPPER: "Upper tier" };
export const TIER_ORDER = ["LOWER", "MIDDLE", "PREMIUM", "UPPER"];
export const SIDE_ORDER = ["TRIBUNA", "LATERAL", "GOL_NORD", "GOL_SUD"];

export interface SeatIndex {
  seats: Seat[];
  /** seat id (the number the server uses) -> seat */
  byId(id: number): Seat | undefined;
  sectors(tier: string, side: string): number[];
  /** rows of a sector, in order, each row a list of seats */
  rows(tier: string, side: string, sector: number): Seat[][];
}

/** Seat ids are the generator index plus one: the same numbering as the database. */
export function buildIndex(seats: Seat[] = generateSeats()): SeatIndex {
  const groups = new Map<string, Seat[][]>();
  for (const s of seats) {
    const key = `${s.tier}/${s.side}/${s.sector}`;
    let rows = groups.get(key);
    if (!rows) groups.set(key, (rows = []));
    (rows[s.row - 1] ??= []).push(s);
  }
  return {
    seats,
    byId: (id) => seats[id - 1],
    sectors: (tier, side) =>
      [...groups.keys()]
        .filter((k) => k.startsWith(`${tier}/${side}/`))
        .map((k) => Number(k.split("/")[2]))
        .sort((a, b) => a - b),
    rows: (tier, side, sector) => (groups.get(`${tier}/${side}/${sector}`) ?? []).filter(Boolean),
  };
}

let shared: SeatIndex | null = null;
export function seatIndex(): SeatIndex {
  return (shared ??= buildIndex());
}

export function seatId(s: Seat): number {
  return s.index + 1;
}
