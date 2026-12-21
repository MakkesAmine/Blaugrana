import { useMemo } from "react";
import { ConeGeometry, DoubleSide, OctahedronGeometry } from "three";
import type { Seat } from "../stadium/layout";
import { decorColor, seatNoise } from "./decor";
import { Copies, type Copy } from "./instances";

const SKIN = ["#e8b48f", "#c68b6a", "#8d5a3c", "#f0c4a0"];

/**
 * Match day: supporters on one seat in two, wearing the colour of their seat so the mottos read as a tifo.
 * Pure decoration; it hides availability, so it is off by default. `viewer` is the seat looked from: the
 * neighbours right in front of the eyes are left out.
 */
export function Crowd({ seats, viewer, mosaic }: { seats: Seat[]; viewer: Seat | null; mosaic?: Map<number, string> }) {
  const { bodies, heads } = useMemo(() => {
    const present = seats.filter((s, i) => i % 2 === 0 && !(viewer && Math.hypot(s.x - viewer.x, s.y - viewer.y, s.z - viewer.z) < 4));
    const bodies: Copy[] = present.map((s) => {
      const n = seatNoise(s);
      const c = n < 0.03 ? "#ffffff" : n < 0.06 ? "#ffd21f" : (mosaic?.get(s.index) ?? decorColor(s));
      return { p: [s.x, s.y, s.z + 0.72], s: [1, 1, 0.85 + n * 0.3], c };
    });
    const heads: Copy[] = present.map((s) => {
      const n = seatNoise(s);
      return { p: [s.x, s.y, s.z + 1.12 + n * 0.12], s: [1, 1, 1], c: SKIN[Math.floor(n * 97) % SKIN.length]! };
    });
    return { bodies, heads };
  }, [seats, viewer, mosaic]);
  // a four-sided cone standing upright for the shoulders, eight triangles for the head
  const body = useMemo(() => new ConeGeometry(0.42, 0.75, 4, 1, true).rotateX(Math.PI / 2), []);
  const head = useMemo(() => new OctahedronGeometry(0.17), []);
  return (
    <>
      <Copies items={bodies}>
        <primitive object={body} attach="geometry" />
        <meshLambertMaterial side={DoubleSide} />
      </Copies>
      <Copies items={heads}>
        <primitive object={head} attach="geometry" />
        <meshLambertMaterial />
      </Copies>
    </>
  );
}
