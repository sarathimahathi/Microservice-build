import { test, expect } from "@playwright/test";
import { signup, keySetup } from "./encrypted-user";

test("private chat over WebSocket, receipts, typing, media and isolation", async ({
  browser,
}) => {
  async function encryptedUser() {
    const page = await (await browser.newContext()).newPage();
    const account = await signup(page);
    await keySetup(page);
    return { page, ...account };
  }
  const a = await encryptedUser(),
    b = await encryptedUser();
  const tag = "Chat test " + Date.now();
  const api = "http://localhost:9080/api/";
  const group = await (
    await a.page.request.post(api + "groups", {
      headers: a.headers,
      data: { name: tag },
    })
  ).json();
  await b.page.request.post(api + "groups/join/" + group.invite, {
    headers: b.headers,
    data: {},
  });
  await a.page.locator("aside .row").filter({ hasText: tag }).click();
  await b.page.locator("aside .row").filter({ hasText: tag }).click();
  const groupText = "Group history " + Date.now();
  await a.page.getByLabel("Message", { exact: true }).fill(groupText);
  const missingKey = "**/api/chat/*/keys";
  let simulateMissingKey = true;
  await a.page.route(missingKey, async (route) => {
    if (!simulateMissingKey) return route.continue();
    const response = await route.fetch();
    const people = await response.json();
    people[0].publicKey = null;
    people[0].name = "Test member";
    await route.fulfill({ response, json: people });
  });
  await a.page.getByLabel("Send message").click();
  await expect(
    a.page.locator(".pendingMessage").getByLabel("Sending"),
  ).toBeVisible();
  const queued = a.page.locator(".pendingMessage");
  await expect(queued.locator(".lucide-check")).toBeVisible();
  await expect(queued.locator(".pendingClock")).toHaveCount(0);
  await a.page.context().setOffline(true);
  await expect(queued.locator(".pendingClock svg")).toBeVisible();
  const reconnected = a.page.waitForEvent("websocket", {
    predicate: (ws) => ws.url().endsWith("/ws/chat"),
  });
  await a.page.context().setOffline(false);
  a.ws = await reconnected;
  await expect(queued.locator(".lucide-check")).toBeVisible();
  await expect(queued.locator(".pendingClock")).toHaveCount(0);
  await expect(
    b.page.locator(".bubble").filter({ hasText: groupText }),
  ).toHaveCount(0);
  await expect(a.page.getByLabel("Message", { exact: true })).toHaveValue("");
  await expect(a.page.getByText("Cancel send")).toHaveCount(0);
  await expect(a.page.locator(".pendingMessage")).toHaveCount(1);
  // Let any in-flight key lookup finish before removing its handler.
  simulateMissingKey = false;
  await expect(a.page.locator(".pendingMessage")).toHaveCount(0);
  await a.page.unroute(missingKey);
  await expect(
    b.page.locator(".bubble").filter({ hasText: groupText }),
  ).toBeVisible();
  await a.page.getByTitle("Group info").click();
  const created = a.page.waitForResponse((r) =>
    r.url().includes("/chat/direct/"),
  );
  await a.page.getByText("Message privately", { exact: true }).click();
  const room = (await (await created).json()).id;
  await expect(
    a.page.getByRole("log", { name: "Private messages" }),
  ).toBeVisible();
  const list = await (
    await b.page.request.get(api + "chat/direct", { headers: b.headers })
  ).json();
  const peer = list.find((d) => d.id === room);
  expect(peer).toBeTruthy();
  let sent = false;
  a.ws.on("framesent", ({ payload }) => {
    if (String(payload).includes('"type":"send"')) sent = true;
  });
  const message = "Private " + tag;
  // Leave the recipient tab open. A loopback socket can still be reachable
  // even when the laptop reports offline.
  const disconnected = b.ws.waitForEvent("close");
  await b.page.evaluate(() => {
    Object.defineProperty(navigator, "onLine", { configurable: true, value: false });
    window.dispatchEvent(new Event("offline"));
  });
  await disconnected;
  await a.page.getByTitle("Chat encryption").click();
  const dashboard = a.page.locator(".liveBackup");
  await expect(dashboard.getByRole("progressbar")).toHaveAttribute("value", "1");
  await a.page.getByLabel("Message", { exact: true }).fill(message);
  await a.page.getByLabel("Send message").click();
  const bubble = a.page.locator(".bubble").filter({ hasText: message });
  await expect(bubble.getByLabel("Sent", {exact: true})).toBeVisible();
  await expect(bubble.locator(".lucide-check")).toBeVisible();
  await expect(b.page.locator("aside .row").filter({hasText:message})).toHaveCount(0);
  await b.page.evaluate(() => {
    Reflect.deleteProperty(navigator, "onLine");
    window.dispatchEvent(new Event("online"));
  });
  await expect(bubble.getByLabel("Delivered", { exact: true })).toBeVisible();
  expect(sent).toBeTruthy();
  await expect(dashboard).toContainText("Message encrypted and signed");
  await expect(dashboard).toContainText("Server confirmed send");
  await expect(dashboard.getByRole("progressbar")).toHaveAttribute("value", "2");
  await expect(dashboard).not.toContainText(message);
  if (process.env.CIRCLE_DASHBOARD_PREVIEW)
    await a.page.locator(".encryptionPanel section").screenshot({path:"../.logs/backup-dashboard.png"});
  await a.page.getByLabel("Close panel").click();
  await b.page.locator("aside .row").filter({ hasText: message }).click();
  await b.page.bringToFront();
  await expect(b.page.getByText(message, { exact: true })).toBeVisible();
  await expect(bubble.getByLabel("Read", { exact: true })).toBeVisible();
  await b.page.getByLabel("Message", { exact: true }).fill("Reply");
  await expect(a.page.getByText(/typing…/)).toBeVisible();
  await b.page.getByLabel("Message", { exact: true }).clear();
  await expect(a.page.getByText(/typing…/)).toHaveCount(0);
  await b.page.getByLabel("Attach", { exact: true }).click();
  await b.page.getByText("Photos & videos", { exact: true }).click();
  await b.page
    .locator("input[type=file]")
    .setInputFiles("public/circle-192.png");
  const noDevice = "**/api/chat/*/claim";
  let mediaUploads = 0;
  await b.page.route("**/api/chat/*/media", async (route) => {
    mediaUploads++;
    const server = await route.fetch();
    expect(server.ok()).toBeTruthy();
    await route.abort("connectionreset");
  });
  await b.page.route(noDevice, (route) => route.fulfill({ status: 428 }));
  await b.page.getByLabel("Send message").click();
  await expect(b.page.locator(".pendingMessage")).toContainText(
    "circle-192.png",
  );
  await b.page.unroute(noDevice);
  await expect(b.page.locator(".pendingMessage")).toHaveCount(0, {
    timeout: 25000,
  });
  expect(mediaUploads).toBe(1);
  await a.page.locator(".chatFile").last().click();
  await expect(a.page.locator(".chatMedia img").last()).toBeVisible();
  const history = await (
    await a.page.request.get(api + "chat/" + room + "/messages", {
      headers: a.headers,
    })
  ).json();
  expect(
    history.some(
      (m) => m.encrypted && !m.body.includes(message) && m.seen === 1,
    ),
  ).toBeTruthy();
  const media = history.at(-1);
  const first = history.find((m) => !m.filename);
  expect(first.body.startsWith("cu2:")).toBeTruthy();
  expect(media.body.startsWith("cu2:")).toBeTruthy();
  const used = first.body.split(":")[2].split(",");
  expect(used).toHaveLength(2);
  expect(
    media.body
      .split(":")[2]
      .split(",")
      .some((k) => used.includes(k)),
  ).toBeFalsy();
  const replay = await a.page.request.post(api + "chat/" + room + "/messages", {
    headers: a.headers,
    data: { body: first.body },
  });
  expect(replay.status()).toBe(400);
  expect(media.mime).toBe("application/octet-stream");
  expect(media.filename).toBe("attachment.pgp");
  const c = await encryptedUser();
  for (const path of ["messages", "media/" + media.id]) {
    const r = await c.page.request.get(api + "chat/" + room + "/" + path, {
      headers: c.headers,
    });
    expect(r.status()).toBe(403);
  }
  const denied = await c.page.request.post(api + "chat/" + room + "/messages", {
    headers: c.headers,
    data: { body: "denied" },
  });
  expect(denied.status()).toBe(403);
  const unsupported = await a.page.request.post(
    api + "chat/" + room + "/media",
    {
      headers: a.headers,
      multipart: {
        file: {
          name: "fake.png",
          mimeType: "image/png",
          buffer: Buffer.from("<html>"),
        },
      },
    },
  );
  expect(unsupported.status()).toBe(415);
  await b.page.getByTitle("Chat encryption").click();
  await b.page.route("**/api/chat/backups/*", (route) =>
    route.fulfill({ json: { envelope: "A".repeat(80) } }),
  );
  await b.page.getByText("Back up now").click();
  await expect(b.page.getByText(/Incomplete backup/)).toBeVisible();
  await expect(b.page.locator(".liveBackup")).toContainText("Backup verification failed");
  await b.page.unroute("**/api/chat/backups/*");
  await b.page.getByText("Back up now").click();
  await expect(b.page.getByText(/Backup complete\. 3 encrypted/)).toBeVisible();
  await expect(b.page.locator(".liveBackup")).toContainText("Backup verified");
  await b.page.getByLabel("Close panel").click();
  await b.page.getByTitle("Chat encryption").click();
  await expect(b.page.getByText(/Backup complete\. 3 encrypted/)).toBeVisible();
  await b.page.setViewportSize({width:375, height:720});
  const mobile = b.page.locator(".encryptionPanel section");
  expect(await mobile.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
  await expect(mobile.getByText("Back up now")).toBeVisible();
  await b.page.setViewportSize({width:1280, height:720});
  const { createHash } = await import("node:crypto");
  const hash = createHash("sha256").update(first.body).digest("hex");
  const backupPath = api + "chat/backups/" + hash;
  const saved = await (
    await b.page.request.get(backupPath, { headers: b.headers })
  ).json();
  expect(saved.envelope).toMatch(/^[a-zA-Z0-9+/=]+$/);
  expect(
    await (await c.page.request.get(backupPath, { headers: c.headers })).json(),
  ).toEqual({});
  expect(
    (
      await c.page.request.post(api + "chat/backups", {
        headers: c.headers,
        data: { hash, envelope: saved.envelope },
      })
    ).status(),
  ).toBe(403);
  await b.page.getByText("Emergency recovery", { exact: true }).click();
  await b.page.getByText("Show recovery code").click();
  const code = await b.page.locator(".recoveryCode").innerText();
  const sameDevice = b.page.context();
  const reopened = await sameDevice.newPage();
  await b.page.close();
  const offline = "Offline " + tag;
  // Windows can lose internet while the browser, Docker and localhost still work.
  const historyCount = async () => (await (await a.page.request.get(
    api + "chat/" + room + "/messages", { headers: a.headers },
  )).json()).length;
  const beforeOffline = await historyCount();
  let windowsOnline = false;
  await a.page.context().route("**/__circle/connectivity", route =>
    route.fulfill({ json: { online: windowsOnline } }),
  );
  expect(await a.page.evaluate(() => navigator.onLine)).toBe(true);
  await a.page.getByLabel("Message", { exact: true }).fill(offline);
  await a.page.getByLabel("Send message").click();
  const later = a.page.locator(".bubble").filter({ hasText: offline });
  await expect(later.getByLabel("Pending")).toBeVisible();
  await expect(later.locator(".pendingClock svg")).toBeVisible();
  await expect(later.getByRole("button")).toHaveCount(0);
  await expect(later.getByLabel("Sent", { exact: true })).toHaveCount(0);
  // Exercise at least one full outbox retry with the local API reachable.
  await a.page.waitForTimeout(5500);
  expect(await historyCount()).toBe(beforeOffline);
  await expect(later.locator(".pendingClock svg")).toBeVisible();
  windowsOnline = true;
  await expect(later.getByLabel("Sent", { exact: true })).toBeVisible();
  expect(await historyCount()).toBe(beforeOffline + 1);
  await expect(later.locator(".lucide-check")).toBeVisible();
  const back = { page: reopened };
  await back.page.goto("/");
  await keySetup(back.page, b, false);
  await expect(later.getByLabel("Delivered", { exact: true })).toBeVisible();
  await expect(later.locator(".lucide-check-check")).toBeVisible();
  await expect(later.locator(".receipt")).toHaveCSS("color", "rgb(86, 105, 102)");
  await back.page.locator("aside .row").filter({ hasText: offline }).click();
  await back.page.bringToFront();
  await expect(later.getByLabel("Read", { exact: true })).toBeVisible();
  await expect(later.locator(".receipt")).toHaveCSS("color", "rgb(0, 115, 199)");
  const fresh = await browser.newPage();
  await fresh.goto("/");
  await fresh.getByRole("link", {name:"Sign in",exact:true}).click();
  await fresh.locator("#username").fill(b.name);
  await fresh.locator("#password").fill(b.password);
  await fresh.locator("#kc-login").click();
  await fresh.getByTitle("Chat encryption").click();
  const panel = fresh.locator(".overlay .keyPanel");
  await expect(panel.getByRole("alert")).toContainText("No verified backup passkey");
  await panel.getByText("Restore with passkey").click();
  await expect(panel.getByRole("alert")).toContainText("Create backup passkey");
  await panel.getByText("Emergency recovery", { exact: true }).click();
  await panel.locator("input").fill(code);
  await panel.getByText("Link device", { exact: true }).click();
  await keySetup(fresh);
  await fresh.locator("aside .row").filter({ hasNotText: tag }).first().click();
  await expect(fresh.getByText(message, { exact: true })).toBeVisible();
  await expect(fresh.getByText(offline, { exact: true })).toBeVisible();
  await fresh.locator(".chatFile").last().click();
  await expect(fresh.locator(".chatMedia img").last()).toBeVisible();
  const next = "After enrollment " + Date.now();
  await a.page.getByLabel("Message", { exact: true }).fill(next);
  await a.page.getByLabel("Send message").click();
  await expect(fresh.getByText(next, { exact: true })).toBeVisible();
  await expect(back.page.getByText(next, { exact: true })).toBeVisible();
  await fresh.locator("aside .row").filter({ hasText: tag }).click();
  await expect(
    fresh.locator(".bubble").filter({ hasText: groupText }),
  ).toBeVisible();
  // Keep only the virtual authenticator across a clean sign-in.
  const cdp = await fresh.context().newCDPSession(fresh);
  await cdp.send("WebAuthn.enable");
  await cdp.send("WebAuthn.addVirtualAuthenticator", {
    options: {
      protocol: "ctap2",
      ctap2Version: "ctap2_1",
      transport: "internal",
      hasResidentKey: true,
      hasUserVerification: true,
      isUserVerified: true,
      hasPrf: true,
      hasHmacSecret: true,
      automaticPresenceSimulation: true,
    },
  });
  await fresh.getByTitle("Chat encryption").click();
  await fresh.getByText("Create backup passkey").click();
  await expect(fresh.getByRole("heading", {name:"Backup passkey registered"})).toBeVisible();
  await expect(fresh.getByText(/Backup complete/)).toBeVisible();
  await fresh.getByText("Verify passkey restore").click();
  await expect(fresh.getByText(/Passkey verified\. It unlocked/)).toBeVisible();
  const endpoint = api + "chat/restore-passkeys";
  const entries = await (
    await fresh.request.get(endpoint, { headers: b.headers })
  ).json();
  expect(entries).toHaveLength(1);
  expect(Object.keys(entries[0]).sort()).toEqual([
    "credential",
    "envelope",
    "signature",
  ]);
  expect(JSON.stringify(entries).includes(code)).toBe(false);
  expect(
    await (await fresh.request.get(endpoint, { headers: c.headers })).json(),
  ).toEqual([]);
  const origin = new URL(fresh.url()).origin;
  await fresh.goto("about:blank");
  await cdp.send("Storage.clearDataForOrigin", {
    origin,
    storageTypes: "indexeddb,local_storage",
  });
  await fresh.context().clearCookies();
  await fresh.goto("/");
  await fresh.getByRole("link", {name:"Sign in",exact:true}).click();
  await fresh.locator("#username").fill(b.name);
  await fresh.locator("#password").fill(b.password);
  await fresh.locator("#kc-login").click();
  await keySetup(fresh);
  await fresh.locator("aside .row").filter({ hasNotText: tag }).first().click();
  await expect(fresh.getByText(message, { exact: true })).toBeVisible();
  await fresh.locator(".chatFile").last().click();
  await expect(fresh.locator(".chatMedia img").last()).toBeVisible();
  await fresh.locator("aside .row").filter({ hasText: tag }).click();
  await expect(
    fresh.locator(".bubble").filter({ hasText: groupText }),
  ).toBeVisible();
  // A changed envelope must not trigger a credential prompt or unlock chat.
  await fresh.goto("about:blank");
  await cdp.send("Storage.clearDataForOrigin", {
    origin,
    storageTypes: "indexeddb,local_storage",
  });
  let prompted = false;
  cdp.on("WebAuthn.credentialAsserted", () => {
    prompted = true;
  });
  await fresh.route("**/api/chat/restore-passkeys", (route) =>
    route.fulfill({
      json: [{ ...entries[0], envelope: "A".repeat(108) }],
    }),
  );
  await fresh.goto("/");
  await expect(fresh.getByTitle("Chat encryption")).toContainText(
    "Link device",
  );
  expect(prompted).toBe(false);
  await fresh.getByTitle("Chat encryption").click();
  await expect(panel.getByRole("alert")).toContainText("No verified backup passkey");
  await panel.getByText("Emergency recovery", { exact: true }).click();
  await panel.locator("input").fill(code);
  await panel.getByText("Link device", { exact: true }).click();
  await keySetup(fresh);
  await fresh.close();
  const receiver = await back.page.context().newPage();
  await back.page.close();
  const afterClose = "Sent before closing " + Date.now();
  await a.page.getByLabel("Message", { exact: true }).fill(afterClose);
  await a.page.getByLabel("Send message").click();
  await expect(
    a.page
      .locator(".bubble")
      .filter({ hasText: afterClose })
      .getByLabel("Sent", { exact: true }),
  ).toBeVisible();
  await a.page.close();
  await receiver.goto("/");
  await keySetup(receiver);
  await receiver.locator("aside .row").filter({ hasText: afterClose }).click();
  await expect(
    receiver.locator(".bubble").filter({ hasText: afterClose }),
  ).toHaveCount(1);
  await receiver.close();
  await c.page.close();
});
