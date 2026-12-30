import { build, defineConfig } from "vite";
import { spawn } from "node:child_process";
import { createInterface } from "node:readline";

// Windows can keep a virtual LAN up when the laptop's internet is down.
// Query Network List Manager locally. No chat data or external requests.
function laptopConnectivity(server) {
  if (process.platform !== "win32") return;
  let child, pending;
  function check() {
    if (pending) return pending;
    if (!child) {
      const script = `
        $ErrorActionPreference = 'Stop'
        $nlm = [Activator]::CreateInstance([type]::GetTypeFromCLSID([guid]'DCB00C01-570F-4A9B-8D69-199FDBA5723B'))
        while ($null -ne [Console]::ReadLine()) {
          [Console]::WriteLine([int]$nlm.IsConnectedToInternet)
        }
      `;
      const proc = spawn(
        "powershell.exe",
        ["-NoProfile", "-NonInteractive", "-Command", script],
        {
          windowsHide: true,
          stdio: ["pipe", "pipe", "ignore"],
        },
      );
      child = proc;
      proc.stdin.on("error", () => proc.kill());
      proc.on("error", () => {
        if (child === proc) child = undefined;
      });
      proc.on("exit", () => {
        if (child === proc) child = undefined;
      });
      proc.lines = createInterface({ input: proc.stdout });
    }
    const proc = child;
    pending = new Promise((resolve) => {
      const timeout = setTimeout(() => {
        proc.kill();
        resolve(false);
      }, 2500);
      proc.lines.once("line", (value) => {
        clearTimeout(timeout);
        resolve(value === "1");
      });
      proc.stdin.write("check\n");
    }).finally(() => {
      pending = undefined;
    });
    return pending;
  }
  server.httpServer?.once("close", () => child?.kill());
  server.middlewares.use("/__circle/connectivity", async (_req, res) => {
    res.setHeader("Cache-Control", "no-store");
    res.setHeader("Content-Type", "application/json");
    res.end(JSON.stringify({ online: await check() }));
  });
}

// Emit one self-contained worker at the origin root in both dev and production.
export async function bundleWorker(mode = 'production') {
  const result = await build({
    configFile: false,
    mode,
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

let workerMode;
export default defineConfig({
  plugins: [
    {
      name: "circle-backend-origin",
      configResolved(config) {
        const web = config.env.VITE_PUBLIC_ORIGIN?.trim().replace(/\/$/, "");
        if (web && (!web.startsWith("https://") || new URL(web).origin !== web))
          throw Error("VITE_PUBLIC_ORIGIN must be an HTTPS origin without a path.");
        const value = config.env.VITE_BACKEND_ORIGIN?.trim().replace(/\/$/, "");
        if (value && (!value.startsWith("https://") || new URL(value).origin !== value)) {
          throw Error("VITE_BACKEND_ORIGIN must be a public HTTPS origin without a path.");
        }
      },
    },
    {
      name: "circle-background-delivery",
      configResolved(config) {
        workerMode = config.mode;
      },
      configureServer(server) {
        laptopConnectivity(server);
        let cached;
        server.watcher.on("change", (path) => {
          if (path.endsWith(".ts")) cached = undefined;
        });
        server.middlewares.use("/outbox-worker.js", async (_req, res, next) => {
          try {
            cached ??= bundleWorker(workerMode);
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
          source: await bundleWorker(workerMode),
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
  build: { rollupOptions: { input: ["index.html", "admin.html", "install.html"] } },
});
