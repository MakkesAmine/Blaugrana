import { useMemo } from "react";
import { BufferGeometry, DoubleSide, Float32BufferAttribute } from "three";
import type { StadiumSpec } from "../stadium/layout";
import { Exterior } from "./Exterior";
import { Roof } from "./Roof";
import { Sky } from "./Sky";
import { sweep } from "./terraces";
import { banner, windows } from "./textures";

/** Everything around the seats. None of it can be picked. */

function Goals({ half }: { half: number }) {
  // a net of thin lines behind each frame
  const net = useMemo(() => {
    const p: number[] = [];
    const line = (a: number[], b: number[]) => p.push(...a, ...b);
    for (let i = 0; i <= 12; i++) {
      const y = -3.66 + (i * 7.32) / 12;
      line([2, y, 0], [2, y, 2.44]);
      line([0, y, 2.44], [2, y, 2.44]);
    }
    for (let j = 0; j <= 4; j++) line([2, -3.66, (j * 2.44) / 4], [2, 3.66, (j * 2.44) / 4]);
    for (const y of [-3.66, 3.66]) for (let j = 1; j <= 4; j++) line([0, y, (j * 2.44) / 4], [2, y, (j * 2.44) / 4]);
    const g = new BufferGeometry();
    g.setAttribute("position", new Float32BufferAttribute(p, 3));
    return g;
  }, []);
  return (
    <>
      {[-1, 1].map((s) => (
        <group key={s} position={[s * half, 0, 0]} scale={[s, 1, 1]}>
          {[-3.66, 3.66].map((y) => <mesh key={y} position={[0, y, 1.22]}><boxGeometry args={[0.14, 0.14, 2.44]} /><meshBasicMaterial color="#ffffff" /></mesh>)}
          <mesh position={[0, 0, 2.44]}><boxGeometry args={[0.14, 7.46, 0.14]} /><meshBasicMaterial color="#ffffff" /></mesh>
          <lineSegments geometry={net}><lineBasicMaterial color="#e8ecf5" transparent opacity={0.55} /></lineSegments>
        </group>
      ))}
    </>
  );
}

export function Scenery({ spec, night, simple, fullRoof }: { spec: StadiumSpec; night: boolean; simple: boolean; fullRoof: boolean }) {
  const { length, width } = spec.pitch;

  // tier fronts: a lettered ribbon on two rings and glass boxes on the premium one
  const fronts = useMemo(
    () =>
      spec.tiers.slice(1).map((t) => {
        const d = t.offset - t.rowDepth / 2 - 0.06;
        const tall = t.premium ? 2 : 1.9;
        return {
          id: t.id,
          premium: t.premium,
          geometry: sweep([[d, t.baseHeight - 0.35 - tall], [d, t.baseHeight - 0.35]], length, width, 400),
          map: t.premium ? windows(70) : t.id === "MIDDLE" ? banner("MÉS QUE UN CLUB  ★  FORÇA BARÇA", "#8c0c3e", "#ffe27a", 8) : banner("FC BARCELONA  ★  SPOTIFY CAMP NOU", "#0a3d85", "#ffffff", 7),
        };
      }),
    [spec, length, width],
  );
  const boards = useMemo(() => banner("MÉS QUE UN CLUB  ●  FORÇA BARÇA  ●  SPOTIFY", "#0b1030", "#ffd44d", 1), []);

  return (
    <>
      <Sky night={night} />
      <mesh position={[0, 0, -0.03]}><planeGeometry args={[length + 30, width + 30]} /><meshLambertMaterial color={night ? "#2a2e40" : "#6c6f78"} /></mesh>
      <mesh position={[0, 0, 0]}><planeGeometry args={[length + 8, width + 8]} /><meshLambertMaterial color={night ? "#2c7f3c" : "#2f7d34"} /></mesh>
      <Goals half={length / 2} />
      {[
        { p: [0, width / 2 + 5, 0.55], r: Math.PI, w: 100 },
        { p: [0, -width / 2 - 7, 0.55], r: 0, w: 100 },
        { p: [length / 2 + 5, 0, 0.55], r: Math.PI / 2, w: 60 },
        { p: [-length / 2 - 5, 0, 0.55], r: -Math.PI / 2, w: 60 },
      ].map((b) => (
        <group key={b.p.join()} position={b.p as [number, number, number]} rotation={[0, 0, b.r]}>
          <mesh rotation={[Math.PI / 2, 0, 0]}><planeGeometry args={[b.w, 1.1]} /><meshBasicMaterial map={boards} side={DoubleSide} toneMapped={false} /></mesh>
        </group>
      ))}
      {[-14, 14].map((x) => (
        <group key={x} position={[x, -width / 2 - 5, 0]}>
          <mesh position={[0, 0, 0.6]}><boxGeometry args={[10, 1.6, 1.2]} /><meshLambertMaterial color="#202744" /></mesh>
          <mesh position={[0, -0.2, 2]}><boxGeometry args={[10.4, 2, 0.12]} /><meshLambertMaterial color="#cfe2ff" transparent opacity={0.45} /></mesh>
        </group>
      ))}
      {fronts.map((f) => (
        <mesh key={f.id} geometry={f.geometry}>
          <meshBasicMaterial map={f.map} side={DoubleSide} color={night || !f.premium ? "#ffffff" : "#aab4d0"} toneMapped={false} />
        </mesh>
      ))}
      <Roof spec={spec} night={night} full={fullRoof} />
      <Exterior spec={spec} night={night} simple={simple} />
    </>
  );
}
