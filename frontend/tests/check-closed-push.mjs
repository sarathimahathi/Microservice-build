import { chromium, expect } from "@playwright/test";
import { signup } from "./encrypted-user.js";
// Opt-in deployment check. Creates two new accounts and a group.
// Run from frontend with node tests/check-closed-push.mjs https://your-host
const baseURL = new URL(process.argv[2]).origin;
if (!baseURL.startsWith("https://"))
  throw Error("Expected an HTTPS deployment");
const browser = await chromium.launch({ channel: "chrome" });
const recipient = await chromium.launchPersistentContext("", {
  channel: "chrome",
  baseURL,
  permissions: ["notifications"],
  ignoreDefaultArgs: ["--disable-background-networking"],
});
try {
  async function user(isRecipient = false) {
    const page = isRecipient
      ? recipient.pages()[0]
      : await browser.newPage({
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
    b = await user(true),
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

  page.on("response", (r) => {
    if (r.url().endsWith("/api/webpush"))
      console.log("Web Push API", r.request().method(), r.status());
  });
  await page.getByRole("button", { name: "Enable closed-tab alerts" }).click();
  await page
    .getByRole("button", { name: "Disable closed-tab alerts" })
    .or(page.getByRole("alert"))
    .first()
    .waitFor({ timeout: 90000 });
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
  const tab = await recipient.newPage();
  await page.evaluate(async () => {
    for (const n of await (
      await navigator.serviceWorker.ready
    ).getNotifications())
      n.close();
  });
  await page.close();
  expect(recipient.pages().every((p) => p.url() === "about:blank")).toBe(true);
  console.log("No LooPzyy tabs open for recipient");
  await a.page
    .getByLabel("Message", { exact: true })
    .fill("Closed site delivery check");
  await a.page.getByLabel("Send message").click();
  await expect(
    a.page.locator(".bubble").filter({ hasText: "Closed site delivery check" }),
  ).toBeVisible({ timeout: 15000 });
  await expect
    .poll(
      async () => {
        const w = recipient
          .serviceWorkers()
          .find((w) => w.url().startsWith(baseURL));
        if (!w) return false;
        return w
          .evaluate(async () =>
            (await self.registration.getNotifications()).some(
              (n) => n.tag === "loopzyy-inbox",
            ),
          )
          .catch(() => false);
      },
      { timeout: 40000 },
    )
    .toBe(true);
  console.log("Browser received push while recipient site closed");
  // Follow the destination that the worker opens on a notification click.
  await tab.goto(baseURL + "/?inbox=1");
  await tab
    .getByRole("heading", { name: "Notifications", exact: true })
    .waitFor({ timeout: 30000 });
  console.log("Inbox landing page opened");
  const removed = tab.waitForResponse(
    (r) =>
      r.url().endsWith("/api/webpush") && r.request().method() === "DELETE",
  );
  await tab.getByRole("button", { name: "Disable closed-tab alerts" }).click();
  expect((await removed).status()).toBe(200);
  await tab.getByRole("button", { name: "Enable closed-tab alerts" }).waitFor();
  expect(
    await tab.evaluate(
      async () =>
        !!(await (
          await navigator.serviceWorker.ready
        ).pushManager.getSubscription()),
    ),
  ).toBe(false);
  console.log("Server and browser opt-out confirmed");
} catch (e) {
  console.log(e.message.split("\n")[0].slice(0, 120));
  process.exitCode = 1;
} finally {
  try {
    const page = recipient.pages()[0] || (await recipient.newPage());
    await page.goto(baseURL + "/app.webmanifest", { timeout: 12000 });
    await page.evaluate(async () => {
      const reg = await navigator.serviceWorker.getRegistration("/");
      const sub = await reg?.pushManager.getSubscription();
      if (sub) await sub.unsubscribe();
    });
  } catch {}
  await browser.close();
  await recipient.close();
}
