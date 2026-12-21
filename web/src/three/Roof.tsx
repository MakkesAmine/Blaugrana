import { useThree } from "@react-three/fiber";
import { useEffect, useMemo } from "react";
import { BackSide, BufferGeometry, Color, DoubleSide, Float32BufferAttribute } from "three";
import { outerOffset } from "../stadium/geometry";
import type { StadiumSpec } from "../stadium/layout";
import { around, Copies } from "./instances";
import { roofGeometry, sweep } from "./terraces";
import { banner, scoreboard } from "./textures";

/** Offset of the edge of the roof's oval opening, and the height of the roof. */
const OPENING = 38;
const INNER_Z = 68;

/** The outer membrane: scalloped panels shading from blue to garnet around the oval. */
function paintPanels(g: BufferGeometry): BufferGeometry {
  const uv = g.getAttribute("uv");
  const pos = g.getAttribute("position");
  const colors = new Float32Array(pos.count * 3);
  const blue = new Color("#16256e");
  const garnet = new Color("#7c1142");
  const c = new Color();
  for (let i = 0; i < pos.count; i++) {
    const f = uv.getX(i);
    c.copy(blue).lerp(garnet, 0.5 + 0.5 * Math.sin(f * Math.PI * 4));
    c.multiplyScalar(Math.floor(f * 72) % 2 ? 1 : 1.35);
    c.toArray(colors, i * 3);
    pos.setZ(i, pos.getZ(i) + 1.6 * Math.abs(Math.sin(f * Math.PI * 72)));
  }
  g.setAttribute("color", new Float32BufferAttribute(colors, 3));
  g.computeVertexNormals();
  return g;
}

/**
 * full: the whole roof with its ring screen (from outside and from a seat).
 * otherwise only the outer rim, so that the seats can be seen and chosen from above.
 */
export function Roof({ spec, night, full }: { spec: StadiumSpec; night: boolean; full: boolean }) {
  const invalidate = useThree((s) => s.invalidate);
  const { length, width } = spec.pitch;
  const outer = outerOffset(spec);

  const shell = useMemo(() => {
    const from = full ? OPENING : outer + 1;
    const span = outer + 11 - from;
    const top: [number, number][] = [
      [from, INNER_Z + 1], [from + span * 0.25, INNER_Z + 4.5], [from + span * 0.6, INNER_Z + 4], [from + span * 0.85, INNER_Z + 0.5], [outer + 11, INNER_Z - 6],
    ];
    return {
      top: paintPanels(sweep(top, length, width, 576)),
      under: sweep(top.map(([d, z]) => [d, z - 1.2] as [number, number]), length, width, 288),
    };
  }, [full, outer, length, width]);

  const trusses = useMemo(() => {
    const a = around(spec, OPENING, 64);
    const b = around(spec, outer + 9, 64);
    const p: number[] = [];
    a.forEach((v, i) => {
      const w = b[i]!;
      const next = a[(i + 1) % a.length]!;
      const z = INNER_Z - 0.6;
      const mid = [(v.x + w.x) / 2, (v.y + w.y) / 2, z - 7] as const;
      p.push(v.x, v.y, z, w.x, w.y, z - 6, v.x, v.y, z, ...mid, ...mid, w.x, w.y, z - 6, v.x, v.y, z - 6, next.x, next.y, z - 6, v.x, v.y, z, v.x, v.y, z - 6);
    });
    const g = new BufferGeometry();
    g.setAttribute("position", new Float32BufferAttribute(p, 3));
    return g;
  }, [spec, outer]);

  const lamps = useMemo(
    () => around(spec, OPENING + 3, 140).map((v) => ({ p: [v.x, v.y, INNER_Z - 2.2] as [number, number, number], s: [1.8, 0.8, 0.7] as [number, number, number], r: v.angle })),
    [spec],
  );
  const ring = useMemo(() => {
    const words = "FORÇA BARÇA!  ★  MÉS QUE UN CLUB  ★  SOM LA GENT BLAUGRANA";
    return {
      geometry: sweep([[OPENING, INNER_Z - 9], [OPENING, INNER_Z - 2.5]], length, width, 320),
      // one texture per face, so that the words read the right way from both sides
      inward: banner(words, "#14246b", "#ffffff", 4),
      outward: banner(words, "#14246b", "#ffffff", 4, false),
    };
  }, [length, width]);
  const screen = useMemo(() => scoreboard(() => invalidate()), [invalidate]);
  const rim = useMemo(() => roofGeometry(spec), [spec]);
  useEffect(() => () => { shell.top.dispose(); shell.under.dispose(); }, [shell]);

  return (
    <>
      <mesh geometry={shell.top}><meshLambertMaterial vertexColors side={DoubleSide} emissive={night ? "#1a0a2c" : "#000000"} /></mesh>
      <mesh geometry={shell.under}><meshLambertMaterial color={night ? "#8e97bd" : "#eef1fa"} emissive={night ? "#20264a" : "#3a3f52"} side={DoubleSide} /></mesh>
      {!full && <mesh geometry={rim} renderOrder={2}><meshLambertMaterial color="#eef2fb" transparent opacity={0.12} side={DoubleSide} depthWrite={false} /></mesh>}
      {full && (
        <>
          <lineSegments geometry={trusses}><lineBasicMaterial color={night ? "#aab4e6" : "#8b93ad"} /></lineSegments>
          <Copies items={lamps}><boxGeometry args={[1, 1, 1]} /><meshBasicMaterial color={night ? "#fffbe8" : "#c5ccde"} toneMapped={false} /></Copies>
          <mesh geometry={ring.geometry}><meshBasicMaterial map={ring.inward} toneMapped={false} /></mesh>
          <mesh geometry={ring.geometry}><meshBasicMaterial map={ring.outward} side={BackSide} toneMapped={false} /></mesh>
          {[-1, 1].map((side) => (
            // the two giant screens, behind the goals, facing the pitch
            <group key={side} position={[side * (length / 2 + OPENING - 1.5), 0, INNER_Z - 17]} rotation={[0, 0, (side * Math.PI) / 2]}>
              <mesh rotation={[Math.PI / 2, 0, 0]}>
                <planeGeometry args={[30, 15]} />
                <meshBasicMaterial map={screen} toneMapped={false} />
              </mesh>
            </group>
          ))}
        </>
      )}
    </>
  );
}
