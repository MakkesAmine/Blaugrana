import { useThree } from "@react-three/fiber";
import { useEffect, useMemo } from "react";
import { Color, DoubleSide } from "three";
import { defaultSpec, type Seat } from "../stadium/layout";
import { SeatInstances } from "./SeatInstances";
import { terraceGeometry } from "./terraces";
import { Crowd } from "./Crowd";
import { Scenery } from "./Scenery";
import type { Palette } from "./colors";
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
  palette: Palette;
  pins: boolean;
  fullRoof: boolean;
  crowd: boolean;
  viewer: Seat | null;
  mosaic?: Map<number, string>;
}

/** The whole stadium, built from the same parameters as the seat list and the server. */
export function StadiumScene({ seats, states, version, selected, held, night, simple, reducedMotion, hovered, palette, pins, fullRoof, crowd, viewer, mosaic }: Props) {
  const { scene, invalidate } = useThree();
  const spec = defaultSpec;
  const { length, width } = spec.pitch;
  const terraces = useMemo(() => spec.tiers.map((t) => terraceGeometry(t, length, width)), [spec, length, width]);
  const grass = useMemo(() => pitchTexture(length, width), [length, width]);

  useEffect(() => {
    scene.background = new Color(night ? "#1b2560" : "#dcebfa");
    invalidate();
  }, [night, scene, invalidate]);

  return (
    <>
      {/* by day a warm low sun and a cool sky; by night the roof lamps light the bowl from above the pitch */}
      <hemisphereLight args={[night ? "#8fa0e0" : "#d6e8ff", night ? "#20264a" : "#9a917f", night ? 1.6 : 1.5]} />
      <directionalLight position={night ? [0, 0, 160] : [120, -90, 130]} intensity={night ? 2.0 : 2.2} color={night ? "#f2f5ff" : "#fff0d4"} />
      <fog attach="fog" args={[night ? "#1b2560" : "#dcebfa", 420, 900]} />

      <Scenery spec={spec} night={night} simple={simple} fullRoof={fullRoof} />
      {crowd && <Crowd seats={seats} viewer={viewer} mosaic={mosaic} />}
      <mesh position={[0, 0, 0.03]}><planeGeometry args={[length, width]} /><meshLambertMaterial map={grass} color="#ffffff" /></mesh>

      {/* stepped concrete, shaded once in its vertex colours */}
      {terraces.map((g, i) => (
        <mesh key={i} geometry={g}><meshLambertMaterial vertexColors color={i % 2 ? "#b4b0a8" : "#c6c2ba"} side={DoubleSide} /></mesh>
      ))}

      <SeatInstances seats={seats} states={states} version={version} selected={selected} held={held} simple={simple} reducedMotion={reducedMotion} palette={palette} mosaic={mosaic} />

      {/* a pin above each of my seats: a single seat is less than a pixel from the overview */}
      {pins && [...selected.map((id) => [id, "#ffffff"] as const), ...held.map((id) => [id, "#2cff9a"] as const)].map(([id, color]) => {
        const s = seats[id - 1];
        return s && (
          <group key={id} position={[s.x, s.y, s.z]}>
            <mesh position={[0, 0, 6]} rotation={[-Math.PI / 2, 0, 0]}><coneGeometry args={[2, 5, 12]} /><meshBasicMaterial color={color} toneMapped={false} /></mesh>
            <mesh position={[0, 0, 9.4]}><sphereGeometry args={[2.2, 12, 8]} /><meshBasicMaterial color={color} toneMapped={false} /></mesh>
          </group>
        );
      })}

      {hovered && (
        <mesh position={[hovered.x, hovered.y, hovered.z + 0.5]} rotation={[0, 0, Math.atan2(-hovered.nx, hovered.ny)]}>
          <boxGeometry args={[0.9, 0.9, 1.2]} />
          <meshBasicMaterial color="#ffffff" wireframe />
        </mesh>
      )}

    </>
  );
}
