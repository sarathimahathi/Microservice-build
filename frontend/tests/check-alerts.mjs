import { chromium, expect } from "@playwright/test";
import { signup } from "./encrypted-user.js";
// Opt-in deployment check. Creates two new accounts and a group.
// Run from frontend with node tests/check-alerts.mjs https://your-host
const baseURL = new URL(process.argv[2]).origin;
if (!baseURL.startsWith("https://"))
  throw Error("Expected an HTTPS deployment");
const browser = await chromium.launch({ channel: "chrome" });
try {
  async function user() {
    const page = await browser.newPage({
      baseURL,
      permissions: ["notifications"],
    });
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
    return { page, ...(await signup(page)) };
  }
  const a = await user(),
    b = await user(),
    name = "Alert check " + Date.now();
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

  const page = b.page;
  const other = "Other " + Date.now();
  await page.request.post("/api/groups", {
    headers: b.headers,
    data: { name: other },
  });
  await page.reload();
  await page.locator("aside .row").filter({ hasText: other }).click();
  await open(a.page);
  const bell = page.getByTitle("Notifications", { exact: true });
  await bell.click();
  await page.getByRole("button", { name: "Enable notifications" }).click();
  await page
    .getByRole("button", { name: "Turn off notifications" })
    .waitFor({ timeout: 15000 });
  console.log("Permission and enrollment OK");
  const alerts = async () =>
    page.evaluate(async () =>
      (await (await navigator.serviceWorker.ready).getNotifications()).map(
        (n) => n.body,
      ),
    );
  console.log("Test alert", await alerts());
  await page.getByLabel("Close", { exact: true }).click();
  const send = async (text) => {
    await a.page.getByLabel("Message", { exact: true }).fill(text);
    await a.page.getByLabel("Send message").click();
    await expect(
      page.locator("aside .row").filter({ hasText: name }),
    ).toContainText(text, { timeout: 20000 });
  };
  await page.bringToFront();
  await send("Popup sample");
  const popup = page.locator(".messagePopup");
  await expect(popup).toContainText(name);
  await expect(popup).toContainText("Popup sample");
  await expect(a.page.locator(".messagePopup")).toHaveCount(0);
  await popup.locator(".popupChat").click();
  await expect(page.locator("article .title")).toContainText(name);
  await send("Active chat sample");
  await expect(popup).toContainText("Active chat sample");
  await page.getByLabel("Dismiss message notification").click();
  console.log("Popup opens group, active group and dismiss OK");
  await page.locator("aside .row").filter({ hasText: other }).click();
  // Headless Chromium has no real OS-level minimize control.
  await page.evaluate(() =>
    Object.defineProperty(document, "visibilityState", {
      value: "hidden",
      configurable: true,
    }),
  );
  await send("Private sample");
  await expect
    .poll(alerts, { timeout: 10000 })
    .toContain("You have a new message.");
  console.log("Chat delivered with private browser alert");
  await page.evaluate(() => delete document.visibilityState);
  await expect(bell.locator("strong")).toBeVisible();
  await bell.click();
  await page
    .getByRole("button", { name: /Open chat/ })
    .first()
    .click();
  await expect(
    page.locator(".bubble").filter({ hasText: "Private sample" }),
  ).toBeVisible({ timeout: 15000 });
  console.log("Bell opens conversation");
  await page.getByTitle("Group info", { exact: true }).click();
  await page.getByText("Notification settings").click();
  await page.getByLabel("Close panel").click();
  await page.locator("aside .row").filter({ hasText: other }).click();
  await page.evaluate(async () => {
    for (const n of await (
      await navigator.serviceWorker.ready
    ).getNotifications())
      n.close();
  });
  await send("Muted sample");
  await page.waitForTimeout(1200);
  expect(await alerts()).not.toContain("You have a new message.");
  await expect(popup).toHaveCount(0);
  console.log("Muted chat respected");
  const start = Date.now() + 3600000;
  const path = "/api/events/" + group.id;
  const data = {
    title: name,
    startsAt: new Date(start),
    endsAt: new Date(start + 3600000),
    capacity: 5,
    reminderMinutes: 10,
  };
  const response = await a.page.request.post(path, {
    headers: a.headers,
    data,
  });
  expect(response.status()).toBe(201);
  const item = path + "/" + (await response.json()).id;
  try {
    await page.request.put(item + "/rsvp", {
      headers: b.headers,
      data: { response: "GOING" },
    });
    await a.page.request.put(item, { headers: a.headers, data });
  } finally {
    await a.page.request.post(item + "/cancel", {
      headers: a.headers,
      data: {},
    });
  }
  await expect
    .poll(alerts, { timeout: 25000 })
    .toContain("You have a new notification.");
  console.log("Event notification received");
  await bell.click();
  await page.getByRole("button", { name: "Turn off notifications" }).click();
  await page.getByRole("button", { name: "Enable notifications" }).waitFor();
  console.log("Opt out OK");
} catch (e) {
  console.log(
    e.message.split("\n").slice(0, 4).join(" ").slice(0, 220),
    e.stack
      .split("\n")
      .filter((x) => x.includes("check-alerts.mjs:"))
      .slice(-1),
  );
  process.exitCode = 1;
} finally {
  await browser.close();
}
