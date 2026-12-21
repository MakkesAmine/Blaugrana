import { CanvasTexture, SRGBColorSpace, RepeatWrapping } from "three";

/** The grass and the white lines, painted by code (no image file, so nothing to license). */
export function pitchTexture(length = 105, width = 68): CanvasTexture {
  const ppm = 18; // pixels per metre
  const canvas = document.createElement("canvas");
  canvas.width = Math.round(length * ppm);
  canvas.height = Math.round(width * ppm);
  const c = canvas.getContext("2d")!;
  const stripes = 14;
  for (let i = 0; i < stripes; i++) {
    c.fillStyle = i % 2 ? "#2f7d34" : "#3a8c3f";
    c.fillRect((i * canvas.width) / stripes, 0, canvas.width / stripes + 1, canvas.height);
  }
  // cross-cut bands and grain, so the grass does not look painted flat (seeded: the same every time)
  for (let j = 0; j < 8; j += 2) {
    c.fillStyle = "rgba(255,255,255,0.045)";
    c.fillRect(0, (j * canvas.height) / 8, canvas.width, canvas.height / 8);
  }
  let seed = 7;
  const random = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
  for (let i = 0; i < 90000; i++) {
    c.fillStyle = random() > 0.5 ? "rgba(190,255,150,0.09)" : "rgba(0,40,10,0.12)";
    c.fillRect(random() * canvas.width, random() * canvas.height, 2, 5);
  }
  c.strokeStyle = "rgba(255,255,255,0.92)";
  c.lineWidth = 0.14 * ppm * 1.6;
  const X = (m: number) => (m + length / 2) * ppm;
  const Y = (m: number) => (m + width / 2) * ppm;
  c.strokeRect(X(-length / 2) + 2, Y(-width / 2) + 2, length * ppm - 4, width * ppm - 4);
  c.beginPath(); c.moveTo(X(0), Y(-width / 2)); c.lineTo(X(0), Y(width / 2)); c.stroke();
  c.beginPath(); c.arc(X(0), Y(0), 9.15 * ppm, 0, Math.PI * 2); c.stroke();
  c.beginPath(); c.arc(X(0), Y(0), 0.3 * ppm, 0, Math.PI * 2); c.fillStyle = "#fff"; c.fill();
  for (const side of [-1, 1]) {
    const goalLine = side * (length / 2);
    const box = (depth: number, w: number) => c.strokeRect(side < 0 ? X(goalLine) : X(goalLine - depth), Y(-w / 2), depth * ppm, w * ppm);
    box(16.5, 40.3);
    box(5.5, 18.3);
    c.beginPath(); c.arc(X(goalLine - side * 11), Y(0), 0.3 * ppm, 0, Math.PI * 2); c.fill();
    c.beginPath(); c.arc(X(goalLine - side * 11), Y(0), 9.15 * ppm, side < 0 ? -0.93 : Math.PI - 0.93, side < 0 ? 0.93 : Math.PI + 0.93); c.stroke();
  }
  const t = new CanvasTexture(canvas);
  t.colorSpace = SRGBColorSpace;
  t.anisotropy = 8;
  t.wrapS = t.wrapT = RepeatWrapping;
  return t;
}
