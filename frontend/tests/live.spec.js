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
