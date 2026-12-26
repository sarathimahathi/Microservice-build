import { test, expect } from "@playwright/test";
import { signup, keySetup } from "./encrypted-user";
import { createHash } from "node:crypto";

test("long press deletion in private and group chats", async ({ browser }) => {
  const base = "http://localhost:9080/api/";
  async function member() {
    const page = await browser.newPage({ hasTouch: true });
    const { headers } = await signup(page);
    const uid = JSON.parse(
      Buffer.from(headers.authorization.split(".")[1], "base64url"),
    ).sub;
    return { page, headers, uid };
  }
  const a = await member(),
    b = await member(),
    c = await member();
  async function post(user, path, data = {}) {
    const response = await user.page.request.post(base + path, {
      headers: user.headers,
      data,
    });
    expect(response.ok()).toBeTruthy();
    return response;
  }
  const tag = "Delete test " + Date.now();
  const group = await (await post(a, "groups", { name: tag })).json();
  for (const user of [b, c]) await post(user, "groups/join/" + group.invite);
  const direct = await (await post(a, "chat/direct/" + b.uid)).json();
  const chat = (u, privateChat) =>
    u.page
      .locator("aside .row")
      .filter(privateChat ? { hasNotText: tag } : { hasText: tag })
      .first();
  const bubble = (u, text) =>
    u.page.locator(".bubble").filter({ hasText: text });
  const menu = (u) => u.page.getByRole("dialog", { name: "Delete message?" });
  const option = (u, text) =>
    menu(u).getByRole("button", { name: text, exact: true });
  async function send(text) {
    await a.page.getByLabel("Message", { exact: true }).fill(text);
    await a.page.getByLabel("Send message").click();
    await expect(bubble(b, text)).toBeVisible();
  }
  const get = (u, path) =>
    u.page.request.get(base + "chat/" + path, { headers: u.headers });
  async function history(u, room) {
    const res = await get(u, room + "/messages");
    expect(res.ok()).toBeTruthy();
    return res.json();
  }
  for (const u of [a, b]) await chat(u, true).click();
  await send("Private deletion");
  const [original] = await history(a, direct.id);
  const endpoint = base + "chat/" + direct.id + "/messages/" + original.id;
  for (const u of [b, c]) {
    const res = await u.page.request.delete(endpoint + "?scope=everyone", {
      headers: u.headers,
    });
    expect(res.status()).toBe(403);
  }
  const own = bubble(a, "Private deletion");
  let deletes = 0;
  a.page.on("request", (r) => {
    if (r.method() === "DELETE" && r.url().includes("/api/chat/")) deletes++;
  });
  await own.hover();
  await a.page.mouse.down();
  await expect(menu(a)).toBeVisible();
  await a.page.mouse.up();
  await option(a, "Cancel").click();
  await expect(own).toBeVisible();
  // Exercise touch input as well as mouse hold, right-click and keyboard.
  await a.page.setViewportSize({ width: 390, height: 780 });
  await own.scrollIntoViewIfNeeded();
  const rect = await own.boundingBox();
  const session = await a.page.context().newCDPSession(a.page);
  await session.send("Input.dispatchTouchEvent", {
    type: "touchStart",
    touchPoints: [{ x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 }],
  });
  await expect(menu(a)).toBeVisible({ timeout: 3000 });
  await session.send("Input.dispatchTouchEvent", {
    type: "touchEnd",
    touchPoints: [],
  });
  await expect(option(a, "Cancel")).toBeVisible();
  await option(a, "Cancel").tap();
  await expect(own).toBeVisible();
  expect(deletes).toBe(0);
  expect((await history(a, direct.id))[0].body === original.body).toBe(true);
  await a.page.setViewportSize({ width: 1280, height: 720 });
  await bubble(b, "Private deletion").click({ button: "right" });
  await expect(option(b, "Delete for everyone")).toBeDisabled();
  await option(b, "Delete for me").click();
  await expect(bubble(b, "Private deletion")).toHaveCount(0);
  await expect(own).toBeVisible();
  expect(await history(b, direct.id)).toHaveLength(0);
  await own.click({ button: "right" });
  await option(a, "Delete for everyone").click();
  await expect(bubble(a, "You deleted this message")).toBeVisible();
  expect(await history(b, direct.id)).toHaveLength(0);
  await a.page.getByLabel("Attach", { exact: true }).click();
  await a.page.getByText("Photos & videos", { exact: true }).click();
  await a.page
    .locator("input[type=file]")
    .setInputFiles("public/circle-192.png");
  await a.page.getByLabel("Send message").click();
  await b.page.locator(".chatFile").click();
  await expect(b.page.locator(".chatMedia img")).toBeVisible();
  const photo = (await history(b, direct.id))[0];
  const hash = createHash("sha256").update(photo.body).digest("hex");
  await expect
    .poll(
      async () => !!(await (await get(b, "backups/" + hash)).json()).envelope,
    )
    .toBe(true);
  await a.page.locator(".chatFile").click({ button: "right" });
  await option(a, "Delete for everyone").click();
  await expect(bubble(b, "This message was deleted")).toBeVisible();
  await expect(b.page.locator(".chatMedia img")).toHaveCount(0);
  expect((await get(b, direct.id + "/media/" + photo.id)).status()).toBe(404);
  expect(await (await get(b, "backups/" + hash)).json()).toEqual({});
  expect((await history(b, direct.id))[0].body).toBe(
    "This message was deleted",
  );
  await b.page.reload();
  await keySetup(b.page);
  await chat(b, true).click();
  await expect(bubble(b, "This message was deleted")).toHaveCount(1);
  await expect(bubble(b, "Private deletion")).toHaveCount(0);
  for (const u of [a, b, c]) await chat(u, false).click();
  await send("Group deletion");
  await expect(bubble(c, "Group deletion")).toBeVisible();
  await c.page.context().setOffline(true);
  await bubble(a, "Group deletion").press("Delete");
  await expect(option(a, "Cancel")).toBeFocused();
  await option(a, "Delete for everyone").click();
  await expect(bubble(a, "You deleted this message")).toBeVisible();
  await expect(bubble(b, "This message was deleted")).toBeVisible();
  await c.page.context().setOffline(false);
  await expect(bubble(c, "This message was deleted")).toBeVisible();
  await send("Only hidden for sender");
  await bubble(a, "Only hidden for sender").click({ button: "right" });
  await option(a, "Delete for me").click();
  await expect(bubble(a, "Only hidden for sender")).toHaveCount(0);
  await expect(bubble(b, "Only hidden for sender")).toBeVisible();
  await expect(bubble(c, "Only hidden for sender")).toBeVisible();
  expect(await history(a, group.id)).toHaveLength(1);
  expect(await history(b, group.id)).toHaveLength(2);
  for (const u of [a, b, c]) await u.page.close();
});
