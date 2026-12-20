import { Canvas, useThree } from "@react-three/fiber";
import { useEffect, useMemo, useRef, useState } from "react";
import { Raycaster, Vector2 } from "three";
import { money } from "../format";
import { defaultSpec, type Seat } from "../stadium/layout";
import { SeatPicker3D } from "../stadium/picking";
import { SIDE_LABEL, TIER_LABEL, seatIndex } from "../stadium";
import { CameraRig, OVERVIEW, type View } from "./CameraRig";
import { lightMode } from "./support";
import { StadiumScene } from "./StadiumScene";
import { registerStudy } from "./study";

interface Props {
  states: Uint8Array;
  version: number;
  selected: number[];
  held: number[];
  prices: Map<string, number>;
  onToggle: (id: number) => void;
  onSwitchToList: () => void;
}

/** With ?study in the address, offers  await __study()  in the console to measure picking and drawing speed. */
function StudyHook({ picker, seats }: { picker: SeatPicker3D; seats: Seat[] }) {
  const { gl, scene, camera } = useThree();
  useEffect(() => {
    if (new URLSearchParams(window.location.search).has("study")) registerStudy(gl, scene, camera as never, picker, seats);
  }, [gl, scene, camera, picker, seats]);
  return null;
}

/** Turns the mouse position into a ray and asks the arithmetic picker which seat is under it. */
function PointerLayer({ picker, onHover, onClick }: { picker: SeatPicker3D; onHover: (id: number) => void; onClick: (id: number) => void }) {
  const { gl, camera } = useThree();
  const ray = useMemo(() => new Raycaster(), []);
  useEffect(() => {
    const el = gl.domElement;
    const ndc = new Vector2();
    let down: { x: number; y: number } | null = null;
    let queued = 0;
    const seatAt = (e: PointerEvent) => {
      const r = el.getBoundingClientRect();
      ndc.set(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1);
      ray.setFromCamera(ndc, camera);
      const o = ray.ray.origin;
      const d = ray.ray.direction;
      // the scene is drawn with z up turned into y up: world (X, Y, Z) is stadium (x, z, -y)
      return picker.pick([o.x, -o.z, o.y], [d.x, -d.z, d.y]);
    };
    const move = (e: PointerEvent) => {
      if (queued || e.buttons) return; // while dragging to rotate, do not search
      queued = requestAnimationFrame(() => {
        queued = 0;
        onHover(seatAt(e));
      });
    };
    const downFn = (e: PointerEvent) => { down = { x: e.clientX, y: e.clientY }; };
    const up = (e: PointerEvent) => {
      if (down && Math.hypot(e.clientX - down.x, e.clientY - down.y) < 6) {
        const id = seatAt(e);
        if (id) onClick(id);
      }
      down = null;
    };
    const leave = () => onHover(0);
    el.addEventListener("pointermove", move);
    el.addEventListener("pointerdown", downFn);
    el.addEventListener("pointerup", up);
    el.addEventListener("pointerleave", leave);
    return () => {
      el.removeEventListener("pointermove", move);
      el.removeEventListener("pointerdown", downFn);
      el.removeEventListener("pointerup", up);
      el.removeEventListener("pointerleave", leave);
      if (queued) cancelAnimationFrame(queued);
    };
  }, [gl, camera, ray, picker, onHover, onClick]);
  return null;
}

