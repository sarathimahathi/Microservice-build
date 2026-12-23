import { test, expect } from "@playwright/test";
import { signup, keySetup } from "./encrypted-user";

async function login(browser, user) {
  const page = await browser.newPage();
  page.on("response", (r) => {
    if (r.status() >= 400 && r.url().includes("/api/chat/"))
      console.log(r.status(), r.url());
  });
  await page.goto("/");
  await page.locator("#username").fill(user);
  await page.locator("#password").fill("CircleDemo47!");
  const loaded = page.waitForRequest((r) => r.url().endsWith("/api/groups"));
  await page.locator("#kc-login").click();
  const authorization = await (await loaded).headerValue("authorization");
  const headers = { authorization };
  await expect(page.getByTitle("New private chat")).toBeVisible();
  return { page, headers };
}

test("private chat over WebSocket, receipts, typing, media and isolation", async ({
  browser,
}) => {
  async function encryptedUser() {
    const page = await (await browser.newContext()).newPage();
    const account = await signup(page);
    const ws = await keySetup(page, account);
    return { page, ws, ...account };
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
  await a.page.getByLabel("Message", { exact: true }).fill(message);
  await a.page.getByLabel("Send message").click();
  const bubble = a.page.locator(".bubble").filter({ hasText: message });
  await expect(bubble.getByLabel("Delivered", { exact: true })).toBeVisible();
  expect(sent).toBeTruthy();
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
  await b.page.getByLabel("Send message").click();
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
  const c = await login(browser, "manager");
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
  const sameDevice = b.page.context();
  const reopened = await sameDevice.newPage();
  await b.page.close();
  const offline = "Offline " + tag;
  await a.page.getByLabel("Message", { exact: true }).fill(offline);
  await a.page.getByLabel("Send message").click();
  const later = a.page.locator(".bubble").filter({ hasText: offline });
  await expect(later.getByLabel("Sent", { exact: true })).toBeVisible();
  const back = { page: reopened };
  await back.page.goto("/");
  await keySetup(back.page, b, false);
  await expect(later.getByLabel("Delivered", { exact: true })).toBeVisible();
  await back.page.locator("aside .row").filter({ hasText: offline }).click();
  await back.page.bringToFront();
  await expect(later.getByLabel("Read", { exact: true })).toBeVisible();
  const fresh = await browser.newPage();
  await fresh.goto("/");
  await fresh.locator("#username").fill(b.name);
  await fresh.locator("#password").fill(b.password);
  await fresh.locator("#kc-login").click();
  await keySetup(fresh, b, false);
  await fresh.locator("aside .row").filter({ hasNotText: tag }).first().click();
  await expect(
    fresh.getByText(/Message key unavailable/).first(),
  ).toBeVisible();
  await expect(fresh.getByText(message, { exact: true })).toHaveCount(0);
  const next = "After enrollment " + Date.now();
  await a.page.getByLabel("Message", { exact: true }).fill(next);
  await a.page.getByLabel("Send message").click();
  await expect(fresh.getByText(next, { exact: true })).toBeVisible();
  await expect(back.page.getByText(next, { exact: true })).toBeVisible();
  await fresh.close();
  await Promise.all([a, back, c].map((x) => x.page.close()));
});
