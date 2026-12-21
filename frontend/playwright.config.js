import { defineConfig } from "@playwright/test";
export default defineConfig({
  testDir: "tests",
  timeout: 90000,
  expect: { timeout: 15000 },
  use: {
    channel: "msedge",
    baseURL: "http://localhost:5173",
  },
});
