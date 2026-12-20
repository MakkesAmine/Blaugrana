import { useFrame, useThree } from "@react-three/fiber";
import { useEffect, useLayoutEffect, useMemo, useRef } from "react";
import { InstancedMesh, MeshLambertMaterial, Object3D } from "three";
import type { Seat } from "../stadium/layout";
import { FREE } from "../seats/seatState";
import { seatColor, MINE, SELECTED } from "./colors";
import { detailedSeat, farSeat } from "./seatGeometry";

interface Props {
  seats: Seat[];
  states: Uint8Array;
  version: number;
  selected: number[];
  held: number[];
  /** the camera is closer than this to its target: draw the detailed seat */
  detailBelow?: number;
  simple?: boolean;
  reducedMotion?: boolean;
}

const dummy = new Object3D();

/**
 * All the seats in one draw call. Colours are updated only for the seats that changed; a seat that changes
 * state pulses briefly. When the camera is far, a two-triangle seat replaces the two-box one.
 */
export function SeatInstances({ seats, states, version, selected, held, detailBelow = 110, simple = false, reducedMotion = false }: Props) {
  const invalidate = useThree((s) => s.invalidate);
  const ref = useRef<InstancedMesh>(null);
  const detailed = useMemo(detailedSeat, []);
  const far = useMemo(farSeat, []);
  const material = useMemo(() => new MeshLambertMaterial({ side: 2 }), []);
  const shown = useRef(new Uint8Array(seats.length + 1).fill(255)); // what is drawn now, per seat id
  const pulses = useRef(new Map<number, number>());

  useLayoutEffect(() => {
    const mesh = ref.current!;
    seats.forEach((s, i) => {
      dummy.position.set(s.x, s.y, s.z);
      dummy.rotation.set(0, 0, Math.atan2(-s.nx, s.ny));
      dummy.scale.setScalar(1);
      dummy.updateMatrix();
      mesh.setMatrixAt(i, dummy.matrix);
      mesh.setColorAt(i, seatColor(FREE, s.accessible));
    });
    mesh.instanceMatrix.needsUpdate = true;
    mesh.frustumCulled = false;
    invalidate();
  }, [seats, invalidate]);

  // colours: only seats whose drawn code changed
  useEffect(() => {
    const mesh = ref.current!;
    const mine = new Set(held);
    const picked = new Set(selected);
    const now = performance.now();
    for (let i = 0; i < seats.length; i++) {
      const id = i + 1;
      const code = picked.has(id) ? SELECTED : mine.has(id) ? MINE : (states[id] ?? 0);
      if (shown.current[id] === code) continue;
      const wasKnown = shown.current[id] !== 255;
      shown.current[id] = code;
      mesh.setColorAt(i, seatColor(code, seats[i]!.accessible));
      if (wasKnown && !reducedMotion && !picked.has(id) && !mine.has(id) && pulses.current.size < 200) pulses.current.set(id, now);
    }
    if (mesh.instanceColor) mesh.instanceColor.needsUpdate = true;
    invalidate();
  }, [seats, states, version, selected, held, invalidate, reducedMotion]);

  useFrame(({ camera, controls }) => {
    const mesh = ref.current;
    if (!mesh) return;
    const target = (controls as { target?: { distanceTo: (v: unknown) => number } } | null)?.target;
    const dist = target ? target.distanceTo(camera.position) : 200;
    const wanted = simple || dist > detailBelow ? far : detailed;
    if (mesh.geometry !== wanted) {
      mesh.geometry = wanted;
      invalidate();
    }
    if (pulses.current.size) {
      const now = performance.now();
      for (const [id, start] of pulses.current) {
        const t = (now - start) / 550;
        const s = seats[id - 1]!;
        dummy.position.set(s.x, s.y, s.z);
        dummy.rotation.set(0, 0, Math.atan2(-s.nx, s.ny));
        dummy.scale.setScalar(t >= 1 ? 1 : 1 + 1.4 * Math.sin(Math.PI * t));
        dummy.updateMatrix();
        mesh.setMatrixAt(id - 1, dummy.matrix);
        if (t >= 1) pulses.current.delete(id);
      }
      mesh.instanceMatrix.needsUpdate = true;
      invalidate();
    }
  });

  return <instancedMesh ref={ref} args={[detailed, material, seats.length]} />;
}
