import { OrbitControls } from "@react-three/drei";
import { useFrame, useThree } from "@react-three/fiber";
import { useEffect, useRef } from "react";
import { Vector3 } from "three";
import type { OrbitControls as OrbitControlsImpl } from "three-stdlib";

export interface View {
  position: [number, number, number];
  target: [number, number, number];
  fov: number;
  /** true: the user looks from a seat, so rotating around the pitch makes no sense */
  fixed: boolean;
}

export const OVERVIEW: View = { position: [0, 232, 232], target: [0, 0, 14], fov: 42, fixed: false };

/** From the plaza, to see the facade and the entrances. */
export const OUTSIDE: View = { position: [210, 105, 355], target: [0, 26, 0], fov: 40, fixed: false };

const ease = (t: number) => (t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2);

/** Flies the camera to the wanted view, then leaves it to the mouse. Draws only while something moves. */
export function CameraRig({ view, instant }: { view: View; instant: boolean }) {
  const { camera, invalidate } = useThree();
  const controls = useRef<OrbitControlsImpl>(null);
  const flight = useRef<{ t0: number; from: { p: Vector3; t: Vector3; fov: number }; to: View } | null>(null);

  useEffect(() => {
    const c = controls.current;
    if (!c) return;
    flight.current = {
      t0: instant ? -1e9 : performance.now(),
      from: { p: camera.position.clone(), t: c.target.clone(), fov: (camera as { fov: number }).fov },
      to: view,
    };
    invalidate();
  }, [view, instant, camera, invalidate]);

  useFrame(() => {
    const f = flight.current;
    const c = controls.current;
    if (!f || !c) return;
    const k = ease(Math.min(1, (performance.now() - f.t0) / 1100));
    camera.position.lerpVectors(f.from.p, new Vector3(...f.to.position), k);
    c.target.lerpVectors(f.from.t, new Vector3(...f.to.target), k);
    const cam = camera as unknown as { fov: number; updateProjectionMatrix: () => void };
    cam.fov = f.from.fov + (f.to.fov - f.from.fov) * k;
    cam.updateProjectionMatrix();
    c.update();
    if (k >= 1) flight.current = null;
    invalidate();
  });

  return (
    <OrbitControls
      ref={controls}
      makeDefault
      enableDamping={false}
      enablePan={!view.fixed}
      enableZoom={!view.fixed}
      minDistance={view.fixed ? 0.01 : 8}
      maxDistance={620}
      maxPolarAngle={Math.PI * 0.49}
      rotateSpeed={view.fixed ? -0.35 : 0.7}
    />
  );
}
