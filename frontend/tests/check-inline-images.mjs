import { fileURLToPath } from "node:url";
import { chromium, expect } from "@playwright/test";
import { signup } from "./encrypted-user.js";
// Opt-in deployment check. Creates two new accounts and a group.
// Run from frontend with node tests/check-inline-images.mjs https://your-host
const baseURL = new URL(process.argv[2]).origin;
if (!baseURL.startsWith("https://"))
  throw Error("Expected an HTTPS deployment");
const browser = await chromium.launch({ channel: "chrome" });
try {
  async function user() {
    const page = await browser.newPage({
      baseURL,
      extraHTTPHeaders: { "ngrok-skip-browser-warning": "true" },
    });
    page.on("response", (r) => {
      if (r.url().includes("/api/chat/") && r.status() >= 400)
        console.log(
          "chat HTTP",
          r.status(),
          r.url().includes("/author/") ? "author" : "other",
        );
    });
    return { page, ...(await signup(page)) };
  }
  const a = await user(),
    b = await user(),
    name = "Photo check " + Date.now();
  const group = await (
    await a.page.request.post("/api/groups", {
      headers: a.headers,
      data: { name },
    })
  ).json();
  await b.page.request.post("/api/groups/join/" + group.invite, {
    headers: b.headers,
    data: {},
  });
  const open = (p) => p.locator("aside .row").filter({ hasText: name }).click();
  await Promise.all([open(a.page), open(b.page)]);

  await a.page.getByLabel("Attach", { exact: true }).click();
  await a.page.getByText("Photos & videos", { exact: true }).click();
  await a.page
    .locator("input[type=file]")
    .setInputFiles(
      fileURLToPath(new URL("../public/circle-512.png", import.meta.url)),
    );
  await a.page.getByLabel("Message", { exact: true }).fill("Photo caption");
  await a.page.getByLabel("Send message").click();
  async function check(p, label) {
    const img = p.locator(".chatMedia img").last();
    await expect(img).toBeVisible({ timeout: 40000 });
    await expect(
      p.locator(".bubble").filter({ hasText: "Photo caption" }).last(),
    ).toBeVisible();
    const dims = await img.evaluate((el) => {
      const rect = el.getBoundingClientRect(),
        thread = el.closest(".thread").getBoundingClientRect();
      const bubble = el.closest(".bubble").getBoundingClientRect();
      if (bubble.width - rect.width > 14)
        throw Error("Photo bubble has excess horizontal space");
      return [
        el.naturalWidth,
        rect.width,
        rect.left >= thread.left && rect.right <= thread.right,
        rect.bottom <= thread.bottom + 1,
      ];
    });
    console.log(label, dims);
    expect(dims[0]).toBe(512);
    expect(dims[1]).toBeGreaterThan(100);
    expect(dims.slice(2)).toEqual([true, true]);
    await expect(p.locator(".photoDownload")).toBeVisible();
  }
  await Promise.all([check(a.page, "Sender"), check(b.page, "Recipient")]);
  await b.page.setViewportSize({ width: 390, height: 810 });
  await check(b.page, "Mobile");
  await b.page.reload();
  await open(b.page);
  await check(b.page, "Reload");
  await a.page.locator(".chatMedia img").click({ button: "right" });
  await a.page.getByRole("button", { name: "Delete for everyone" }).click();
  await expect(b.page.locator(".chatMedia img")).toHaveCount(0, {
    timeout: 15000,
  });
  console.log("Deleted preview removed");
} finally {
  await browser.close();
}
