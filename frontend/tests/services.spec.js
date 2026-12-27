import { execFileSync } from "node:child_process";
import { test, expect } from "@playwright/test";

const base = "http://localhost:9080";
async function signIn(browser, username) {
  const page = await browser.newPage();
  await page.goto("/");
  await page.getByRole("link", {name:"Sign in",exact:true}).click();
  await page.locator("#username").fill(username);
  await page.locator("#password").fill("CircleDemo47!");
  const loaded = page.waitForRequest((r) => r.url().endsWith("/api/groups"));
  await page.locator("#kc-login").click();
  const authorization = await (await loaded).headerValue("authorization");
  return client(page, authorization);
}
function client(page, authorization) {
  async function call(path, method = "GET", data, status = 200) {
    const res = await page.request.fetch(base + "/api/" + path, {
      method,
      data,
      headers: { authorization },
    });
    expect(res.status(), method + " " + path).toBe(status);
    const body = await res.text();
    if (status === 200 && body) return JSON.parse(body);
  }
  return { page, call };
}

test("APISIX rejects invalid authorization and permits local preflight", async ({
  request,
}) => {
  const url = base + "/api/groups";
  const denied = await request.get(url, {
    headers: { Authorization: "Bearer invalid" },
  });
  expect(denied.status()).toBe(401);
  expect(denied.headers()["x-request-id"]).toBeTruthy();
  const preflight = await request.fetch(url, {
    method: "OPTIONS",
    headers: {
      origin: "http://localhost:5173",
      "access-control-request-method": "GET",
    },
  });
  expect(preflight.ok()).toBeTruthy();
  expect(preflight.headers()["access-control-allow-origin"]).toBe(
    "http://localhost:5173",
  );
});

test("group lifecycle, single-use socket, expiry and removal", async ({
  browser,
}) => {
  const owner = await signIn(browser, "asha");
  const member = await signIn(browser, "ravi");
  const group = await owner.call("groups", "POST", {
    name: "Sharing " + Date.now(),
  });
  const path = "groups/" + group.id;
  const map = "location/" + group.id;
  const ravi = await member.call("groups/profile");
  await member.call("groups/manage", "GET", undefined, 403);
  await member.call(map + "/ticket", "POST", undefined, 403);
  await owner.call(path, "PUT", { name: "Map test" });
  await owner.call(path + "/invite", "POST", { contact: "ravi@example.test" });
  const inbox = await member.call("groups/inbox");
  const invitation = inbox.find((i) => i.name === "Map test");
  await member.call("groups/inbox/" + invitation.id + "/false", "POST");
  await member.call("groups/join/" + group.invite, "POST");
  await member.call(path, "PUT", { name: "Denied" }, 403);
  const { ticket } = await owner.call(map + "/ticket", "POST");
  function listen(key) {
    return owner.page.evaluate(
      (key) =>
        new Promise((resolve) => {
          const ws = new WebSocket("ws://localhost:9080/ws/location", [
            "circle",
            key,
          ]);
          ws.onopen = () => {
            window.listener = ws;
            resolve(true);
          };
          ws.onerror = () => resolve(false);
        }),
      key,
    );
  }
  expect(await listen("missing")).toBe(false);
  expect(await listen(ticket)).toBe(true);
  expect(await listen(ticket)).toBe(false);
  await owner.page.evaluate(() => {
    window.listener.onmessage = () => (window.received = Date.now());
  });
  const point = { lat: 15, lng: 71, until: Date.now() + 3000 };
  const start = Date.now();
  await member.call(map, "PUT", point);
  await expect
    .poll(() => owner.page.evaluate(() => window.received), { timeout: 3000 })
    .toBeTruthy();
  const latency = (await owner.page.evaluate(() => window.received)) - start;
  console.log("Socket delivery in ms", latency);
  expect(latency).toBeLessThan(3000);
  expect(Object.values(await owner.call(map))).toContainEqual(point);
  await expect.poll(() => owner.call(map), { timeout: 7000 }).toEqual({});
  await member.call(map + "/pins", "POST", {
    ...point,
    until: Date.now() + 60000,
  });
  expect(Object.keys(await owner.call(map))).toHaveLength(1);
  await owner.call(path + "/members/" + ravi.uid, "DELETE");
  await member.call(map, "GET", undefined, 403);
  expect(await owner.call(map)).toEqual({});
  const updated = await owner.call(path);
  await member.call("groups/join/" + updated.invite, "POST");
  expect(await member.call(map)).toEqual({});
  await owner.call(path + "/owner/" + ravi.uid, "PUT");
  await owner.call(path + "/members/" + group.owner, "DELETE");
  // Confirm broker acknowledgement and cleanup in the two service databases.
  function count(database, sql) {
    return Number(
      execFileSync(
        "docker",
        [
          "compose",
          "exec",
          "-T",
          "postgres",
          "psql",
          "-U",
          "postgres",
          "-d",
          database,
          "-Atc",
          sql,
        ],
        { encoding: "utf8" },
      ).trim(),
    );
  }
  expect(group.id).toMatch(/^[a-f0-9-]{36}$/);
  await expect
    .poll(
      () =>
        count(
          "groups",
          "select count(distinct kind) from outbox where gid='" +
            group.id +
            "' and sent_at is not null and kind in ('MemberRemoved','InvitationDeclined','OwnerTransferred','GroupCreated')",
        ),
      { timeout: 15000 },
    )
    .toBe(4);
  await expect
    .poll(
      () =>
        count(
          "location",
          "select count(*) from pins where gid='" + group.id + "'",
        ),
      { timeout: 15000 },
    )
    .toBe(0);
  await owner.page.close();
  await member.page.close();
});

