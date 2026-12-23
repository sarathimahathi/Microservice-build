import { randomUUID } from "node:crypto";
import { expect } from "@playwright/test";

// Fresh accounts avoid ever creating or replacing keys on a developer's accounts.
export async function signup(page) {
  const name = "chat" + randomUUID().slice(0, 10),
    password = randomUUID(),
    phrase = randomUUID();
  await page.goto("/");
  await page.getByRole("link", { name: "Register" }).click();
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
  await expect(page.getByTitle("New private chat")).toBeVisible();
  return { name, password, phrase, headers: { authorization } };
}
export async function keySetup(page, account, create = true) {
  const live = page.waitForEvent("websocket", {
    predicate: (s) => s.url().endsWith("/ws/chat"),
  });
  const inline = page.locator("article .keyPanel");
  if (!(await inline.isVisible()))
    await page.getByTitle("Chat encryption").click();
  const panel = page.locator(".keyPanel:visible").last();
  await panel
    .getByLabel("Chat passphrase", { exact: true })
    .fill(account.phrase);
  if (create)
    await panel.getByLabel("Confirm chat passphrase").fill(account.phrase);
  await panel
    .getByRole("button", {
      name: create ? "Enable encrypted chat" : "Unlock chat",
    })
    .click();
  return live;
}
