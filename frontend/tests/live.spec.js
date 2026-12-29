import { test, expect } from "@playwright/test";
import { signup, keySetup } from "./encrypted-user";

async function login(page, name, path = "/") {
  page.on("pageerror", (error) => console.error(error.message));
  page.on("console", (msg) => {
    if (msg.text().includes("reload")) console.log("Vite reload");
  });
  await page.goto(path);
  await page.getByRole("link", { name: "Sign in", exact: true }).click();
  await page.locator("#username").fill(name);
  await page.locator("#password").fill("CircleDemo47!");
  await page.locator("#kc-login").click();
  await expect(page.getByText("LooPzyy", { exact: true })).toBeVisible();
}

test("owner and mobile-width member share a group", async ({
  browser,
  page,
}) => {
  const name = "Weekend plans " + Date.now().toString().slice(-5);
  const owner = await signup(page);
  await keySetup(page, owner);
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
  const guest = await signup(member);
  await member.goto(invite);
  await member.locator("section form button").click();
  await expect(member.locator("article strong")).toHaveText(name);
  await keySetup(member, guest);
  const message = "Hello from " + name;
  await page.getByPlaceholder("Type a message").fill(message);
  await page.getByRole("button", { name: "Send message" }).click();
  await expect(member.getByText(message, { exact: true })).toBeVisible();
  await member.context().setGeolocation({ latitude: 15.49, longitude: 73.82 });
  await member
    .context()
    .grantPermissions(["geolocation"], { origin: "http://localhost:5173" });
  await member.getByRole("button", { name: "Attach", exact: true }).click();
  await member.getByRole("button", { name: "Location", exact: true }).click();
  await member.getByText("15 min", { exact: true }).click();
  await expect(page.getByText("Live map (1)")).toBeVisible();
  await member.getByText("Stop sharing").last().click();
  await expect(page.getByText("Live map (1)")).toHaveCount(0);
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
  await ravi.getByText("Report group").click();
  await ravi.getByLabel(/^Category/).selectOption("OTHER");
  await ravi.getByLabel(/^Reason/).fill("Test report " + name);
  const submitted = ravi.waitForResponse(
    (r) =>
      r.url().endsWith("/api/v1/reports") && r.request().method() === "POST",
  );
  await ravi
    .getByRole("button", { name: "Submit Report", exact: true })
    .click();
  const response = await submitted;
  expect(response.status()).toBe(201);
  const report = await response.json();
  const manager = await browser.newPage();
  await login(manager, "manager");
  await manager.goto("/admin.html");
  await manager.getByText("Moderation and audit logs").click();
  await manager
    .locator('a[href="/admin/reports/' + report.id + '"]')
    .first()
    .click();
  await expect(
    manager.getByText("Test report " + name, { exact: true }),
  ).toBeVisible();
  const claim = manager.waitForResponse(
    (r) =>
      r.request().method() === "PATCH" &&
      r.url().endsWith(report.id + "/status"),
  );
  await manager.getByText("Claim for Review", { exact: true }).click();
  const claimed = await claim;
  expect(claimed.ok()).toBe(true);
  const { version } = await claimed.json();
  const decision = await manager.request.post(
    "http://localhost:9080/api/v1/admin/reports/" + report.id + "/decisions",
    {
      headers: {
        authorization: await claimed.request().headerValue("authorization"),
      },
      data: {
        decision: "DISMISS",
        reason: "Automated test complete",
        expectedVersion: version,
        enforcementInstruction: "NONE",
      },
    },
  );
  expect((await decision.json()).newStatus).toBe("DISMISSED");
  await manager.getByLabel("Close services").click();
  const scope = "test" + Date.now();
  await manager.locator("form:not(.line) input[name=scope]").fill(scope);
  await manager.getByText("Load scope").click();
  await expect(manager.getByText("Editing " + scope)).toBeVisible();
  await manager.getByLabel("Enable location sharing").uncheck();
  await manager.getByText("Save rules").click();
  await expect(manager.getByLabel("Enable location sharing")).not.toBeChecked();
  await expect(manager.getByText("Rules saved")).toBeVisible();
  const row = manager.locator("form.line").filter({ hasText: name });
  await row.locator("input[name=scope]").fill(scope);
  await row.getByText("Update").click();
  await page.getByRole("button", { name: "Attach", exact: true }).click();
  await expect(
    page.getByTitle("Location unavailable for this group"),
  ).toBeVisible({
    timeout: 18000,
  });
  await expect(page.locator("article strong")).toHaveText(name);
  await ravi.close();
  await manager.close();
});

test("Vite IP address signs in through the registered localhost origin", async ({
  page,
}) => {
  await login(page, "asha", "http://127.0.0.1:5173/?source=local");
  expect(new URL(page.url()).origin).toBe("http://localhost:5173");
  expect(new URL(page.url()).searchParams.get("source")).toBe("local");
});
