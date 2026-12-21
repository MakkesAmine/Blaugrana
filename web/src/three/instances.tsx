import { useLayoutEffect, useRef, type ReactNode } from "react";
import { Color, InstancedMesh, Object3D } from "three";
import { loopLength } from "../stadium/geometry";
import { pointAt, type StadiumSpec } from "../stadium/layout";

export interface Copy {
  p: [number, number, number];
  s: [number, number, number];
  r?: number;
  c?: string;
}

const dummy = new Object3D();
const color = new Color();

/** Many copies of one shape in one draw call, each with its own colour if it has one. */
export function Copies({ items, children }: { items: Copy[]; children: ReactNode }) {
  const ref = useRef<InstancedMesh>(null);
  useLayoutEffect(() => {
    const mesh = ref.current!;
    items.forEach((it, i) => {
      dummy.position.set(...it.p);
      dummy.scale.set(...it.s);
      dummy.rotation.set(0, 0, it.r ?? 0);
      dummy.updateMatrix();
      mesh.setMatrixAt(i, dummy.matrix);
      if (it.c) mesh.setColorAt(i, color.set(it.c));
    });
    mesh.instanceMatrix.needsUpdate = true;
    if (mesh.instanceColor) mesh.instanceColor.needsUpdate = true;
  }, [items]);
  return <instancedMesh key={items.length} ref={ref} args={[undefined, undefined, items.length]} frustumCulled={false}>{children}</instancedMesh>;
}

/** n points evenly spread on the loop at offset d, with the angle that faces the pitch. */
export function around(spec: StadiumSpec, d: number, n: number) {
  const { length, width } = spec.pitch;
  return Array.from({ length: n }, (_, i) => {
    const [x, y, nx, ny] = pointAt(((i + 0.5) / n) * loopLength(d, length, width), d, length, width);
    return { x, y, angle: Math.atan2(-nx, ny) };
  });
}

/** Seeded generator: the decoration is the same at every visit. */
export function seeded(seed: number): () => number {
  return () => (seed = (seed * 16807) % 2147483647) / 2147483647;
}
