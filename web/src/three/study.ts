import { Color, InstancedMesh, LinearSRGBColorSpace, MeshBasicMaterial, NoToneMapping, Object3D, PerspectiveCamera, Raycaster, Scene, Vector2, WebGLRenderTarget, type WebGLRenderer } from "three";
import type { Seat } from "../stadium/layout";
import type { SeatPicker3D } from "../stadium/picking";
import { farSeat } from "./seatGeometry";

/**
 * Measures three ways of finding the seat under the mouse, and the drawing speed, on this very machine and
 * browser. Open the match page with ?study and run  await __study()  in the console.
 *  1. ray against every instance (what three.js does by itself)
 *  2. arithmetic on the terraces (what the shop uses)
 *  3. drawing seat numbers as colours and reading one pixel back (GPU picking)
 */
export function registerStudy(gl: WebGLRenderer, scene: Scene, camera: PerspectiveCamera, picker: SeatPicker3D, seats: Seat[]) {
  (window as unknown as Record<string, unknown>).__seatColor = (id: number) => {
    let found: number[] | null = null;
    scene.traverse((o) => {
      const m = o as InstancedMesh;
      if (m.isInstancedMesh && m.count === seats.length && m.instanceColor) found = Array.from(m.instanceColor.array.slice((id - 1) * 3, id * 3), (v) => +v.toFixed(3));
    });
    return found;
  };
  (window as unknown as Record<string, unknown>).__study = async () => {
    const result: Record<string, unknown> = {};
    const dbg = gl.getContext().getExtension("WEBGL_debug_renderer_info");
    result.gpu = dbg ? gl.getContext().getParameter(dbg.UNMASKED_RENDERER_WEBGL) : "unknown";
    result.seats = seats.length;

    const points = Array.from({ length: 200 }, (_, i) => new Vector2(((i * 37) % 100) / 50 - 1, ((i * 61) % 100) / 70 - 0.8));
    const ray = new Raycaster();
    const time = (n: number, fn: (i: number) => void) => {
      const t0 = performance.now();
      for (let i = 0; i < n; i++) fn(i);
      return (performance.now() - t0) / n;
    };

    // 1. three.js ray against all the instances
    let mesh: InstancedMesh | undefined;
    scene.traverse((o) => { if ((o as InstancedMesh).isInstancedMesh && (o as InstancedMesh).count === seats.length) mesh = o as InstancedMesh; });
    if (mesh) {
      const m = mesh;
      result.naive_ms_per_pick = +time(30, (i) => { ray.setFromCamera(points[i % points.length]!, camera); ray.intersectObject(m); }).toFixed(2);
    }

    // 2. arithmetic
    result.arithmetic_ms_per_pick = +time(2000, (i) => {
      ray.setFromCamera(points[i % points.length]!, camera);
      const o = ray.ray.origin, d = ray.ray.direction;
      picker.pick([o.x, -o.z, o.y], [d.x, -d.z, d.y]);
    }).toFixed(4);

    // 3. GPU picking: every seat drawn in its own colour, one pixel read back
    const pickScene = new Scene();
    const pickMat = new MeshBasicMaterial({ toneMapped: false });
    const pickMesh = new InstancedMesh(farSeat(), pickMat, seats.length);
    const dummy = new Object3D();
    const c = new Color();
    seats.forEach((s, i) => {
      dummy.position.set(s.x, s.y, s.z); dummy.rotation.set(0, 0, Math.atan2(-s.nx, s.ny)); dummy.updateMatrix();
      pickMesh.setMatrixAt(i, dummy.matrix);
      const id = i + 1;
      pickMesh.setColorAt(i, c.setRGB(((id >> 16) & 255) / 255, ((id >> 8) & 255) / 255, (id & 255) / 255, LinearSRGBColorSpace));
    });
    pickMesh.frustumCulled = false;
    const holder = new Object3D();
    holder.rotation.x = -Math.PI / 2;
    holder.add(pickMesh);
    holder.updateMatrixWorld(true);
    pickScene.add(holder);
    const target = new WebGLRenderTarget(1, 1);
    const pixel = new Uint8Array(4);
    const w = gl.domElement.width, h = gl.domElement.height;
    const prevTone = gl.toneMapping, prevSpace = gl.outputColorSpace;
    gl.toneMapping = NoToneMapping;
    gl.outputColorSpace = LinearSRGBColorSpace;
    result.gpu_ms_per_pick = +time(60, (i) => {
      const p = points[i % points.length]!;
      camera.setViewOffset(w, h, ((p.x + 1) / 2) * w, ((1 - p.y) / 2) * h, 1, 1);
      gl.setRenderTarget(target);
      gl.render(pickScene, camera);
      gl.readRenderTargetPixels(target, 0, 0, 1, 1, pixel);
    }).toFixed(2);
    camera.clearViewOffset();
    gl.setRenderTarget(null);
    gl.toneMapping = prevTone;
    gl.outputColorSpace = prevSpace;
    target.dispose();

    // drawing speed. Two measures: frames paced by the browser (limited by the screen refresh and by what the
    // browser allows a page), and frames drawn back to back with the GPU waited for (what the GPU can really do).
    const origin = camera.position.clone();
    const turn = (t: number) => {
      camera.position.set(origin.x * Math.cos(t) - origin.z * Math.sin(t), origin.y, origin.x * Math.sin(t) + origin.z * Math.cos(t));
      camera.lookAt(0, 4, 6);
    };
    const start = performance.now();
    let frames = 0;
    await new Promise<void>((done) => {
      const loop = () => {
        const t = (performance.now() - start) / 1000;
        turn(t);
        gl.render(scene, camera);
        frames++;
        if (t < 2) requestAnimationFrame(loop); else done();
      };
      loop();
    });
    result.paced_frames_per_second = +(frames / 2).toFixed(1);
    const gpu = gl.getContext();
    const t1 = performance.now();
    const n = 60;
    for (let i = 0; i < n; i++) {
      turn(i / 30);
      gl.render(scene, camera);
      gpu.readPixels(0, 0, 1, 1, gpu.RGBA, gpu.UNSIGNED_BYTE, pixel); // reading a pixel makes the browser wait for the GPU
    }
    result.back_to_back_ms_per_frame = +((performance.now() - t1) / n).toFixed(1);
    camera.position.copy(origin);
    result.draw_calls = gl.info.render.calls;
    result.triangles = gl.info.render.triangles;
    result.viewport = `${w}x${h}`;
    return result;
  };
}
