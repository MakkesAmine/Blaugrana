import type { Seat } from "../stadium/layout";

/**
 * The colours of the seats themselves: a garnet and blue bowl with two mottos spelled with seats on the
 * long sides. Pure functions, no texture and no canvas, so they can be tested.
 */
export const DECOR = {
  red: "#c4142f", redDeep: "#99102e", blau: "#1747a6", blauDeep: "#0f2f74", navy: "#131f52", gold: "#ffd21f",
} as const;

// 5 x 7 letters, top line first
const FONT: Record<string, string[]> = {
  A: [".111.", "1...1", "1...1", "11111", "1...1", "1...1", "1...1"],
  B: ["1111.", "1...1", "1...1", "1111.", "1...1", "1...1", "1111."],
  C: [".1111", "1....", "1....", "1....", "1....", "1....", ".1111"],
  E: ["11111", "1....", "1....", "1111.", "1....", "1....", "11111"],
  F: ["11111", "1....", "1....", "1111.", "1....", "1....", "1...."],
  L: ["1....", "1....", "1....", "1....", "1....", "1....", "11111"],
  M: ["1...1", "11.11", "1.1.1", "1.1.1", "1...1", "1...1", "1...1"],
  N: ["1...1", "11..1", "11..1", "1.1.1", "1..11", "1..11", "1...1"],
  O: [".111.", "1...1", "1...1", "1...1", "1...1", "1...1", ".111."],
  Q: [".111.", "1...1", "1...1", "1...1", "1.1.1", "1..1.", ".11.1"],
  R: ["1111.", "1...1", "1...1", "1111.", "1.1..", "1..1.", "1...1"],
  S: [".1111", "1....", "1....", ".111.", "....1", "....1", "1111."],
  U: ["1...1", "1...1", "1...1", "1...1", "1...1", "1...1", ".111."],
};
// accented letters reuse the plain shape; the accent or cedilla gets its own seat rows
const BASE: Record<string, string> = { "É": "E", "Ç": "C" };

/** north: the long side facing the default view (read from the south). south: the one opposite. */
export const MOTTOS = { north: ["MÉS QUE", "UN CLUB"], south: ["FORÇA", "BARÇA"] } as const;

const CELL = 2.3; // metres per letter cell along the stand
const ROWS_PER_CELL = 2;
const LINE_TOP = [30, 15] as const; // highest seat row (1-based) of each line of text

export function isLetter(s: Pick<Seat, "tier" | "x" | "y" | "ny" | "row">): boolean {
  if (s.tier !== "MIDDLE" || Math.abs(s.ny) < 0.999) return false;
  const north = s.y > 0;
  const lines = north ? MOTTOS.north : MOTTOS.south;
  const readingX = north ? s.x : -s.x; // the viewer's left to right
  for (let i = 0; i < 2; i++) {
    const text = lines[i]!;
    const cells = text.length * 6 - 1;
    const column = Math.floor(readingX / CELL + cells / 2);
    if (column < 0 || column >= cells || column % 6 === 5) continue;
    const char = text[Math.floor(column / 6)]!;
    const top = LINE_TOP[i]!;
    const line = Math.floor((top - s.row) / ROWS_PER_CELL);
    if (char === "É" && s.row === top + 1) return column % 6 === 2 || column % 6 === 3;
    if (char === "Ç" && line === 7) return column % 6 === 2;
    if (line < 0 || line > 6) continue;
    const glyph = FONT[BASE[char] ?? char];
    if (glyph) return glyph[line]![column % 6] === "1";
  }
  return false;
}

/** The same every time for a given seat: used to break up flat areas of colour. */
export function seatNoise(s: Pick<Seat, "sector" | "row" | "x" | "y">): number {
  const v = Math.sin(s.x * 12.9898 + s.y * 78.233 + s.row * 37.719 + s.sector) * 43758.5453;
  return v - Math.floor(v);
}

export function decorColor(s: Pick<Seat, "tier" | "sector" | "x" | "y" | "ny" | "row">): string {
  if (isLetter(s)) return DECOR.gold;
  const n = seatNoise(s);
  switch (s.tier) {
    case "LOWER": return n < 0.8 ? DECOR.red : n < 0.93 ? DECOR.redDeep : DECOR.blau;
    case "MIDDLE": {
      if (Math.abs(s.ny) < 0.5) return n < 0.85 ? DECOR.blau : DECOR.redDeep; // behind the goals
      return n < 0.82 ? DECOR.redDeep : n < 0.93 ? DECOR.red : DECOR.blauDeep;
    }
    case "PREMIUM": return n < 0.85 ? DECOR.navy : DECOR.blauDeep;
    default:
      return s.sector % 3 === 0 ? (n < 0.8 ? DECOR.redDeep : DECOR.blauDeep) : n < 0.85 ? DECOR.blau : DECOR.blauDeep;
  }
}
