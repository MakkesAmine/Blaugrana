import { BoxGeometry, BufferGeometry, PlaneGeometry } from "three";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";

/** A seat: cushion and backrest. Its front faces +y; the stadium rotates it to face the pitch. */
export function detailedSeat(): BufferGeometry {
  const cushion = new BoxGeometry(0.46, 0.42, 0.14).translate(0, 0, 0.33);
  const back = new BoxGeometry(0.46, 0.08, 0.42).translate(0, -0.2, 0.55);
  const merged = mergeGeometries([cushion, back].map((g) => g.toNonIndexed()))!;
  merged.computeVertexNormals();
  return merged;
}

/** Seen from far away a seat is one small square: 2 triangles instead of 24. */
export function farSeat(): BufferGeometry {
  return new PlaneGeometry(0.46, 0.5).translate(0, 0, 0.45);
}
