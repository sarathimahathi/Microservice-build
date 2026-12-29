import { chromium, expect } from "@playwright/test";
import { signup } from "./encrypted-user.js";
// Opt-in deployment check. Creates two new accounts and a group.
// Run from frontend with node tests/check-delivery-and-rings.mjs https://your-host
const baseURL = new URL(process.argv[2]).origin;
if (!baseURL.startsWith("https://"))
  throw Error("Expected an HTTPS deployment");

const contexts = [];
async function user() {
  const ctx = await chromium.launchPersistentContext("", {
    channel: "chrome",
    baseURL,
    permissions: ["notifications"],
    ignoreDefaultArgs: ["--disable-background-networking"],
  });
  contexts.push(ctx);
  const page = ctx.pages()[0];
  await page.goto("/");
  if (
    await page
      .getByText("Visit Site", { exact: true })
      .waitFor({ timeout: 5000 })
      .then(
        () => true,
        () => false,
      )
  ) {
    await page.getByText("Visit Site", { exact: true }).click();
    await page.getByRole("link", { name: "Create account" }).waitFor();
  }
  page.on("response", (r) => {
    if (r.url().includes("/api/chat/") && r.status() >= 400)
      console.log(
        "chat HTTP",
        r.status(),
        r.url().includes("/author/") ? "author" : "other",
      );
  });

  const account = await signup(page);
  const bell = page.getByTitle("Notifications", { exact: true });
  await bell.click();
  await page.getByRole("button", { name: "Enable notifications" }).click();
  await page
    .getByRole("button", { name: "Turn off notifications" })
    .waitFor({ timeout: 15000 });
  console.log("Permission and enrollment OK");

  page.on("response", (r) => {
    if (r.url().endsWith("/api/webpush"))
      console.log("Web Push API", r.request().method(), r.status());
  });
  await page.getByRole("button", { name: "Enable closed-tab alerts" }).click();
  await page
    .getByRole("button", { name: "Disable closed-tab alerts" })
    .or(page.getByRole("alert"))
    .first()
    .waitFor({ timeout: 130000 });
  if (
    !(await page
      .getByRole("button", { name: "Disable closed-tab alerts" })
      .count())
  ) {
    console.log(
      "Enrollment error",
      await page.getByRole("alert").first().innerText(),
    );
    throw Error("Push not enrolled");
  }
  console.log("Push subscription stored");

  await page.getByLabel("Close", { exact: true }).click();
  return { page, ctx, ...account };
}
async function alerts(user, close = false) {
  const worker = user.ctx
    .serviceWorkers()
    .find((w) => w.url().startsWith(baseURL));
  if (!worker) return [];
  return worker
    .evaluate(async (close) => {
      const notes = await self.registration.getNotifications();
      const bodies = notes.map((n) => n.body);
      if (close) notes.forEach((n) => n.close());
      return bodies;
    }, close)
    .catch(() => []);
}
async function call(from, to, type, state, room) {
  await alerts(to, true);
  const res = await from.ctx.request.post("/api/calls/rooms/" + room, {
    headers: from.headers,
    data: { type },
  });
  expect(res.status()).toBe(200);
  const call = await res.json();
  try {
    await expect
      .poll(() => alerts(to), { timeout: 30000 })
      .toContain(
        type === "VIDEO" ? "Incoming video call" : "Incoming voice call",
      );
    console.log(state, type, "alert OK");
  } finally {
    const end = await from.ctx.request.post("/api/calls/" + call.id + "/end", {
      headers: from.headers,
    });
    console.log("Ended", end.status());
    await new Promise((r) => setTimeout(r, 3000));
  }
}
try {
  const [a, b] = await Promise.all([user(), user()]);
  const name = "Push check " + Date.now();
  const group = await (
    await a.ctx.request.post("/api/groups", {
      headers: a.headers,
      data: { name },
    })
  ).json();
  await b.ctx.request.post("/api/groups/join/" + group.invite, {
    headers: b.headers,
    data: {},
  });
  const open = async (p) => {
    await p.locator("aside .row").filter({ hasText: name }).click();
    await p.getByLabel("Message", { exact: true }).waitFor();
  };
  await Promise.all([open(a.page), open(b.page)]);
  for (const [from, to, text] of [
    [a, b, "First direction"],
    [b, a, "Return direction"],
  ]) {
    const tab = await to.ctx.newPage();
    await alerts(to, true);
    await to.page.close();
    expect(to.ctx.pages().every((p) => p.url() === "about:blank")).toBe(true);
    console.log(text, "all recipient tabs closed");
    await from.page.getByLabel("Message", { exact: true }).fill(text);
    await from.page.getByLabel("Send message").click();
    await expect
      .poll(() => alerts(to), { timeout: 45000 })
      .toContain("You have a new message.");
    console.log(text, "closed chat alert OK");
    for (const type of ["AUDIO", "VIDEO"])
      await call(from, to, type, "Closed", group.id);
    to.page = tab;
    await tab.goto("/");
    await open(tab);
    await expect(tab.locator(".bubble").filter({ hasText: text })).toBeVisible({
      timeout: 30000,
    });
    console.log(text, "message readable on reopen");
    const blank = await to.ctx.newPage();
    await blank.bringToFront();
    await tab.evaluate(() =>
      Object.defineProperty(document, "visibilityState", {
        value: "hidden",
        configurable: true,
      }),
    );
    for (const type of ["AUDIO", "VIDEO"])
      await call(from, to, type, "Background simulation", group.id);
    await tab.evaluate(() => delete document.visibilityState);
    await blank.close();
    await tab.bringToFront();
  }
} catch (e) {
  console.log(
    e.message.split("\n").slice(0, 7).join(" ").slice(0, 220),
    e.stack
      .split("\n")
      .filter((x) => x.includes("check-delivery-and-rings.mjs:"))
      .slice(0, 2),
  );
  process.exitCode = 1;
} finally {
  await Promise.all(
    contexts.map(async (ctx) => {
      try {
        const p = ctx.pages()[0] || (await ctx.newPage());
        await p.goto(baseURL + "/?inbox=1", { timeout: 18000 });
        await p
          .getByRole("button", { name: "Disable closed-tab alerts" })
          .click({ timeout: 18000 });
        await p
          .getByRole("button", { name: "Enable closed-tab alerts" })
          .waitFor({ timeout: 12000 });
      } catch {}
      await ctx.close();
    }),
  );
}
