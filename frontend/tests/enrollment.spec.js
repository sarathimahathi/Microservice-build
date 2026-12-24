import { test, expect } from "@playwright/test";
import { signup, keySetup } from "./encrypted-user";

const endpoint = "**/api/chat/identity";
const url = "http://localhost:9080/api/chat/identity";

test("registration publishes one identity and device keys before chat use", async ({
  page,
}) => {
  let identities = 0,
    devices = 0;
  page.on("request", (request) => {
    if (request.method() !== "POST") return;
    if (request.url().endsWith("/chat/identity")) identities++;
    if (request.url().includes("/chat/devices/")) devices++;
  });
  const { headers } = await signup(page);
  expect(identities).toBe(1);
  expect(devices).toBeGreaterThan(0);
  const read = async () => (await page.request.get(url, { headers })).json();
  const first = await read();
  expect(first.publicKey).toContain("BEGIN PGP PUBLIC KEY");
  await page.reload();
  await keySetup(page);
  expect(identities).toBe(1);
  expect((await read()).publicKey === first.publicKey).toBe(true);
});

test("existing profile without keys enrolls and recovers a lost publication response", async ({
  page,
}) => {
  const { headers } = await signup(page, { profileOnly: true });
  await expect(page.getByTitle("Chat encryption")).toContainText("unavailable");
  const read = async () => (await page.request.get(url, { headers })).json();
  expect((await read()).publicKey).toBeFalsy();
  await page.unroute(endpoint);
  let attempts = 0;
  await page.route(endpoint, async (route) => {
    if (route.request().method() !== "POST") return route.continue();
    attempts++;
    const response = await route.fetch();
    expect(response.ok()).toBe(true);
    await route.abort("connectionreset");
  });
  await page.reload();
  await expect(page.getByTitle("Chat encryption")).toContainText("unavailable");
  const published = await read();
  expect(published.publicKey).toBeTruthy();
  await page.evaluate(() => window.dispatchEvent(new Event("online")));
  await keySetup(page);
  expect(attempts).toBe(1);
  expect((await read()).publicKey === published.publicKey).toBe(true);
});
