import { Color } from "three";
import { BLOCKED, FREE, HELD, SOLD } from "../seats/seatState";
import type { Seat } from "../stadium/layout";
import { decorColor } from "./decor";

/** What is drawn for a seat: its server state, or my own choice on top. */
export const SELECTED = 4;
export const MINE = 5;

/** "club": free seats keep their real stadium colour. "status": one flat colour per state. */
export type Palette = "club" | "status";

const state: Record<number, Color> = {
  [HELD]: new Color("#ff8a1f"),
  [SOLD]: new Color("#6e7384"),
  [BLOCKED]: new Color("#6e7384"),
  [SELECTED]: new Color("#ffffff"),
  [MINE]: new Color("#2cff9a"),
};
const flatFree = new Color("#3f86ff");
const flatSold = new Color("#232a4d");
const accessibleFree = new Color("#41d0ff");
const cache = new Map<string, Color>();
const cached = (hex: string) => cache.get(hex) ?? cache.set(hex, new Color(hex)).get(hex)!;

export function seatColor(code: number, seat: Seat, palette: Palette = "club", mosaic?: Map<number, string>): Color {
  if (code !== FREE) return palette === "status" && (code === SOLD || code === BLOCKED) ? flatSold : (state[code] ?? flatFree);
  if (palette === "status") return seat.accessible ? accessibleFree : flatFree;
  return cached(mosaic?.get(seat.index) ?? decorColor(seat));
}
