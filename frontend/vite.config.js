import { build, defineConfig } from "vite";

// Emit one self-contained worker at the origin root in both dev and production.
async function bundleWorker() {
  const result = await build({
    configFile: false,
    publicDir: false,
    logLevel: "error",
    build: {
      write: false,
      lib: {
        entry: "src/outbox-worker.ts",
        formats: ["iife"],
        name: "CircleDelivery",
      },
      rollupOptions: { output: { inlineDynamicImports: true } },
    },
  });
  return (Array.isArray(result) ? result[0] : result).output.find(
    (file) => file.type === "chunk",
  ).code;
}

export default defineConfig({
  plugins: [
    {
      name: "circle-background-delivery",
      configureServer(server) {
        let cached;
        server.watcher.on("change", (path) => {
          if (path.endsWith(".ts")) cached = undefined;
        });
        server.middlewares.use("/outbox-worker.js", async (_req, res, next) => {
          try {
            cached ??= bundleWorker();
            const code = await cached;
            res.setHeader("Content-Type", "application/javascript");
            res.setHeader("Cache-Control", "no-cache");
            res.end(code);
          } catch (e) {
            cached = undefined;
            next(e);
          }
        });
      },
      async generateBundle() {
        this.emitFile({
          type: "asset",
          fileName: "outbox-worker.js",
          source: await bundleWorker(),
        });
      },
    },
  ],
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
