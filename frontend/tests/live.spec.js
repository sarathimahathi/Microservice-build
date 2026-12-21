import { test, expect } from "@playwright/test";

async function login(page, name, path = "/") {
  page.on("pageerror", (error) => console.error(error.message));
  page.on("console", (msg) => {
    if (msg.text().includes("reload")) console.log("Vite reload");
  });
  await page.goto(path);
  await page.locator("#username").fill(name);
  await page.locator("#password").fill("CircleDemo47!");
  await page.locator("#kc-login").click();
  await expect(page.getByText("CircleUp", { exact: true })).toBeVisible();
}

test("owner and mobile-width member share a group", async ({
  browser,
  page,
}) => {
  const name = "Weekend plans " + Date.now().toString().slice(-5);
  await login(page, "asha");
  await page.locator('aside [title="New group"]').click();
  await page.getByPlaceholder("Group name").fill(name);
  await page.locator("section form button").click();
  await expect(page.locator("article strong")).toHaveText(name);
  await page.getByTitle("Group info").click();
  const invite = await page.getByLabel("Invitation").inputValue();
  await page.locator("section header button").click();
  const member = await browser.newPage({
    viewport: { width: 390, height: 844 },
  });
  await login(member, "ravi", invite);
  await member.locator("section form button").click();
  await expect(member.locator("article strong")).toHaveText(name);
  await member.getByPlaceholder("Type a message").fill("See you on Saturday!");
  await member.getByTitle("Send", { exact: true }).click();
  await expect(
    page.locator(".bubble").filter({ hasText: "See you on Saturday!" }),
  ).toBeVisible();
  await page.getByTitle("Add expense").click();
  await page.getByPlaceholder("Title").fill("Snacks");
  await page.getByPlaceholder("Amount you paid").fill("10.01");
  await page.locator("section form button").click();
  await expect(member.locator(".bubble p")).toContainText("₹5.01");
  await expect(member.locator(".bubble p")).toContainText("₹5.00");
  await page.getByTitle("New event").click();
  await page.getByPlaceholder("Title").fill("Breakfast");
  await page.getByPlaceholder("Place").fill("Cafe");
  await page.locator("[type=datetime-local]").fill("2027-01-10T09:00");
  await page.locator("section form button").click();
  await member.getByRole("button", { name: "Yes" }).click();
  await expect(page.getByRole("button", { name: "Yes 1" })).toBeVisible();
  // Supply a fictional pin instead of reading the computer's location.
  await member.context().setGeolocation({ latitude: 15.49, longitude: 73.82 });
  await member
    .context()
    .grantPermissions(["geolocation"], { origin: "http://localhost:5173" });
  await member.getByTitle("Share", { exact: true }).click();
  await member.getByText("Location pin", { exact: true }).click();
  await member.getByText("Share one-time pin").click();
  await expect(page.getByText("Open map", { exact: false })).toHaveAttribute(
    "href",
    /15.49%2C73.82/,
  );
  await page.screenshot({ path: "test-results/chat.png" });
  await member.screenshot({ path: "test-results/mobile.png" });
  await page.getByText("Balances", { exact: true }).click();
  await expect(page.getByText(/ravi owes asha/)).toBeVisible();
  page.once("dialog", (d) => d.accept());
  await page.getByText("Confirm payment").click();
  await expect(page.getByText("No outstanding balances")).toBeVisible();
  await page.getByText("Close", { exact: true }).click();
  await page.getByText("Album", { exact: true }).click();
  await page
    .getByLabel("Upload photo")
    .setInputFiles({
      name: "sample.png",
      mimeType: "image/png",
      buffer: Buffer.from(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=",
        "base64",
      ),
    });
  await expect(member.getByAltText("Shared photo").first()).toBeVisible();
  await page.getByText("Close", { exact: true }).click();
  await member.getByText(/Live map/).click();
  await member.getByText("15 min", { exact: true }).click();
  await expect(page.getByText("Live map (1)")).toBeVisible();
  await member.getByText("Stop sharing").last().click();
  await expect(page.getByText("Live map (0)")).toBeVisible();
  await member.getByText("Close", { exact: true }).click();
  await page.getByTitle("Audio call", { exact: true }).click();
  await expect(member.getByText("Join audio call")).toBeVisible();
  await member.getByText("Join audio call").click();
  await expect(member.locator(".lk-participant-tile")).toHaveCount(2, {
    timeout: 25000,
  });
  await page.getByText("Leave call", { exact: true }).first().click();
  await expect(member.getByTitle("Video call", { exact: true })).toBeVisible();
  await page.getByTitle("Video call", { exact: true }).click();
  await member.getByText("Join video call").click();
  await expect(member.locator(".lk-participant-tile")).toHaveCount(2, {
    timeout: 25000,
  });
  await expect(member.locator("video").first()).toBeVisible();
  await page.getByText("Leave call", { exact: true }).first().click();
  await expect(member.getByTitle("Audio call", { exact: true })).toBeVisible();
  await page.getByTitle("Add expense").click();
  await page.getByPlaceholder("Title").fill("Dinner");
  await page.getByPlaceholder("Amount you paid").fill("100");
  await page.locator("select").selectOption("percent");
  await page.getByLabel("asha %").fill("40");
  await page.getByLabel("ravi %").fill("60");
  await page.locator("section form button").click();
  await expect(member.getByText(/ravi ₹60.00/)).toBeVisible();
  await member.close();
});

