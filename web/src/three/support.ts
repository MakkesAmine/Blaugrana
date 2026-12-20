/** True when the browser can draw WebGL. If not, the seat list is the only way to choose, and it is complete. */
export function webglAvailable(): boolean {
  try {
    const canvas = document.createElement("canvas");
    return !!(canvas.getContext("webgl2") || canvas.getContext("webgl"));
  } catch {
    return false;
  }
}

/** A phone or tablet (touch first) gets the lighter drawing: simple seats, no anti-aliasing, lower resolution. */
export function lightMode(): boolean {
  return window.matchMedia("(pointer: coarse)").matches || new URLSearchParams(window.location.search).has("lite");
}
