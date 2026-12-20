import { Color } from "three";
import { BLOCKED, FREE, HELD, SOLD } from "../seats/seatState";

/** What is drawn for a seat: its server state, or my own choice on top. */
export const SELECTED = 4;
export const MINE = 5;

const palette: Record<number, Color> = {
  [FREE]: new Color("#4f8dff"),
  [HELD]: new Color("#7b6fc4"),
  [SOLD]: new Color("#232a4d"),
  [BLOCKED]: new Color("#232a4d"),
  [SELECTED]: new Color("#ffcf3f"),
  [MINE]: new Color("#5ee0a0"),
};
const accessibleFree = new Color("#41d0ff");

export function seatColor(code: number, accessible: boolean): Color {
  return code === FREE && accessible ? accessibleFree : (palette[code] ?? palette[FREE]!);
}
