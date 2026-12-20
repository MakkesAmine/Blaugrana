import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

// In development the page and the API share one address: the dev server forwards /api to booking-api,
// so the refresh cookie stays same-site and no CORS setting is needed.
export default defineConfig({
  plugins: [react()],
  server: {
    host: "127.0.0.1",
    port: 5173,
    fs: { allow: [".."] },
    proxy: { "/api": { target: "http://127.0.0.1:8080", changeOrigin: false } },
  },
  test: { environment: "jsdom", globals: false, setupFiles: ["./src/test/setup.ts"] },
});
