import { test, expect } from "@playwright/test";
import { signup } from "./encrypted-user";

test("create from Groups and confirm owner-only deletion", async ({
  page,
  browser,
}) => {
  const owner = await signup(page);
  const other = await browser.newPage();
  const member = await signup(other);
  const name = "Team " + Date.now();
  await page.getByPlaceholder("Search chats").fill("unrelated");
  await page.getByTitle("Groups", { exact: true }).click();
  await page
    .locator(".overlay")
    .getByRole("button", { name: "New group" })
    .click();
  const input = page.getByPlaceholder("Group name");
  await expect(input).toBeFocused();
  await input.fill("   ");
  await page.getByRole("button", { name: "Create group", exact: true }).click();
  await expect(page.getByRole("alert")).toContainText("Enter a group name");
  await input.fill(name);
  const created = page.waitForResponse(
    (r) => r.url().endsWith("/api/groups") && r.request().method() === "POST",
  );
  await page.getByRole("button", { name: "Create group", exact: true }).click();
  const group = await (await created).json();
  let removed = false;
  try {
    await expect(page.locator("article strong")).toHaveText(name);
    await expect(
      page.locator("aside .row").filter({ hasText: name }),
    ).toBeVisible();
    const base = "http://localhost:9080/api/groups/";
    const path = base + group.id,
      join = base + "join/" + group.invite;
    expect(
      (await other.request.post(join, { headers: member.headers })).ok(),
    ).toBe(true);
    expect(
      (await other.request.delete(path, { headers: member.headers })).status(),
    ).toBe(403);
    for (const [endpoint, data] of [
      ["icon", { icon: null }],
      ["restriction", { restricted: true }],
    ]) {
      const denied = await other.request.put(path + "/" + endpoint, {
        headers: member.headers,
        data,
      });
      expect(denied.status()).toBe(403);
    }
    const tagged = await other.request.put(path + "/tag", {
      headers: member.headers,
      data: { tag: "Design" },
    });
    expect(tagged.ok()).toBe(true);
    await other.locator("aside .row").filter({ hasText: name }).click();
    await other.getByTitle("Group info").click();
    await expect(other.getByText("Leave group", { exact: true })).toBeVisible();
    await expect(other.getByText("Delete group", { exact: true })).toHaveCount(
      0,
    );
    await page.emulateMedia({ colorScheme: "light" });
    await page.locator(".themeToggle").click();
    const theme = await page.locator("html").getAttribute("data-appearance");
    await page.reload();
    await expect(page.locator("html")).toHaveAttribute(
      "data-appearance",
      theme,
    );
    await page.locator("aside .row").filter({ hasText: name }).click();
    await page.locator("article .title strong").click();
    const info = page.locator(".groupInfo");
    await info.getByLabel("Choose group photo").setInputFiles({
      name: "test.png",
      mimeType: "image/png",
      buffer: await page.locator(".wordmark img").screenshot(),
    });
    await expect(info.locator(".giPhoto img")).toBeVisible();
    await info.getByLabel("Close panel").click();
    await page.locator(".chatPhoto img").click();
    await expect(info.getByText("Design", { exact: true })).toBeVisible();
    await info.getByText("Restricted chat").click();
    await expect(info.getByText(/Only the owner can post/)).toBeVisible();
    const shared = await (
      await other.request.get(path, { headers: member.headers })
    ).json();
    expect(shared.icon).toMatch(/^data:image\/jpeg;base64,/);
    expect(shared.restricted).toBe(true);
    const blocked = await other.request.post(
      "http://localhost:9080/api/chat/" + group.id + "/messages",
      { headers: member.headers, data: { body: "test" } },
    );
    expect(blocked.status()).toBe(403);
    const remove = page.getByRole("button", {
      name: "Delete group",
      exact: true,
    });
    page.once("dialog", (d) => d.dismiss());
    await remove.click();
    await expect(remove).toBeVisible();
    page.once("dialog", (d) => d.accept());
    const deleted = page.waitForResponse(
      (r) =>
        r.request().method() === "DELETE" &&
        r.url().endsWith("/groups/" + group.id),
    );
    await remove.click();
    expect((await deleted).status()).toBe(204);
    removed = true;
    await expect(
      page.locator("aside .row").filter({ hasText: name }),
    ).toHaveCount(0);
    await expect(
      other.locator("aside .row").filter({ hasText: name }),
    ).toHaveCount(0);
    await expect(other.getByText("Leave group", { exact: true })).toHaveCount(
      0,
    );
    expect(
      (await other.request.post(join, { headers: member.headers })).status(),
    ).toBe(404);
    expect(
      (await page.request.delete(path, { headers: owner.headers })).status(),
    ).toBe(404);
    await page.getByTitle("Chat options").click();
    await page.locator(".options").getByText("New group").click();
    await expect(input).toBeVisible();
  } finally {
    if (!removed)
      await page.request.delete(
        "http://localhost:9080/api/groups/" + group.id,
        { headers: owner.headers },
      );
    await other.close();
  }
});

test("invite a shared contact while creating a group", async ({
  page,
  browser,
}) => {
  const owner = await signup(page);
  const other = await browser.newPage();
  const member = await signup(other);
  const base = "http://localhost:9080/api/groups";
  const create = async (data) =>
    page.request.post(base, { headers: owner.headers, data });
  const shared = await (await create({ name: "Shared contacts" })).json();
  const guest = await (
    await other.request.get(base + "/profile", { headers: member.headers })
  ).json();
  const name = "Invite " + Date.now();
  const denied = await create({ name, invitees: [guest.uid] });
  expect(denied.status()).toBe(400);
  expect(
    (
      await (await page.request.get(base, { headers: owner.headers })).json()
    ).some((g) => g.name === name),
  ).toBe(false);
  expect(
    (
      await other.request.post(base + "/join/" + shared.invite, {
        headers: member.headers,
      })
    ).ok(),
  ).toBe(true);
  await page
    .locator("aside .row")
    .filter({ hasText: "Shared contacts" })
    .waitFor();
  await page.getByTitle("New group", { exact: true }).click();
  await page.getByPlaceholder("Group name").fill(name);
  await page.getByLabel("Search members").fill(member.name);
  await page.getByRole("checkbox", { name: member.name }).check();
  await page.getByLabel("Search members").fill("hidden-by-search");
  const entry = page.getByLabel("Invite by email or phone");
  await entry.fill("invalid");
  const submit = page.getByRole("button", {
    name: "Create group",
    exact: true,
  });
  await submit.click();
  await expect(page.getByRole("alert")).toContainText("country code");
  await entry.fill("unknown@example.invalid, +15550100000");
  const result = page.waitForResponse(
    (r) => r.url().endsWith("/api/groups") && r.request().method() === "POST",
  );
  await submit.click();
  const response = await result;
  expect(response.status()).toBe(200);
  const group = await response.json();
  expect(group.members).toHaveLength(1);
  const inbox = other.locator("aside > div").filter({ hasText: name });
  await inbox.getByText("Accept", { exact: true }).click({ timeout: 20000 });
  await expect(
    other.locator("aside .row").filter({ hasText: name }),
  ).toBeVisible();
  const groups = await (
    await page.request.get(base, { headers: owner.headers })
  ).json();
  expect(groups.find((g) => g.id === group.id).members).toHaveLength(2);
  await other.close();
});
