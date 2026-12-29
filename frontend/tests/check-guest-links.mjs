// Opt-in test creates three accounts, a group and a live call.
// node tests/check-guest-links.mjs https://your-host chrome Voice
import { chromium, expect } from "@playwright/test";
import { randomUUID } from "node:crypto";
const origin = new URL(process.argv[2]).origin;
const kind = process.argv[4] || "Voice";
if (!origin.startsWith("https://") || !["Voice", "Video"].includes(kind))
  throw Error("Expected HTTPS origin and Voice or Video");
const clients = [];
let browser;
async function signup(label, url = origin) {
  const page = await browser.newPage({
    permissions: ["microphone", "camera"],
    viewport: { width: 1280, height: 820 },
  });
  clients.push(page);
  await page.addInitScript(() => {
    if (navigator.clipboard)
      Object.defineProperty(navigator.clipboard, "writeText", {
        value: async (text) => {
          window.testClipboard = text;
        },
      });
  });
  page.setDefaultTimeout(45000);
  page.on("response", (r) => {
    let path = new URL(r.url()).pathname;
    if (
      path.startsWith("/api/calls/") ||
      (r.status() >= 400 && path.startsWith("/api/"))
    )
      console.log(
        label,
        r.request().method(),
        path.replace(/[a-f0-9-]{30,}/g, "id"),
        r.status(),
      );
  });
  page.on("pageerror", (e) => console.log(label, "page error", e.name));
  await page.addInitScript(() => {
    const Original = window.RTCPeerConnection;
    window.testPeers = [];
    window.RTCPeerConnection = class extends Original {
      constructor(...args) {
        super(...args);
        window.testPeers.push(this);
      }
    };
  });
  const name = "qatest" + randomUUID().slice(0, 8),
    password = randomUUID() + "Aa1!";
  await page.goto(url, { waitUntil: "domcontentloaded" });
  if (
    await page
      .getByText("Visit Site", { exact: true })
      .waitFor({ timeout: 8000 })
      .then(
        () => true,
        () => false,
      )
  ) {
    await page.getByText("Visit Site", { exact: true }).click();
    console.log("Passed browser warning");
  }
  await page.getByRole("link", { name: "Create account" }).click();
  console.log(label, "signed-out signup form opened");
  for (const [id, v] of Object.entries({
    username: name,
    email: name + "@example.test",
    firstName: "Call",
    lastName: "Tester",
    password,
    "password-confirm": password,
  }))
    await page.locator("#" + id).fill(v);
  await page.locator("input[type=submit],button[type=submit]").first().click();
  await page.locator("[name=dob]").fill("1995-01-01");
  const req = page.waitForRequest(
    (r) => r.url().endsWith("/api/groups/profile") && r.method() === "POST",
  );
  await page.getByRole("button", { name: "Register" }).click();
  const authorization = await (await req).headerValue("authorization");
  await page.getByTitle("New private chat").waitFor();
  await expect(page.getByTitle("Chat encryption")).toHaveText(
    "End-to-end encrypted",
    { timeout: 45000 },
  );
  console.log(label, "signed in with chat encryption ready");
  async function api(path, method = "GET", data) {
    const res = await page.request.fetch(origin + "/api/" + path, {
      method,
      headers: { authorization, "ngrok-skip-browser-warning": "true" },
      data,
    });
    if (!res.ok())
      throw Error("Setup " + path.split("/")[0] + " HTTP " + res.status());
    return res.json();
  }
  return { name, password, page, api };
}
async function stats(page) {
  return page.evaluate(async () => {
    const totals = { samples: 0, frames: 0, audio: 0, video: 0 };
    for (const pc of window.testPeers.filter(
      (pc) => pc.connectionState === "connected",
    )) {
      const stats = await pc.getStats();
      stats.forEach((s) => {
        if (s.type === "inbound-rtp") {
          totals.samples += s.totalSamplesReceived || 0;
          totals.frames += s.framesDecoded || 0;
          totals[s.kind] += s.bytesReceived || 0;
        }
      });
    }
    return totals;
  });
}
async function test() {
  browser = await chromium.launch({
    channel: process.argv[3],
    args: [
      "--use-fake-device-for-media-stream",
      "--use-fake-ui-for-media-stream",
      "--disable-background-timer-throttling",
      "--disable-renderer-backgrounding",
      "--disable-backgrounding-occluded-windows",
      "--autoplay-policy=no-user-gesture-required",
    ],
  });
  const a = await signup("A"),
    b = await signup("B");

  const host = a.page,
    guest = b.page;
  const name = "Invite check " + Date.now();
  const check = (url, key) => {
    const u = new URL(url);
    if (
      u.origin !== origin ||
      u.pathname !== "/" ||
      !u.searchParams.get(key)?.match(/^[a-f0-9-]{36}$/)
    )
      throw Error("Invalid " + key);
    console.log("Verified " + u.origin + "/?" + key + "=<id>");
  };
  await host.getByTitle("New group").click();
  await host.getByPlaceholder("Group name").fill(name);
  await host.getByRole("button", { name: "Create group", exact: true }).click();
  async function login(user, url) {
    const p = user.page;
    await p.goto("about:blank");
    await p.context().clearCookies();
    await p.goto(url, { waitUntil: "domcontentloaded" });
    if (
      await p
        .getByText("Visit Site", { exact: true })
        .waitFor({ timeout: 8000 })
        .then(
          () => true,
          () => false,
        )
    ) {
      await p.getByText("Visit Site", { exact: true }).click();
      console.log("Passed browser warning");
    }
    await p.getByRole("link", { name: "Sign in", exact: true }).click();
    await p.locator("#username").fill(user.name);
    await p.locator("#password").fill(user.password);
    await p.locator("#kc-login").click();
    console.log(
      "Signed-out login submitted for",
      Array.from(new URL(url).searchParams.keys())[0],
    );
  }
  await host.getByTitle("Call options").click();
  await host.getByText("Send call link", { exact: true }).click();
  const d = host.getByRole("dialog", { name: "Send call link" });
  await d.getByRole("button", { name: kind, exact: true }).click();
  await d.getByRole("button", { name: "Copy link" }).click();
  const meeting = await d.getByLabel("Call link").inputValue();
  check(meeting, "meeting");
  await host.waitForFunction((url) => window.testClipboard === url, meeting);
  await d.getByLabel("Close", { exact: true }).click();

  async function enter(p) {
    await p
      .getByRole("heading", { name: kind + " call", exact: true })
      .waitFor();
    if (await p.getByLabel("Group invitation link").count())
      throw Error("Group invite requested");
    await p.getByText("Join call", { exact: true }).click();
    await p.getByTitle("Mute", { exact: true }).waitFor();
  }
  async function media(p) {
    await expect
      .poll(
        async () =>
          (await Promise.all([host, p].map(stats))).every(
            (t) =>
              t.audio > 0 &&
              t.samples > 1000 &&
              (kind === "Voice"
                ? t.frames === 0 && t.video === 0
                : t.frames > 3),
          ),
        { timeout: 30000 },
      )
      .toBe(true);
    console.log("Both received", kind, await Promise.all([host, p].map(stats)));
  }
  await host.goto(meeting, { waitUntil: "domcontentloaded" });
  await enter(host);
  console.log("Owner started link-only meeting");
  await login(b, meeting);
  await enter(guest);
  console.log("LOGIN guest joined with meeting link alone");
  await media(guest);
  await guest.getByTitle("Leave", { exact: true }).click();
  await guest.getByText("Call ended", { exact: true }).waitFor();
  await guest.close();
  await host.getByTitle("Share call link").click();
  await host.getByText("Copy call link", { exact: true }).click();
  await host.waitForFunction(() => window.testClipboard?.includes("?meeting="));
  const live = await host.evaluate(() => window.testClipboard);
  check(live, "meeting");
  if (live === meeting) throw Error("Expected fresh active link");
  const c = await signup("C", live);
  await enter(c.page);
  console.log("SIGNUP guest joined with active link alone");
  await media(c.page);
  if ((await c.api("groups")).length !== 0)
    throw Error("Unexpected chat access");
  console.log("Guest stayed outside group");
  await host.getByTitle("End for everyone").click();
  await c.page.getByText("Call ended", { exact: true }).waitFor();
  console.log("Call ended");
}
test()
  .catch(async (e) => {
    console.error("Guest call check failed", e.name);
    for (const p of clients)
      if (!p.isClosed())
        await p
          .getByTitle("End for everyone")
          .click({ timeout: 1500 })
          .catch(() => {});
    process.exitCode = 1;
  })
  .finally(() => browser?.close());