test("only an admin can save rules", async ({ page, browser }) => {
  await login(page, "manager");
  await page.goto("/admin.html");
  await page.getByText("Save rules").click();
  await expect(page.getByText("Rules saved")).toBeVisible();
  const other = await browser.newPage();
  await login(other, "ravi");
  await other.goto("/admin.html");
  await expect(other.getByText("Save rules")).toHaveCount(0);
  await expect(other.getByText(/Access denied/)).toBeVisible();
  await other.close();
});

test("in-app invite, report, and scoped policy without restart", async ({
  page,
  browser,
}) => {
  const name = "Policy check " + Date.now().toString().slice(-6);
  await login(page, "asha");
  await page.locator('aside [title="New group"]').click();
  await page.getByPlaceholder("Group name").fill(name);
  await page.locator("section form button").click();
  await expect(page.locator("article strong")).toHaveText(name);
  await page.getByTitle("Group info").click();
  page.once("dialog", (d) => d.accept("ravi@example.test"));
  await page.getByText("Invite by email or phone").click();
  await expect(page.getByText(/Matching members/)).toBeVisible();
  await page.locator("section header button").click();
  const ravi = await browser.newPage();
  await login(ravi, "ravi");
  const inbox = ravi.locator("aside > div").filter({ hasText: name });
  await inbox.getByText("Accept").click();
  await expect(
    ravi.getByRole("button", { name: new RegExp(name) }),
  ).toBeVisible();
  await ravi.locator(".row").filter({ hasText: name }).click();
  await ravi.getByTitle("Group info").click();
  ravi.once("dialog", (d) => d.accept("Test report " + name));
  await ravi.getByText("Report group").click();
  await expect(ravi.getByText("Report submitted")).toBeVisible();
  const manager = await browser.newPage();
  await login(manager, "manager");
  await manager.goto("/admin.html");
  const report = manager
    .locator("p")
    .filter({ hasText: "Test report " + name });
  await report.getByText("Resolve").click();
  await expect(report).toContainText("Closed");
  const scope = "test" + Date.now();
  await manager.locator("form:not(.line) input[name=scope]").fill(scope);
  await manager.getByText("Load scope").click();
  await expect(manager.getByText("Editing " + scope)).toBeVisible();
  await manager.getByLabel("Enable expenses").uncheck();
  await manager.getByText("Save rules").click();
  await expect(manager.getByLabel("Enable expenses")).not.toBeChecked();
  await expect(manager.getByText("Rules saved")).toBeVisible()
  const row = manager.locator("form.line").filter({ hasText: name });
  await row.locator("input[name=scope]").fill(scope);
  await row.getByText("Update").click();
  await expect(page.getByTitle("Add expense")).toHaveCount(0, {
    timeout: 18000,
  });
  await expect(page.locator("article strong")).toHaveText(name);
  await ravi.close();
  await manager.close();
});