export default function StadiumView({ states, version, selected, held, prices, onToggle, onSwitchToList }: Props) {
  const index = useMemo(seatIndex, []);
  const picker = useMemo(() => new SeatPicker3D(defaultSpec, index.seats), [index]);
  const light = useMemo(lightMode, []);
  const reducedMotion = useMemo(() => window.matchMedia("(prefers-reduced-motion: reduce)").matches, []);
  const [night, setNight] = useState(false);
  const [hovered, setHovered] = useState<Seat | null>(null);
  const [fromSeat, setFromSeat] = useState<number | null>(null);
  const [instant, setInstant] = useState(true);
  const pointer = useRef({ x: 0, y: 0 });
  const [, tick] = useState(0);

  const lastChosen = selected.at(-1) ?? held.at(-1) ?? null;
  const view: View = useMemo(() => {
    const s = fromSeat ? index.byId(fromSeat) : null;
    if (!s) {
      // a narrow screen sees less to the sides: stand further back so the whole stadium fits
      const k = window.innerWidth < 700 ? 1.9 : 1;
      return k === 1 ? OVERVIEW : { ...OVERVIEW, position: [0, OVERVIEW.position[1] * k, OVERVIEW.position[2] * k] };
    }
    const pos: [number, number, number] = [s.x, s.z + 1.25, -s.y]; // stadium (x, y, z) -> scene (x, z, -y)
    const to = [0 - pos[0], 0.5 - pos[1], 0 - pos[2]] as const;
    const n = Math.hypot(...to);
    const near: [number, number, number] = [pos[0] + (to[0] / n) * 0.02, pos[1] + (to[1] / n) * 0.02, pos[2] + (to[2] / n) * 0.02];
    return { position: pos, target: near, fov: 68, fixed: true };
  }, [fromSeat, index]);

  useEffect(() => {
    const t = setTimeout(() => setInstant(false), 200); // the very first view is placed at once, the next ones fly
    return () => clearTimeout(t);
  }, []);
  useEffect(() => {
    const esc = (e: KeyboardEvent) => e.key === "Escape" && setFromSeat(null);
    window.addEventListener("keydown", esc);
    return () => window.removeEventListener("keydown", esc);
  }, []);

  const onHover = useMemo(() => (id: number) => setHovered(id ? (index.byId(id) ?? null) : null), [index]);
  const label = hovered
    ? `${TIER_LABEL[hovered.tier]}, ${SIDE_LABEL[hovered.side]} ${hovered.sector}, row ${hovered.row}, seat ${hovered.number}`
    : "";

  return (
    <section className="stadium3d" aria-labelledby="map-title">
      <h2 id="map-title" className="sr-only">3D stadium map</h2>
      <p className="sr-only">
        A 3D map of the stadium. Drag to rotate, scroll to zoom, click a seat to choose it. For keyboard and screen reader use, switch to the seat list: it
        offers every seat.
      </p>
      <div className="toolbar" role="toolbar" aria-label="3D map controls">
        <button onClick={() => setFromSeat(null)} disabled={!fromSeat}>Overview</button>
        <button onClick={() => lastChosen && setFromSeat(lastChosen)} disabled={!lastChosen} title="Look at the pitch from the seat you chose">
          View from my seat
        </button>
        <button onClick={() => setNight((n) => !n)} aria-pressed={night}>{night ? "Night" : "Day"}</button>
        <button onClick={onSwitchToList}>Seat list</button>
      </div>
      <div className="canvas-wrap" onPointerMove={(e) => { pointer.current = { x: e.nativeEvent.offsetX, y: e.nativeEvent.offsetY }; if (hovered) tick((n) => n + 1); }}>
        <Canvas
          frameloop="demand"
          dpr={light ? 1 : [1, 1.75]}
          gl={{ antialias: !light, powerPreference: "high-performance" }}
          camera={{ position: view.position, fov: view.fov, near: 0.05, far: 1500 }}
          aria-hidden="true"
        >
          <group rotation={[-Math.PI / 2, 0, 0]}>
            <StadiumScene seats={index.seats} states={states} version={version} selected={selected} held={held} night={night}
              simple={light} reducedMotion={reducedMotion} hovered={hovered} />
          </group>
          <CameraRig view={view} instant={instant} />
          <StudyHook picker={picker} seats={index.seats} />
          <PointerLayer picker={picker} onHover={onHover} onClick={onToggle} />
        </Canvas>
        {hovered && (
          <div className="tip" aria-hidden="true" style={{ left: pointer.current.x + 14, top: pointer.current.y + 14 }}>
            {label} · {money(prices.get(hovered.zone) ?? 0)} · {["available", "held by someone else", "sold", "not on sale"][states[hovered.index + 1] ?? 0]}
          </div>
        )}
        {fromSeat && <p className="seatview-note">Looking from your seat. Drag to look around, press Esc to leave.</p>}
      </div>
    </section>
  );
}
