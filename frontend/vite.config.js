import { defineConfig } from "vite";
export default defineConfig({
  optimizeDeps: {
    include: ["@livekit/components-react", "livekit-client", "maplibre-gl"],
  },
  server: {
    host: "127.0.0.1",
    watch: { ignored: ["**/test-results/**", "**/playwright-report/**"] },
    port: 5173,
    strictPort: true,
    proxy: { "/api": { target: "http://127.0.0.1:9080", ws: true } },
  },
  build: { rollupOptions: { input: ["index.html", "admin.html"] } },
});
