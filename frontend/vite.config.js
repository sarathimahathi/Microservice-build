import { defineConfig } from "vite";
export default defineConfig({
  optimizeDeps: {
    exclude: ["@virustotal/yara-x"],
    include: ["maplibre-gl"],
  },
  server: {
    host: "127.0.0.1",
    watch: { ignored: ["**/test-results/**", "**/playwright-report/**"] },
    port: 5173,
    strictPort: true,
    proxy: {
      "/ws": { target: "http://127.0.0.1:9080", ws: true },
      "/api": { target: "http://127.0.0.1:9080" },
    },
  },
  build: { rollupOptions: { input: ["index.html", "admin.html"] } },
});
