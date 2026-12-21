import { useMemo } from "react";
import { AdditiveBlending, DoubleSide } from "three";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";
import { outerOffset } from "../stadium/geometry";
import type { StadiumSpec } from "../stadium/layout";
import { around, Copies, seeded, type Copy } from "./instances";
import { facadeGeometry, slabGeometry } from "./terraces";
import { sign } from "./textures";

const LEVELS = [13, 28, 43];
const DEPTH = 10;
const FINS = ["#a50044", "#a50044", "#f4f1ea", "#004d98", "#004d98", "#f4f1ea"];
const CLUB = ["#a50044", "#004d98", "#f4f1ea", "#edbb00", "#a50044", "#004d98"];

/** Outside the bowl: the three open balconies with their fins, the entrances, the plaza, the crowd and the city. */
export function Exterior({ spec, night, simple }: { spec: StadiumSpec; night: boolean; simple: boolean }) {
  const outer = outerOffset(spec);
  const { width } = spec.pitch;
  const wall = useMemo(() => facadeGeometry(spec), [spec]);
  const balconies = useMemo(() => mergeGeometries([...LEVELS.map((z) => slabGeometry(spec, z, DEPTH)), slabGeometry(spec, 58, DEPTH - 3)])!, [spec]);

  const fins = useMemo(() => {
    const out: Copy[] = [];
    const n = simple ? 240 : 460;
    LEVELS.forEach((z, level) => {
      around(spec, outer + 2.5 + DEPTH - 1, n).forEach((v, i) => {
        out.push({ p: [v.x, v.y, z + 6.8], s: [0.55, 1.6, 11.4], r: v.angle, c: FINS[(Math.floor(i / 9) + level * 2) % FINS.length]! });
      });
    });
    return out;
  }, [spec, outer, simple]);

  const columns = useMemo<Copy[]>(
    () => around(spec, outer + 9, 56).map((v) => ({ p: [v.x, v.y, 6.5], s: [1.8, 1.8, 13], r: v.angle })),
    [spec, outer],
  );

  const gates = useMemo(() => around(spec, outer + 15, 8).map((v, i) => ({ ...v, map: sign(`ACCÉS ${i + 1}`, "#a50044", "#ffffff", 512, 128) })), [spec, outer]);
  const name = useMemo(() => sign("SPOTIFY CAMP NOU", "#0c1440", "#ffffff", 1536, 160), []);

  const plaza = useMemo(() => {
    const random = seeded(23);
    const pick = <T,>(list: T[]) => list[Math.floor(random() * list.length)]!;
    // places are drawn from a few loops rather than one loop per person
    const near = Array.from({ length: 12 }, (_, i) => around(spec, outer + 17 + i * 3.4, 300));
    const park = Array.from({ length: 6 }, (_, i) => around(spec, outer + 62 + i * 7, 260));
    const fans: Copy[] = Array.from({ length: simple ? 350 : 1400 }, () => {
      const v = pick(pick(near));
      return { p: [v.x + (random() - 0.5) * 3, v.y + (random() - 0.5) * 3, 0.9], s: [0.45, 0.45, 1.8], c: pick(CLUB) };
    });
    const trees: Copy[] = Array.from({ length: simple ? 80 : 260 }, () => {
      const v = pick(pick(park));
      const k = 1.8 + random() * 2;
      return { p: [v.x, v.y, k * 1.3], s: [k, k, k * 1.3] };
    });
    const flags: Copy[] = around(spec, outer + 22, 36).map((v, i) => ({ p: [v.x, v.y, 7.4], s: [2.6, 0.12, 3.6], r: v.angle, c: CLUB[i % CLUB.length]! }));
    const poles: Copy[] = flags.map((f) => ({ p: [f.p[0], f.p[1], 4.6], s: [0.18, 0.18, 9.2] }));
    const blocks: Copy[] = Array.from({ length: simple ? 100 : 320 }, () => {
      const a = random() * Math.PI * 2;
      const r = 250 + random() * 300;
      const h = 8 + random() * 24;
      return { p: [r * Math.cos(a) * 1.1, r * Math.sin(a), h / 2], s: [10 + random() * 20, 10 + random() * 20, h], r: random() * 0.5, c: pick(["#cbc2b4", "#b9a896", "#d8d2c8", "#a8988a"]) };
    });
    return { fans, trees, flags, poles, blocks };
  }, [spec, outer, simple]);

  const beams = useMemo(() => around(spec, outer + 20, 10), [spec, outer]);

  return (
    <>
      <mesh position={[0, 0, -0.12]}><circleGeometry args={[870, 64]} /><meshLambertMaterial color={night ? "#0b0f22" : "#8f9385"} /></mesh>
      <mesh position={[0, 0, -0.08]} scale={[1.15, 1, 1]}><circleGeometry args={[228, 72]} /><meshLambertMaterial color={night ? "#2a2440" : "#d6d0c4"} emissive={night ? "#140c14" : "#000000"} /></mesh>

      <mesh geometry={wall}><meshLambertMaterial color={night ? "#141b38" : "#3d4763"} emissive={night ? "#5a3a12" : "#000000"} side={DoubleSide} /></mesh>
      <mesh geometry={balconies}><meshLambertMaterial color={night ? "#b9b6c8" : "#f1ede4"} emissive={night ? "#2c1236" : "#000000"} side={DoubleSide} /></mesh>
      {/* at night the fins are lit from inside */}
      <Copies items={fins}>
        <boxGeometry args={[1, 1, 1]} />
        {night ? <meshBasicMaterial key="lit" toneMapped={false} /> : <meshLambertMaterial key="day" />}
      </Copies>
      <Copies items={columns}><boxGeometry args={[1, 1, 1]} /><meshLambertMaterial color={night ? "#8a8fa8" : "#d9d4ca"} /></Copies>

      <mesh position={[0, -(width / 2 + outer + 2.5 + DEPTH + 0.8), 35.5]} rotation={[Math.PI / 2, 0, 0]}>
        <planeGeometry args={[76, 7.9]} />
        <meshBasicMaterial map={name} toneMapped={false} />
      </mesh>

      {gates.map((g, i) => (
        <group key={i} position={[g.x, g.y, 0]} rotation={[0, 0, g.angle]}>
          <mesh position={[0, 1, 8]}><boxGeometry args={[16, 7, 0.8]} /><meshLambertMaterial color="#f1ede4" /></mesh>
          {[-7, 7].map((x) => <mesh key={x} position={[x, -1.5, 4]}><boxGeometry args={[1, 1, 8]} /><meshLambertMaterial color="#c9c4ba" /></mesh>)}
          {[-3.5, 0, 3.5].map((x) => <mesh key={x} position={[x, 2, 2.6]}><boxGeometry args={[2.6, 0.5, 5.2]} /><meshBasicMaterial color={night ? "#ffcf75" : "#1a2140"} toneMapped={false} /></mesh>)}
          <mesh position={[0, -2.6, 9.9]} rotation={[Math.PI / 2, 0, 0]}><planeGeometry args={[12, 3]} /><meshBasicMaterial map={g.map} toneMapped={false} /></mesh>
        </group>
      ))}

      <Copies items={plaza.fans}><boxGeometry args={[1, 1, 1]} /><meshLambertMaterial /></Copies>
      <Copies items={plaza.poles}><boxGeometry args={[1, 1, 1]} /><meshLambertMaterial color="#aab0c0" /></Copies>
      <Copies items={plaza.flags}><boxGeometry args={[1, 1, 1]} /><meshLambertMaterial /></Copies>
      <Copies items={plaza.trees}><icosahedronGeometry args={[1, 0]} /><meshLambertMaterial color={night ? "#163626" : "#4a7a3e"} /></Copies>
      <Copies items={plaza.blocks}><boxGeometry args={[1, 1, 1]} /><meshLambertMaterial color={night ? "#3a3c58" : "#ffffff"} emissive={night ? "#3a2606" : "#000000"} /></Copies>

      {night && beams.map((b, i) => (
        <mesh key={i} position={[b.x, b.y, 46]} rotation={[-Math.PI / 2, 0, 0]}>
          <coneGeometry args={[11, 92, 20, 1, true]} />
          <meshBasicMaterial color={i % 2 ? "#6f8cff" : "#ff7aa8"} transparent opacity={0.05} blending={AdditiveBlending} depthWrite={false} side={DoubleSide} />
        </mesh>
      ))}
    </>
  );
}
