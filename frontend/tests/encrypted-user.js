import { randomUUID } from "node:crypto";
import { expect } from "@playwright/test";

// Fresh accounts avoid ever creating or replacing keys on a developer's accounts.
export async function signup(page, { profileOnly = false } = {}) {
  const name = "chat" + randomUUID().slice(0, 10),
    password = randomUUID();
  if (profileOnly)
    await page.route("**/api/chat/identity", (route) => route.abort());
  const ws = profileOnly
    ? null
    : page.waitForEvent("websocket", {
        predicate: (s) => s.url().endsWith("/ws/chat"),
        timeout: 60000,
      });
  await page.goto("/");
  await page.getByRole("link", { name: "Create account" }).click();
  for (const [id, value] of Object.entries({
    username: name,
    email: name + "@example.test",
    firstName: "Chat",
    lastName: "Tester",
    password,
    "password-confirm": password,
  }))
    await page.locator("#" + id).fill(value);
  await page
    .locator('input[type="submit"],button[type="submit"]')
    .first()
    .click();
  await page.locator('[name="dob"]').fill("1995-01-01");
  const profile = page.waitForRequest(
    (r) => r.url().endsWith("/api/groups/profile") && r.method() === "POST",
  );
  await page.getByRole("button", { name: "Register" }).click();
  const authorization = await (await profile).headerValue("authorization");
  if (profileOnly) {
    await expect(page.getByTitle("New private chat")).toBeVisible();
    return { name, password, headers: { authorization } };
  }
  await expect(page.getByTitle("New private chat")).toBeVisible();
  await expect(page.getByTitle("Chat encryption")).toHaveText(
    "End-to-end encrypted",
    { timeout: 30000 },
  );
  await expect(page.getByText("Enable encrypted chat")).toHaveCount(0);
  return { name, password, ws: await ws, headers: { authorization } };
}
export async function keySetup(page) {
  await expect(page.getByTitle("Chat encryption")).toHaveText(
    "End-to-end encrypted",
    { timeout: 30000 },
  );
}
