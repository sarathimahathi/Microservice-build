// Run exclusively against the isolated local deployment. Creates two test users.
import { chromium, expect } from "@playwright/test";
import { randomUUID } from "node:crypto";
import { fileURLToPath } from "node:url";
const origin = "https://circle.localhost";
const browser = await chromium.launch({ channel: "msedge" });
const passphrases = new Map();
const nodes = new Map();
async function unlock(page, create) {
  if (create) passphrases.set(page, randomUUID());
  const phrase = passphrases.get(page);
  await page.getByLabel("Chat passphrase", { exact: true }).fill(phrase);
  if (create) await page.getByLabel("Confirm chat passphrase").fill(phrase);
  await page
    .getByRole("button", {
      name: create ? "Enable encrypted chat" : "Unlock chat",
    })
    .click();
  await expect(page.getByPlaceholder("Type a message")).toBeVisible({
    timeout: 20000,
  });
}
async function signup() {
  const page = await browser.newPage({ ignoreHTTPSErrors: true });
  page.on("websocket", (socket) =>
    socket.on("framereceived", ({ payload }) => {
      if (!socket.url().endsWith("/ws/chat")) return;
      const event = JSON.parse(payload);
      if (event.type === "connected") nodes.set(page, event.instance);
    }),
  );
  page.setDefaultTimeout(15000);
  page.on("pageerror", (e) => console.error(e.message));
  page.on("response", (r) => {
    if (r.status() >= 400 && r.status() !== 428)
      console.log(r.status(), new URL(r.url()).pathname);
  });
  const name = "member" + randomUUID().slice(0, 8);
  const password = randomUUID();
  await page.goto(origin);
  await page.getByRole("link", { name: "Register" }).click();
  for (const [id, value] of Object.entries({
    username: name,
    email: name + "@example.test",
    firstName: "Test",
    lastName: "Member",
    password,
    "password-confirm": password,
  }))
    await page.locator("#" + id).fill(value);
  await page
    .locator('input[type="submit"],button[type="submit"]')
    .first()
    .click();
  await page.locator('[name="dob"]').fill("1995-01-01");
  await page.getByRole("button", { name: "Register" }).click();
  await page.locator('aside [title="New group"]').waitFor();
  return page;
}
try {
  const page = await signup();
  const member = await signup();
  const name = "Weekend plans " + Date.now();
  await page.locator('aside [title="New group"]').click();
  await page.getByPlaceholder("Group name").fill(name);
  await page.locator("section form button").click();
  await page.getByTitle("Group info").click();
  const invite = await page.getByLabel("Invitation").inputValue();
  await page.locator("section header button").click();
  await member.goto(invite);
  await member.locator("section form button").click();
  await expect(member.locator("article strong")).toHaveText(name);
  await unlock(page, true);
  await unlock(member, true);
  await expect.poll(() => nodes.size).toBe(2);
  for (
    let retry = 0;
    nodes.get(page) === nodes.get(member) && retry < 10;
    retry++
  ) {
    nodes.delete(member);
    await member.reload();
    await unlock(member, false);
    await expect.poll(() => nodes.size).toBe(2);
  }
  console.log("Chat instances", ...nodes.values());
  expect(nodes.get(page)).not.toEqual(nodes.get(member));
  await page.getByPlaceholder("Type a message").fill("Hello " + name);
  await page.getByRole("button", { name: "Send message" }).click();
  await expect(
    member.getByText("Hello " + name, { exact: true }).last(),
  ).toBeVisible();
  await page.getByTitle("Group info").click();
  await page.getByText("Message privately", { exact: true }).click();
  await expect(
    page.getByRole("log", { name: "Private messages" }),
  ).toBeVisible();
  const privateText = "Private " + randomUUID();
  await page.getByPlaceholder("Type a message").fill(privateText);
  await page.getByRole("button", { name: "Send message" }).click();
  await member.locator("aside .row").filter({ hasText: privateText }).click();
  await member.bringToFront();
  await expect(page.getByLabel("Read", { exact: true })).toBeVisible();
  const file = page.locator("input[type=file]");
  await file.setInputFiles({
    name: "test.pdf",
    mimeType: "application/pdf",
    buffer: Buffer.from("%PDF-1.7 EICAR-STANDARD-ANTIVIRUS-TEST-FILE"),
  });
  await page.getByRole("button", { name: "Send message" }).click();
  await expect(page.getByText(/Malware scan blocked/)).toBeVisible({
    timeout: 30000,
  });
  await file.setInputFiles(
    fileURLToPath(new URL("./public/circle-192.png", import.meta.url)),
  );
  await page.getByRole("button", { name: "Send message" }).click();
  await member.locator(".chatFile").last().click();
  await expect(member.locator(".chatMedia img")).toBeVisible({
    timeout: 30000,
  });
  await member.reload();
  await unlock(member, false);
  await member.locator("aside .row").filter({ hasNotText: name }).click();
  await expect(member.getByText(privateText, { exact: true })).toBeVisible();
  await page.locator("aside .row").filter({ hasText: name }).click();
  await member.locator("aside .row").filter({ hasText: name }).click();
  console.log(
    "Passed encrypted group, private, receipts, upload scan, decryption and key recovery",
  );
  await member.context().setGeolocation({ latitude: 15.49, longitude: 73.82 });
  await member.context().grantPermissions(["geolocation"], { origin });
  await member.getByRole("button", { name: "Attach", exact: true }).click();
  await member.getByRole("button", { name: "Location", exact: true }).click();
  await member.getByText("15 min", { exact: true }).click();
  await expect(page.getByText("Live map (1)")).toBeVisible({ timeout: 15000 });
  await page.getByText("Live map (1)").click();
  await expect(page.locator(".marker").first()).toBeVisible({ timeout: 15000 });
  await page.getByRole("button", { name: "Close", exact: true }).click();
  await member.getByText("Stop sharing").last().click();
  await expect(page.getByText("Live map (1)")).toHaveCount(0, {
    timeout: 15000,
  });
  console.log("Passed signup, invitation, chat and live location");
} catch (error) {
  for (const context of browser.contexts())
    for (const p of context.pages())
      console.log(
        new URL(p.url()).pathname,
        (await p.locator("body").innerText()).slice(0, 250),
      );
  throw error;
} finally {
  await browser.close();
}
