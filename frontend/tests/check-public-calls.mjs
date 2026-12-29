// Explicit opt-in: creates two test accounts, a group and two real calls.
// Run from frontend: node tests/check-public-calls.mjs https://your-host chrome interrupt
import { chromium, expect } from "@playwright/test";
import { signup as register } from "./encrypted-user.js";
const origin = new URL(process.argv[2]).origin;
if (!origin.startsWith("https://"))
  throw Error("An HTTPS deployment is required");
const clients = [];
let browser;
async function signup(label) {
  const page = await browser.newPage({
    baseURL: origin,
    permissions: ["microphone", "camera"],
    extraHTTPHeaders: { "ngrok-skip-browser-warning": "true" },
    viewport: { width: 1280, height: 820 },
  });
  clients.push(page);
  page.setDefaultTimeout(30000);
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
  const {
    name,
    headers: { authorization },
  } = await register(page);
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
  return { name, page, api };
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
    channel: process.argv[3] || "msedge",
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
  const g = await a.api("groups", "POST", { name: "Call test " + Date.now() });
  await b.api("groups/join/" + g.invite, "POST", {});
  const peer = await b.api("groups/profile");
  const direct = await a.api("chat/direct/" + peer.uid, "POST");
  for (const [p, other] of [
    [a.page, b.name],
    [b.page, a.name],
  ]) {
    const row = p.locator("aside .row strong").filter({ hasText: other });
    await row
      .waitFor({ timeout: 5500 })
      .catch(() => p.reload({ waitUntil: "domcontentloaded" }));
    await row.click();
  }
  console.log("Direct conversation open");
  for (const mode of ["Voice", "Video"]) {
    const [caller, callee] =
      mode === "Voice" ? [a.page, b.page] : [b.page, a.page];
    await caller.getByTitle("Call options").click();
    await caller.getByTitle(mode + " call", { exact: true }).click();
    const ring = callee.locator("dialog.incomingCall");
    await expect(ring).toContainText(
      "Incoming " + mode.toLowerCase() + " call",
      { timeout: 30000 },
    );
    console.log(mode, "incoming ring");
    await ring.getByRole("button", { name: "Open", exact: true }).click();
    for (const p of clients)
      await p.getByTitle("Mute", { exact: true }).waitFor();
    const before = await Promise.all(clients.map(stats));
    let after;
    for (let n = 0; n < 30; n++) {
      await new Promise((r) => setTimeout(r, 1000));
      after = await Promise.all(clients.map(stats));
      if (
        (mode === "Voice" || n >= 6) &&
        after.every(
          (t, i) =>
            t.samples > before[i].samples + 1000 &&
            t.audio > before[i].audio &&
            (mode === "Voice"
              ? t.video === 0
              : t.frames > before[i].frames + 3 && t.video > before[i].video),
        )
      )
        break;
      if (n === 29) throw Error("Media timeout " + JSON.stringify(after));
    }
    console.log(mode, "received", after);
    if (mode === "Video")
      for (const p of clients)
        await p.waitForFunction(
          () =>
            [...document.querySelectorAll("video")].filter(
              (v) => v.videoWidth && v.currentTime > 0 && !v.paused,
            ).length >= 2,
        );
    if (mode === "Video" && process.argv[4] === "interrupt") {
      const me = caller.getByLabel("Your camera");
      const old = await me.evaluate((v) => {
        const track = v.srcObject.getVideoTracks()[0];
        track.stop();
        return track.id;
      });
      console.log("Interrupted outgoing camera track");
      await caller.waitForFunction(
        (id) => {
          const el = document.querySelector("video[data-local=true]");
          const t = el?.srcObject?.getVideoTracks()[0];
          return (
            t &&
            t.id !== id &&
            t.readyState === "live" &&
            el.videoWidth > 0 &&
            !el.paused
          );
        },
        old,
        { timeout: 20000 },
      );
      const base = await stats(callee);
      await expect
        .poll(async () => (await stats(callee)).frames, { timeout: 16000 })
        .toBeGreaterThan(base.frames + 8);
      console.log("Camera recovered automatically and remote video resumed");
    }
    await caller.getByTitle("End for everyone").click();
    for (const p of clients) {
      await p.getByText("Call ended", { exact: true }).waitFor();
      await p.locator(".endStage").getByText("Close", { exact: true }).click();
    }
    console.log(mode, "ended for both");
  }
  await expect
    .poll(
      async () =>
        (await a.api("calls/rooms/" + direct.id)).filter(
          (c) => c.answeredAt && c.endedAt && c.outcome === "ENDED",
        ).length,
      { timeout: 15000 },
    )
    .toBe(2);
  const history = await a.api("calls/rooms/" + direct.id);
  console.log(
    "Call history",
    history.map((c) => [c.type, !!c.answeredAt, !!c.endedAt, c.outcome]),
  );
}
test()
  .catch(async (e) => {
    console.error(e.message.split("\n")[0].slice(0, 180));
    for (const p of clients) {
      await p
        .getByTitle("End for everyone")
        .click({ timeout: 1500 })
        .catch(() => {});
    }
    process.exitCode = 1;
  })
  .finally(() => browser?.close());
