// Opt-in public deployment check. Two test users, two independent browser profiles.
import { chromium, expect } from "@playwright/test";
import { signup } from "./encrypted-user.js";
const baseURL = new URL(process.argv[2]).origin;
if (!baseURL.startsWith("https://")) throw Error("HTTPS required");
const clients = [];
const headers = { "ngrok-skip-browser-warning": "true" };
async function profile(mobile = false) {
  const ctx = await chromium.launchPersistentContext("", {
    channel: "chrome",
    baseURL,
    permissions: ["notifications"],

    ignoreDefaultArgs: ["--disable-background-networking"],
    ...(mobile
      ? {
          viewport: { width: 390, height: 844 },
          isMobile: true,
          hasTouch: true,
        }
      : {}),
  });
  const client = { ctx, page: ctx.pages()[0], mobile };
  clients.push(client);
  await client.page.goto("/");
  const welcome = client.page.getByText("Visit Site", { exact: true });
  const login = client.page.getByRole("link", { name: "Create account" });
  await welcome.or(login).first().waitFor();
  if (await welcome.isVisible()) await welcome.click();
  await login.waitFor();
  return client;
}
async function enable(client) {
  const { page, ctx } = client;
  await page.getByTitle("Notifications", { exact: true }).click();
  await page.getByRole("button", { name: "Enable notifications" }).click();
  const enabled = page.getByRole("button", {
    name: "Disable closed-tab alerts",
  });
  await enabled
    .or(page.locator("[role=dialog] [role=alert]"))
    .first()
    .waitFor({ timeout: 165000 });
  if (!(await enabled.count()))
    throw Error(
      await page.locator("[role=dialog] [role=alert]").first().innerText(),
    );
  console.log("Subscribed", client.mobile ? "mobile viewport" : "desktop");
  client.subscription = await page.evaluate(async () => {
    const reg = await navigator.serviceWorker.ready;
    for (const n of await reg.getNotifications()) n.close();
    return (await reg.pushManager.getSubscription()).endpoint;
  });
  client.blank = await ctx.newPage();
  await page.close();
  expect(ctx.pages().every((p) => p.url() === "about:blank")).toBeTruthy();
}
async function notifications(client) {
  const w = client.ctx
    .serviceWorkers()
    .find((w) => w.url().startsWith(baseURL));
  if (!w) return [];
  return w
    .evaluate(async () =>
      (await self.registration.getNotifications())
        .filter((n) => n.data?.reminder)
        .map((n) => ({ title: n.title, id: n.data.reminder })),
    )
    .catch(() => []);
}
let user;
try {
  const desktop = await profile();
  user = await signup(desktop.page);
  const api = async (path, body) => {
    const response = await desktop.ctx.request.fetch("/api/" + path, {
      method: body ? "POST" : "GET",
      headers: { ...headers, ...user.headers },
      data: body,
      maxRetries: 2,
    });
    if (!response.ok())
      throw Error(path.split("/")[0] + " HTTP " + response.status());
    return response.json();
  };

  const phone = await profile(true);
  await phone.page.getByRole("link", { name: "Sign in", exact: true }).click();
  await phone.page.locator("#username").fill(user.name);
  await phone.page.locator("#password").fill(user.password);
  await phone.page.locator("#kc-login").click();
  await Promise.all([enable(desktop), enable(phone)]);
  const helper = await chromium.launch({ channel: "chrome" });
  let group, room;
  try {
    const page = await helper.newPage({ baseURL, extraHTTPHeaders: headers });
    const guest = await signup(page);
    group = await api("groups", { name: "Scheduled push " + Date.now() });
    const joined = await page.request.post("/api/groups/join/" + group.invite, {
      headers: guest.headers,
      data: {},
    });
    expect(joined.ok()).toBeTruthy();
    const peer = await (
      await page.request.get("/api/groups/profile", { headers: guest.headers })
    ).json();
    room = await api("chat/direct/" + peer.uid, {});
  } finally {
    await helper.close();
  }
  const start = new Date(Date.now() + 82000);
  const startsAt = start.toISOString();
  const direct = await api("calls/rooms/" + room.id + "/links", {
    type: "AUDIO",
    startsAt,
    allowGuests: false,
  });
  const link = await api("calls/rooms/" + group.id + "/links", {
    type: "VIDEO",
    startsAt,
    allowGuests: true,
  });
  await api("events/" + group.id, {
    title: "Video call",
    venue: baseURL + "/?meeting=" + link.id,
    startsAt,
    endsAt: new Date(+start + 3600000).toISOString(),
    capacity: 2,
    reminderMinutes: 1,
  });
  console.log("Two simultaneous reminders scheduled. All app tabs closed.");
  await new Promise((r) => setTimeout(r, 22000));
  await Promise.all(
    clients.map(async (client) => {
      await expect
        .poll(async () => (await notifications(client)).length, {
          timeout: 42000,
          intervals: [1000, 1500],
        })
        .toBe(2);
      const notes = await notifications(client);
      console.log(
        "Closed-tab push",
        client.mobile ? "phone layout" : "desktop",
        notes.map((n) => n.title),
        Math.round((+start - Date.now()) / 1000),
        "seconds before",
      );
      const label = client.mobile ? "Voice call" : "Video call";
      const note = notes.find((n) => n.title.startsWith(label));
      expect(note).toBeTruthy();
      const worker = client.ctx
        .serviceWorkers()
        .find((w) => w.url().startsWith(baseURL));
      // Headless Chrome cannot click the OS tray. Capture the worker's actual
      // openWindow destination and navigate the same profile to it.
      const url = await worker.evaluate(async (id) => {
        const n = (await self.registration.getNotifications()).find(
          (n) => n.data?.reminder === id,
        );
        const original = self.clients.openWindow;
        let dest;
        self.clients.openWindow = async (path) => {
          dest = path;
          return null;
        };
        try {
          const event = new Event("notificationclick");
          let done;
          Object.assign(event, {
            notification: n,
            waitUntil: (p) => {
              done = p;
            },
          });
          self.dispatchEvent(event);
          await done;
          return dest;
        } finally {
          self.clients.openWindow = original;
        }
      }, note.id);
      expect(url).toBe("/?reminder=" + note.id);
      const page = client.blank;
      const response = page.waitForResponse(
        (r) =>
          r
            .url()
            .endsWith("/calls/links/" + (client.mobile ? direct.id : link.id)),
        { timeout: 30000 },
      );
      await page.goto(url);
      expect((await response).ok()).toBeTruthy();
      await expect(
        page.getByRole("dialog").getByRole("heading", { name: label }),
      ).toBeVisible({ timeout: 20000 });
      await expect(
        page.getByRole("button", { name: "Join call", exact: true }),
      ).toBeVisible();
      console.log("Correct invitation opened", label);
    }),
  );
} catch (e) {
  console.error(
    e.message.slice(0, 300),
    e.stack
      .split("\n")
      .filter((line) => line.includes("check-scheduled-push"))
      .slice(-2),
  );
  process.exitCode = 1;
} finally {
  for (const c of clients) {
    try {
      if (c.subscription && user)
        await c.ctx.request.delete("/api/webpush", {
          headers: user.headers,
          data: { endpoint: c.subscription },
        });
      const w = c.ctx.serviceWorkers().find((w) => w.url().startsWith(baseURL));
      await w?.evaluate(async () => {
        for (const n of await self.registration.getNotifications()) n.close();
        await (
          await self.registration.pushManager.getSubscription()
        )?.unsubscribe();
      });
    } catch {}
    await c.ctx.close();
  }
}
