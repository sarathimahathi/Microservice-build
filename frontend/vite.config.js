import { defineConfig } from "vite";
export default defineConfig({
  server: {
    host: "127.0.0.1",
    watch: { ignored: ["**/test-results/**", "**/playwright-report/**"] },
    port: 5173,
    strictPort: true,
  },
});
