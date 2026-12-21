import { useEffect, useMemo } from "react";
import { BackSide, BufferAttribute, BufferGeometry, Color, Float32BufferAttribute, SphereGeometry } from "three";
import { seeded } from "./instances";

export function Sky({ night }: { night: boolean }) {
  const geometry = useMemo(() => {
    const g = new SphereGeometry(880, 32, 16);
    g.rotateX(Math.PI / 2); // poles on the stadium's vertical axis
    const top = new Color(night ? "#01030c" : "#1f66c0");
    const low = new Color(night ? "#1b2560" : "#d8eafb");
    const pos = g.getAttribute("position") as BufferAttribute;
    const colors = new Float32Array(pos.count * 3);
    const c = new Color();
    for (let i = 0; i < pos.count; i++) c.copy(low).lerp(top, Math.min(1, Math.max(0, pos.getZ(i) / 500))).toArray(colors, i * 3);
    g.setAttribute("color", new Float32BufferAttribute(colors, 3));
    return g;
  }, [night]);
  const stars = useMemo(() => {
    const random = seeded(11);
    const p = new Float32Array(700 * 3);
    for (let i = 0; i < 700; i++) {
      const a = random() * Math.PI * 2;
      const e = 0.12 + random() * 1.4;
      p.set([840 * Math.cos(e) * Math.cos(a), 840 * Math.cos(e) * Math.sin(a), 840 * Math.sin(e)], i * 3);
    }
    const g = new BufferGeometry();
    g.setAttribute("position", new Float32BufferAttribute(p, 3));
    return g;
  }, []);
  useEffect(() => () => geometry.dispose(), [geometry]);
  return (
    <>
      <mesh geometry={geometry}><meshBasicMaterial vertexColors side={BackSide} fog={false} depthWrite={false} toneMapped={false} /></mesh>
      {night && <points geometry={stars}><pointsMaterial color="#cfd8ff" size={1.6} sizeAttenuation={false} fog={false} /></points>}
    </>
  );
}
