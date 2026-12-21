import { test, expect } from "@playwright/test";

const gateway = "http://localhost:9080";
const services = [
  ["groups", 8082, "/api/groups"],
  ["activity", 8083, "/api/activity/{id}"],
  ["location", 8084, "/api/activity/{id}/locations"],
  ["calls", 8085, "/api/activity/{id}/call"],
];

test("Swagger exposes four specifications and keeps the APIs protected", async ({ request, page }) => {
  for (const [service, port, path] of services) {
    const base = "http://localhost:" + port;
    for (const url of [base + "/v3/api-docs", gateway + "/docs/" + service]) {
      const response = await request.get(url);
      expect(response.status(), url).toBe(200);
      const spec = await response.json();
      expect(spec.paths[path].get).toBeDefined();
      expect(spec.security).toEqual([{ Keycloak: ["openid"] }]);
      expect(spec.servers[0].url).toBe("/");
    }
    const endpoint = path.replace("{id}", "00000000-0000-0000-0000-000000000000");
    for (const origin of [base, gateway]) {
      expect((await request.get(origin + endpoint)).status()).toBe(401);
    }
    await page.goto(base + "/swagger-ui/index.html");
    await expect(page.locator(".info .title")).toContainText("CircleUp");
    await expect(page.locator(".auth-wrapper button.authorize")).toBeVisible();
  }
});

test("Swagger signs in with PKCE and executes a read through APISIX", async ({ page }) => {
  await page.goto(gateway + "/swagger.html");
  const selector = page.locator(".topbar select");
  for (const name of ["Activity", "Location", "Calls", "Groups"]) {
    await selector.selectOption({label: name});
    await expect(page.locator(".info .title")).toContainText(name);
  }
  await page.locator(".auth-wrapper button.authorize").click();
  const popup = page.waitForEvent("popup");
  await page.locator(".dialog-ux button.authorize").click();
  const login = await popup;
  await login.locator("#username").fill("asha");
  expect(new URL(login.url()).searchParams.get("code_challenge_method")).toBe("S256");
  await login.locator("#password").fill("CircleDemo47!");
  await login.locator("#kc-login").click();
  await expect(page.locator(".dialog-ux")).toContainText("Authorized");
  await page.locator(".dialog-ux button.btn-done").click();
  const operation = page.locator(".opblock-get").filter({has: page.locator('[data-path="/api/groups"]')});
  await operation.locator(".opblock-summary").click();
  await operation.locator(".try-out__btn").click();
  const result = page.waitForResponse(r => r.url() === gateway + "/api/groups");
  await operation.locator("button.execute").click();
  expect((await result).status()).toBe(200);
});
