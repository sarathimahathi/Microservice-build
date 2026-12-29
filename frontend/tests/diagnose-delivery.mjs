import { chromium, expect } from "@playwright/test";
import { signup } from "./encrypted-user.js";
// Opt-in deployment check. Creates two new accounts and a group.
// Run from frontend with node tests/diagnose-delivery.mjs https://your-host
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
    name = "Delivery " + Date.now();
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
  if (process.argv.includes("--empty-device")) {
    // Simulate a second browser that ran out of one-time keys and went offline.
    const extra = await b.page.request.post(
      "/api/chat/devices/" + crypto.randomUUID(),
      {
        headers: b.headers,
        data: [],
      },
    );
    expect(extra.ok()).toBe(true);
    const waiting = a.page.waitForResponse(
      (r) => r.url().endsWith("/claim") && r.status() === 428,
    );
    await a.page
      .getByLabel("Message", { exact: true })
      .fill("Queued during device refill");
    await a.page.getByLabel("Send message").click();
    await waiting;
    console.log(
      "Reproduced blocked delivery. Waiting for inactive device timeout.",
    );
    await expect(
      b.page
        .locator(".bubble")
        .filter({ hasText: "Queued during device refill" }),
    ).toBeVisible({ timeout: 240000 });
    await expect(a.page.locator(".pendingMessage")).toHaveCount(0);
    console.log("Queued message delivered automatically");
  }
  async function send(from, to, text) {
    await from.page.getByLabel("Message", { exact: true }).fill(text);
    await from.page.getByLabel("Send message").click();
    await expect(to.page.locator(".bubble").filter({ hasText: text }).first())
      .toBeVisible({ timeout: 16000 })
      .then(
        () => console.log(text, "OK"),
        async () => {
          process.exitCode = 1;
          console.log(
            text,
            "failed, unavailable count",
            await to.page
              .locator(".bubble")
              .filter({ hasText: "Message key unavailable" })
              .count(),
          );
        },
      );
  }
  await send(a, b, "First normal");
  await send(b, a, "Return normal");
  await a.page.evaluate(() => {
    const Actual = Date;
    window.Date = class extends Actual {
      constructor(...args) {
        if (args.length) super(...args);
        else super(Actual.now() + 20000);
      }
      static now() {
        return Actual.now() + 20000;
      }
    };
  });
  await send(a, b, "Clock difference");
  await send(b, a, "Clock return");
  await b.page.reload();
  await open(b.page);
  await b.page.locator(".bubble").first().waitFor();
  await expect(
    b.page.locator(".bubble").filter({ hasText: "Clock difference" }),
  ).toBeVisible({ timeout: 15000 });
  await expect(
    b.page.locator(".bubble").filter({ hasText: "Message key unavailable" }),
  ).toHaveCount(0);
  console.log("History verified");
  await a.page.getByTitle("Group info").click();
  await a.page.getByText("Message privately", { exact: true }).click();
  await a.page.getByRole("log", { name: "Private messages" }).waitFor();
  await b.page
    .locator("aside .row")
    .filter({ hasNotText: name })
    .first()
    .click();
  await b.page.getByRole("log", { name: "Private messages" }).waitFor();
  await send(a, b, "Private outbound");
  await send(b, a, "Private reply");
} catch (e) {
  console.log(e.message.split("\n")[0].slice(0, 100));
  process.exitCode = 1;
} finally {
  await browser.close();
}