test("registration, age, display name and suspended account with a current JWT", async ({
  browser,
}) => {
  const admin = await signIn(browser, "manager");
  const page = await browser.newPage();
  const username = "check" + Date.now();
  await page.goto("/");
  await page.locator("#kc-registration a").click();
  const password = crypto.randomUUID() + "A1!";
  for (const [name, value] of Object.entries({
    firstName: "Local",
    lastName: "Test",
    email: username + "@example.test",
    username,
    password,
    "password-confirm": password,
  })) {
    await page.locator('[name="' + name + '"]').fill(value);
  }
  const loaded = page.waitForRequest((r) => r.url().endsWith("/api/groups"));
  await page.locator('form [type="submit"]').last().click();
  const member = client(
    page,
    await (await loaded).headerValue("authorization"),
  );
  await member.call("groups/profile", "GET", undefined, 428);
  await member.call("groups/profile", "POST", { dob: "2099-01-01" }, 400);
  const profile = await member.call("groups/profile", "POST", {
    dob: "2000-02-01",
  });
  const edited = await member.call("groups/profile", "PUT", {
    name: "Test member",
  });
  expect(edited.name).toBe("Test member");
  const path = "groups/manage/users/" + profile.uid;
  await admin.call(path, "PUT", { scope: "global", blocked: true });
  try {
    await member.call("groups", "GET", undefined, 403);
    await member.call(
      "location/00000000-0000-0000-0000-000000000000",
      "GET",
      undefined,
      403,
    );
  } finally {
    await page.close();
    await admin.page.close();
  }
});

test("group age and last seat rules", async ({ browser }) => {
  const manager = await signIn(browser, "manager");
  const owner = await signIn(browser, "asha");
  const member = await signIn(browser, "ravi");
  const scope = "policy" + Date.now();
  const group = await owner.call("groups", "POST", { name: scope });
  const rules = await manager.call("groups/rules?scope=global");
  const policy = "groups/rules?scope=" + scope;
  await manager.call(policy, "PUT", {
    ...rules,
    capacity: 2,
    minimum: 1,
    joinMin: 100,
    joinMax: 120,
  });
  await manager.call("groups/manage/groups/" + group.id, "PUT", {
    scope,
    blocked: false,
  });
  const join = "groups/join/" + group.invite;
  await member.call(join, "POST", undefined, 403);
  await manager.call(policy, "PUT", {
    ...rules,
    capacity: 2,
    minimum: 1,
    joinMin: 0,
    joinMax: 120,
  });
  await member.call(join, "POST");
  await manager.call(join, "POST", undefined, 409);
  await Promise.all([manager, owner, member].map((user) => user.page.close()));
});
