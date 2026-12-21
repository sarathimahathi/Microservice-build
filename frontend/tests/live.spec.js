import { test, expect } from "@playwright/test";

async function login(page, name) {
  await page.goto("http://localhost:5173/");
  await page.locator("#username").fill(name);
  await page.locator("#password").fill("CircleDemo47!");
  await page.locator("#kc-login").click();
  await expect(page.getByText("CircleUp · " + name)).toBeVisible();
  return page.getByTestId("subject").innerText();
}

test("Keycloak identity and logout", async ({ page }) => {
  expect(await login(page, "asha")).toMatch(/^[a-f0-9-]{36}$/);
  await page.getByText("Sign out").click();
  await expect(page.locator("#username")).toBeVisible();
});

test("share only with the selected recipient and stop", async ({
  page,
  browser,
}) => {
  const sender = await login(page, "asha");
  const member = await browser.newPage({
    viewport: { width: 390, height: 844 },
  });
  const other = await browser.newPage();
  const recipient = await login(member, "ravi");
  await login(other, "manager");
  for (const [tab, id] of [
    [member, sender],
    [other, sender],
    [page, recipient],
  ]) {
    await tab.getByLabel("Contact ID").fill(id);
    await tab.getByText("Select contact").click();
    await expect(tab.getByText("Sharing target: " + id)).toBeVisible();
  }
  await page.context().setGeolocation({ latitude: 15.49, longitude: 73.82 });
  await page
    .context()
    .grantPermissions(["geolocation"], { origin: "http://localhost:5173" });
  await page.getByText(/Live map \(/).click();
  await page.getByText("15 min", { exact: true }).click();
  await expect(member.getByText("Live map (1)")).toBeVisible();
  const check = await other.waitForResponse((r) =>
    r.url().endsWith("/api/location/" + sender),
  );
  expect(await check.json()).toEqual({});
  await page.getByText("Stop sharing").last().click();
  await expect(member.getByText("Live map (0)")).toBeVisible();
  await member.close();
  await other.close();
});
