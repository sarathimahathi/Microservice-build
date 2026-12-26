import { test, expect } from "@playwright/test";
import { signup } from "./encrypted-user";

test("offline outbox sends from a closed sender tab", async ({ browser }) => {
  const ctx = await browser.newContext();
  const a = await ctx.newPage();
  const b = await browser.newPage();
  // Simulate a recipient browser where Background Sync is unavailable.
  await b.addInitScript(() => {
    Object.defineProperty(ServiceWorkerRegistration.prototype, "sync", {
      get: () => undefined,
    });
  });
  const base = "http://localhost:9080/api/";
  const issued = a.waitForResponse(
    (r) => r.url().endsWith("/chat/outbox-ticket"),
    { timeout: 30000 },
  );
  const sender = await signup(a);
  expect((await issued).status()).toBe(200);
  const recipient = await signup(b);
  const group = await (
    await a.request.post(base + "groups", {
      headers: sender.headers,
      data: { name: "Sync test " + Date.now() },
    })
  ).json();
  await b.request.post(base + "groups/join/" + group.invite, {
    headers: recipient.headers,
    data: {},
  });
  const room = await (
    await a.request.post(
      base +
        "chat/direct/" +
        JSON.parse(
          Buffer.from(
            recipient.headers.authorization.split(".")[1],
            "base64url",
          ),
        ).sub,
      { headers: sender.headers, data: {} },
    )
  ).json();
  const target = a
    .locator("aside .row")
    .filter({ hasNotText: "Sync test" })
    .first();
  await target.click();
  await expect(a.getByRole("log", { name: "Private messages" })).toBeVisible();
  await b
    .locator("aside .row")
    .filter({ hasNotText: "Sync test" })
    .first()
    .click();
  await expect(b.getByRole("log", { name: "Private messages" })).toBeVisible();
  const message = "Background " + Date.now();
  const responses = [];
  ctx.on("response", (res) => {
    if (res.url().endsWith("/chat/background")) responses.push(res.status());
  });
  await ctx.setOffline(true);
  await a.getByLabel("Message", { exact: true }).fill(message);
  await a.getByLabel("Send message").click();
  await expect(a.getByLabel("Pending")).toBeVisible();
  expect(
    await a.evaluate(async () =>
      (await (await navigator.serviceWorker.ready).sync.getTags()).some((t) =>
        t.startsWith("circle-send-v1:"),
      ),
    ),
  ).toBe(true);
  await a.close();
  await expect(b.locator(".bubble").filter({ hasText: message })).toHaveCount(
    0,
  );
  await ctx.setOffline(false);
  await expect(b.locator(".bubble").filter({ hasText: message })).toHaveCount(
    1,
    { timeout: 30000 },
  );
  expect(responses).toContain(200);
  const history = await (
    await b.request.get(base + "chat/" + room.id + "/messages", {
      headers: recipient.headers,
    })
  ).json();
  expect(history).toHaveLength(1);
  expect(history[0].encrypted).toBeTruthy();
  expect(history[0].body.includes(message)).toBe(false);
  await b.context().setOffline(true);
  const fallback = "Resume foreground delivery";
  await b.getByLabel("Message", { exact: true }).fill(fallback);
  await b.getByLabel("Send message").click();
  const pending = b.locator(".bubble").filter({ hasText: fallback });
  await expect(pending).toContainText("Background sync unavailable");
  await b.context().setOffline(false);
  await expect(pending.getByLabel("Sent", { exact: true })).toBeVisible();
  await ctx.close();
  await b.close();
});
