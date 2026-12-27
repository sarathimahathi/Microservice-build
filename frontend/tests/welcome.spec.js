import { test, expect } from "@playwright/test";

for (const screen of ["Sign in", "Create account"]) {
  test(`Google authorization redirect from ${screen}`, async ({ page }) => {
    await page.goto("/");
    await page.getByRole("link", { name: screen, exact: true }).click();
    const google = page.locator(".providers .google");
    await expect(google).toBeVisible();
    test.skip(!(await google.getAttribute("href")), "Google is not configured in Keycloak");
    await page.route("https://accounts.google.com/**", route => route.abort());
    const redirect = page.waitForRequest("https://accounts.google.com/**");
    await google.click({ noWaitAfter: true });
    const query = new URL((await redirect).url()).searchParams;
    expect(query.get("redirect_uri")).toBe(
      "http://localhost:8180/realms/circle/broker/google/endpoint",
    );
    expect(query.get("client_id")).toMatch(/\.apps\.googleusercontent\.com$/);
    expect(query.get("state")).toBeTruthy();
    expect(query.get("prompt")).toBe("select_account");
    expect(query.has("client_secret")).toBe(false);
  });
}

test("welcome, password login and registration", async ({ page }) => {
  await page.goto("/");
  await expect(
    page.getByRole("heading", { name: "Welcome to CircleUp" }),
  ).toBeVisible();
  await page.screenshot({ path: "../.logs/welcome.png" });
  await page.getByRole("link", { name: "Sign in", exact: true }).click();
  async function checkForm(name) {
    await page.screenshot({
      path: "../.logs/" + name + ".png",
      fullPage: true,
    });
    const option = page.locator(".providers .provider");
    await expect(option).toHaveCount(1);
    await expect(option).toHaveText("Continue with Google");
    const href = await option.getAttribute("href");
    if (href) expect(href).toContain("/broker/google/login");
    else {
      await option.click();
      await expect(page.locator(".providers p")).toContainText("Google");
    }
    await page.setViewportSize({ width: 375, height: 740 });
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBe(375);
    await page.screenshot({
      path: "../.logs/" + name + "-mobile.png",
      fullPage: true,
    });
    await page.setViewportSize({ width: 1280, height: 720 });
  }
  await checkForm("signin");
  await page.getByRole("link", { name: "Sign up" }).click();
  await checkForm("signup");
  await page.getByRole("link", { name: "Login" }).click();
  await page.locator("#password").fill("test");
  await page.locator("[data-password-toggle]").click();
  await expect(page.locator("#password")).toHaveAttribute("type", "text");
  await page.locator("#username").fill("nonexistent-" + Date.now());
  await page.locator("#kc-login").click();
  await expect(page.locator("#input-error").first()).toBeVisible();
  await page.locator("#username").fill("asha");
  await page.locator("#password").fill("CircleDemo47!");
  await page.locator("#kc-login").click();
  await expect(page.getByTitle("New private chat")).toBeVisible();
});
