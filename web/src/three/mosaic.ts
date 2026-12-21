import { defaultSpec, type Seat } from "../stadium/layout";

/**
 * A giant picture drawn with the seats behind one goal, one pixel per seat, across the three upper rings.
 * The picture is read from the private folder when it exists; nothing of it is in the code.
 */
const RINGS = new Map(defaultSpec.tiers.filter((t) => t.id !== "LOWER").map((t) => [t.id, t]));
const NEAR = RINGS.get("MIDDLE")!.offset;
const FAR = Math.max(...[...RINGS.values()].map((t) => t.offset + (t.rows - 1) * t.rowDepth));

/** Where a seat falls in the picture (0..1 from the top left, seen from the pitch), or null if outside. */
export function mosaicPoint(s: Pick<Seat, "tier" | "nx" | "y" | "row">, aspect: number): [number, number] | null {
  const tier = RINGS.get(s.tier);
  if (!tier || s.nx > -0.999) return null;
  const distance = tier.offset + (s.row - 1) * tier.rowDepth;
  const u = 0.5 - s.y / ((FAR - NEAR) * aspect); // facing east, the viewer's right is towards negative y
  return u >= 0 && u <= 1 ? [u, (FAR - distance) / (FAR - NEAR)] : null;
}

const hex = (v: number) => v.toString(16).padStart(2, "0");

/** Seat index -> colour. Empty when the picture is missing. */
export function loadMosaic(seats: Seat[], url: string): Promise<Map<number, string>> {
  return new Promise((resolve) => {
    const image = new Image();
    image.onerror = () => resolve(new Map());
    image.onload = () => {
      const aspect = (image.naturalWidth || 1) / (image.naturalHeight || 1);
      const canvas = document.createElement("canvas");
      canvas.width = 128;
      canvas.height = Math.round(128 / aspect);
      const c = canvas.getContext("2d");
      if (!c) return resolve(new Map());
      c.drawImage(image, 0, 0, canvas.width, canvas.height);
      const pixels = c.getImageData(0, 0, canvas.width, canvas.height).data;
      const colors = new Map<number, string>();
      for (const s of seats) {
        const at = mosaicPoint(s, aspect);
        if (!at) continue;
        const i = 4 * (Math.min(canvas.height - 1, Math.floor(at[1] * canvas.height)) * canvas.width + Math.min(canvas.width - 1, Math.floor(at[0] * canvas.width)));
        if (pixels[i + 3]! > 127) colors.set(s.index, `#${hex(pixels[i]!)}${hex(pixels[i + 1]!)}${hex(pixels[i + 2]!)}`);
      }
      resolve(colors);
    };
    image.src = url;
  });
}
