import { useThree } from "@react-three/fiber";
import { useEffect, useMemo } from "react";
import { Color, DoubleSide } from "three";
import { outerOffset } from "../stadium/geometry";
import { defaultSpec, type Seat } from "../stadium/layout";
import { SeatInstances } from "./SeatInstances";
import { facadeGeometry, roofGeometry, terraceGeometry } from "./terraces";
import { pitchTexture } from "./pitchTexture";

interface Props {
  seats: Seat[];
  states: Uint8Array;
  version: number;
  selected: number[];
  held: number[];
  night: boolean;
  simple: boolean;
  reducedMotion: boolean;
  hovered: Seat | null;
}

function Floodlight({ x, y, night }: { x: number; y: number; night: boolean }) {
  return (
    <group position={[x, y, 0]}>
      <mesh position={[0, 0, 28]} rotation={[Math.PI / 2, 0, 0]}><cylinderGeometry args={[0.6, 1, 56, 8]} /><meshLambertMaterial color="#9aa3b8" /></mesh>
      <mesh position={[0, 0, 57]}><boxGeometry args={[7, 1.5, 4]} /><meshBasicMaterial color={night ? "#fff6d6" : "#8d95ab"} /></mesh>
      {night && <pointLight position={[0, 0, 55]} intensity={1.1e5} decay={2} color="#fff1cf" />}
    </group>
  );
}

/** The whole stadium, built from the same parameters as the seat list and the server. */
export function StadiumScene({ seats, states, version, selected, held, night, simple, reducedMotion, hovered }: Props) {
  const { scene, invalidate } = useThree();
  const spec = defaultSpec;
  const { length, width } = spec.pitch;
  const terraces = useMemo(() => spec.tiers.map((t) => terraceGeometry(t, length, width)), [spec, length, width]);
  const facade = useMemo(() => facadeGeometry(spec), [spec]);
  const roof = useMemo(() => roofGeometry(spec), [spec]);
  const grass = useMemo(() => pitchTexture(length, width), [length, width]);
  const reach = outerOffset(spec) + 25;

  useEffect(() => {
    scene.background = new Color(night ? "#060a18" : "#8fb8e8");
    invalidate();
  }, [night, scene, invalidate]);

  return (
    <>
      <hemisphereLight args={[night ? "#31407a" : "#dbe9ff", night ? "#0a0d1c" : "#8b93a8", night ? 0.9 : 1.7]} />
      <directionalLight position={[90, 60, 140]} intensity={night ? 0.15 : 2.1} />
      <fog attach="fog" args={[night ? "#060a18" : "#8fb8e8", 380, 760]} />

      {/* ground */}
      <mesh position={[0, 0, -0.05]}><planeGeometry args={[1200, 1200]} /><meshLambertMaterial color={night ? "#10142a" : "#7d8794"} /></mesh>
      {/* grass border and pitch */}
      <mesh position={[0, 0, 0]}><planeGeometry args={[length + 12, width + 12]} /><meshLambertMaterial color={night ? "#1b4f27" : "#2c7a33"} /></mesh>
      <mesh position={[0, 0, 0.03]}><planeGeometry args={[length, width]} /><meshLambertMaterial map={grass} color={night ? "#e6ffe9" : "#ffffff"} /></mesh>
      {[-1, 1].map((s) => (
        <group key={s} position={[s * (length / 2), 0, 0]}>
          <mesh position={[0, 0, 2.2]}><boxGeometry args={[0.15, 7.32, 0.15]} /><meshBasicMaterial color="#f4f4f4" /></mesh>
        </group>
      ))}

      {/* terraces, wall and canopy */}
      {terraces.map((g, i) => (
        <mesh key={i} geometry={g}><meshLambertMaterial color={i % 2 ? "#8e94a6" : "#9aa0b1"} side={DoubleSide} /></mesh>
      ))}
      <mesh geometry={facade}><meshLambertMaterial color={night ? "#232a48" : "#b9bfcc"} side={DoubleSide} /></mesh>
      <mesh geometry={roof} renderOrder={2}>
        <meshLambertMaterial color={night ? "#1a2040" : "#d8dde8"} transparent opacity={0.28} side={DoubleSide} depthWrite={false} />
      </mesh>

      <SeatInstances seats={seats} states={states} version={version} selected={selected} held={held} simple={simple} reducedMotion={reducedMotion} />

      {hovered && (
        <mesh position={[hovered.x, hovered.y, hovered.z + 0.5]} rotation={[0, 0, Math.atan2(-hovered.nx, hovered.ny)]}>
          <boxGeometry args={[0.9, 0.9, 1.2]} />
          <meshBasicMaterial color="#ffffff" wireframe />
        </mesh>
      )}

      {[[-1, -1], [-1, 1], [1, -1], [1, 1]].map(([sx, sy]) => (
        <Floodlight key={`${sx}${sy}`} x={sx! * (length / 2 + reach * 0.62)} y={sy! * (width / 2 + reach * 0.62)} night={night} />
      ))}
    </>
  );
}
