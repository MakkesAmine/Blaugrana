import { CanvasTexture, RepeatWrapping, SRGBColorSpace } from "three";

function canvasTexture(width: number, height: number, draw: (c: CanvasRenderingContext2D) => void): CanvasTexture {
  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;
  draw(canvas.getContext("2d")!);
  const t = new CanvasTexture(canvas);
  t.colorSpace = SRGBColorSpace;
  t.wrapS = t.wrapT = RepeatWrapping;
  t.anisotropy = 8;
  return t;
}

function write(c: CanvasRenderingContext2D, value: string, x: number, y: number, size: number, max: number) {
  c.font = `800 ${size}px 'Barlow Condensed', 'Arial Narrow', sans-serif`;
  c.textAlign = "center";
  c.textBaseline = "middle";
  c.fillText(value, x, y, max);
}

/** A lettered band, repeated around a ring. Seen from inside, the loop runs backwards, hence the mirror. */
export function banner(value: string, background: string, color: string, repeat: number, mirrored = true): CanvasTexture {
  const t = canvasTexture(1024, 96, (c) => {
    c.fillStyle = background;
    c.fillRect(0, 0, 1024, 96);
    c.fillStyle = color;
    write(c, value, 512, 52, 62, 980);
  });
  t.repeat.set(mirrored ? -repeat : repeat, 1);
  return t;
}

/** A flat sign, not mirrored. */
export function sign(value: string, background: string, color: string, width = 1024, height = 128): CanvasTexture {
  return canvasTexture(width, height, (c) => {
    c.fillStyle = background;
    c.fillRect(0, 0, width, height);
    c.fillStyle = color;
    write(c, value, width / 2, height / 2 + 4, height * 0.72, width - 40);
  });
}

/** A giant screen. The club badge is drawn only if the private file exists on this machine. */
export function scoreboard(onReady: () => void): CanvasTexture {
  const draw = (c: CanvasRenderingContext2D, badge?: HTMLImageElement) => {
    const g = c.createLinearGradient(0, 0, 512, 256);
    g.addColorStop(0, "#0b3d91");
    g.addColorStop(1, "#7d0a37");
    c.fillStyle = g;
    c.fillRect(0, 0, 512, 256);
    c.fillStyle = "#ffffff";
    write(c, "0 - 0", 256, 120, 120, 300);
    c.fillStyle = "#ffd21f";
    write(c, "FORÇA BARÇA!", 256, 212, 56, 480);
    if (badge) {
      c.drawImage(badge, 34, 60, 90, 99);
      c.drawImage(badge, 388, 60, 90, 99);
    }
  };
  const t = canvasTexture(512, 256, (c) => draw(c));
  const badge = new Image();
  badge.onload = () => {
    draw((t.image as HTMLCanvasElement).getContext("2d")!, badge);
    t.needsUpdate = true;
    onReady();
  };
  badge.src = "/local/crest.svg";
  return t;
}

/** The glass boxes of the premium ring: lit windows between thin mullions. */
export function windows(repeat: number): CanvasTexture {
  const t = canvasTexture(256, 64, (c) => {
    c.fillStyle = "#141b36";
    c.fillRect(0, 0, 256, 64);
    for (let i = 0; i < 8; i++) {
      c.fillStyle = ["#ffd98a", "#9fc4ff", "#ffe9b8", "#3a4a78"][(i * 5) % 4]!;
      c.fillRect(i * 32 + 4, 10, 24, 44);
    }
  });
  t.repeat.set(-repeat, 1);
  return t;
}
